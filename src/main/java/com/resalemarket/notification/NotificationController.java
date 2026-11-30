package com.resalemarket.notification;

import com.resalemarket.common.config.OpenApiConfig;
import com.resalemarket.common.response.PageResponse;
import com.resalemarket.notification.dto.NotificationCountResponse;
import com.resalemarket.notification.dto.NotificationResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in member's notifications. Everything needs an access token and is about that member only. Responses are never cached. */
@RestController
@RequestMapping("/api/v1/notifications")
@Tag(name = "Notifications", description = "In-app notifications of the signed-in member")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class NotificationController {

    private static final CacheControl NO_STORE = CacheControl.noStore();

    private final NotificationService notificationService;
    private final NotificationRateLimits rateLimits;

    public NotificationController(NotificationService notificationService, NotificationRateLimits rateLimits) {
        this.notificationService = notificationService;
        this.rateLimits = rateLimits;
    }

    @GetMapping
    @Operation(
            summary = "My notifications",
            description = "Newest first, paginated (only `page` and `size` are used; any `sort` is ignored). `unread=true` lists what has not been read.")
    @ApiResponse(responseCode = "429", description = "Too many calls of the kind the header repeats (TOO_MANY_REQUESTS)")
    public ResponseEntity<PageResponse<NotificationResponse>> list(
            Authentication authentication,
            @Parameter(description = "Only the notifications that have not been read") @RequestParam(defaultValue = "false") boolean unread,
            Pageable pageable) {
        UUID userId = userId(authentication);
        rateLimits.poll(userId);
        return ResponseEntity.ok().cacheControl(NO_STORE).body(notificationService.list(userId, unread, pageable));
    }

    @GetMapping("/unread-count")
    @Operation(summary = "How many notifications I have not read", description = "The number on the bell. The web app asks every 30 seconds while a tab is in front.")
    @ApiResponse(responseCode = "429", description = "Too many calls of the kind the header repeats (TOO_MANY_REQUESTS)")
    public ResponseEntity<NotificationCountResponse> unreadCount(Authentication authentication) {
        UUID userId = userId(authentication);
        rateLimits.poll(userId);
        return ResponseEntity.ok().cacheControl(NO_STORE).body(notificationService.unreadCount(userId));
    }

    @PatchMapping("/{id}/read")
    @Operation(summary = "Mark one notification as read", description = "Doing it again is harmless and keeps the first time.")
    @ApiResponse(responseCode = "404", description = "No such notification of the caller (NOT_FOUND)")
    @ApiResponse(responseCode = "429", description = "Too many changes recently (TOO_MANY_REQUESTS)")
    public ResponseEntity<NotificationResponse> markRead(@PathVariable UUID id, Authentication authentication) {
        UUID userId = userId(authentication);
        rateLimits.write(userId);
        return ResponseEntity.ok().cacheControl(NO_STORE).body(notificationService.markRead(userId, id));
    }

    @PostMapping("/read-all")
    @Operation(summary = "Mark all my notifications as read", description = "Answers with what is still unread.")
    @ApiResponse(responseCode = "429", description = "Too many changes recently (TOO_MANY_REQUESTS)")
    public ResponseEntity<NotificationCountResponse> markAllRead(Authentication authentication) {
        UUID userId = userId(authentication);
        rateLimits.write(userId);
        return ResponseEntity.ok().cacheControl(NO_STORE).body(notificationService.markAllRead(userId));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Delete one notification")
    @ApiResponse(responseCode = "204", description = "Deleted")
    @ApiResponse(responseCode = "404", description = "No such notification of the caller (NOT_FOUND)")
    @ApiResponse(responseCode = "429", description = "Too many changes recently (TOO_MANY_REQUESTS)")
    public ResponseEntity<Void> delete(@PathVariable UUID id, Authentication authentication) {
        UUID userId = userId(authentication);
        rateLimits.write(userId);
        notificationService.delete(userId, id);
        return ResponseEntity.noContent().build();
    }

    /** Deny-by-default security guarantees a verified access token here; its subject is the member's id. */
    private static UUID userId(Authentication authentication) {
        return UUID.fromString(authentication.getName());
    }
}
