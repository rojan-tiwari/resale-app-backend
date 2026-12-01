package com.resalemarket.admin;

import com.resalemarket.admin.dto.AdminUserResponse;
import com.resalemarket.admin.dto.SuspendUserRequest;
import com.resalemarket.common.config.OpenApiConfig;
import com.resalemarket.common.response.PageResponse;
import com.resalemarket.user.AdminUserCriteria;
import com.resalemarket.user.AdminUserCriteria.AdminRoleFilter;
import com.resalemarket.user.entity.UserStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** User management for administrators. Closed to everybody else by URL and by role; responses are never cached. */
@RestController
@RequestMapping("/api/v1/admin/users")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Admin", description = "Moderation and administration (administrators only)")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class AdminUserController {

    private static final CacheControl NO_STORE = CacheControl.noStore();

    private final AdminUserService users;

    public AdminUserController(AdminUserService users) {
        this.users = users;
    }

    @GetMapping
    @Operation(
            summary = "Accounts",
            description = "Newest first, paginated (only `page` and `size` are used). `query` matches part of an e-mail address or a name, or "
                    + "a whole account id. The filters combine.")
    @ApiResponse(responseCode = "403", description = "The caller is not an administrator (FORBIDDEN)")
    public ResponseEntity<PageResponse<AdminUserResponse>> list(
            @Parameter(description = "Part of an e-mail address or a name, or an account id") @RequestParam(required = false) String query,
            @Parameter(description = "Only accounts in this standing") @RequestParam(required = false) UserStatus status,
            @Parameter(description = "Only administrators, or only accounts that are not") @RequestParam(required = false) AdminRoleFilter role,
            Pageable pageable) {
        return ResponseEntity.ok().cacheControl(NO_STORE).body(users.search(new AdminUserCriteria(query, status, role), pageable));
    }

    @GetMapping("/{id}")
    @Operation(summary = "One account", description = "Whatever its standing, with the number of its listings.")
    @ApiResponse(responseCode = "404", description = "No such account (NOT_FOUND)")
    public ResponseEntity<AdminUserResponse> get(@PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(NO_STORE).body(users.get(id));
    }

    @PostMapping("/{id}/suspend")
    @Operation(
            summary = "Suspend an account",
            description = "The person cannot sign in or act, their open sessions end, their listings leave the public pages, and nothing can be "
                    + "sent to them. The reason is required and goes on the audit trail. An administrator's account (including your own) cannot be suspended.")
    @ApiResponse(responseCode = "400", description = "No reason (VALIDATION_FAILED)")
    @ApiResponse(responseCode = "404", description = "No such account (NOT_FOUND)")
    @ApiResponse(responseCode = "409", description = "Already suspended (CONFLICT)")
    @ApiResponse(responseCode = "422", description = "Your own account, an administrator's, or a deleted account (BUSINESS_RULE_VIOLATION)")
    public ResponseEntity<AdminUserResponse> suspend(
            @PathVariable UUID id, @Valid @RequestBody SuspendUserRequest request, Authentication authentication) {
        return ResponseEntity.ok().cacheControl(NO_STORE).body(users.suspend(actor(authentication), id, request.reason()));
    }

    @PostMapping("/{id}/reactivate")
    @Operation(summary = "Lift a suspension", description = "The person can sign in again; the listings that were live return to the public pages.")
    @ApiResponse(responseCode = "404", description = "No such account (NOT_FOUND)")
    @ApiResponse(responseCode = "409", description = "Not suspended (CONFLICT)")
    @ApiResponse(responseCode = "422", description = "A deleted account (BUSINESS_RULE_VIOLATION)")
    public ResponseEntity<AdminUserResponse> reactivate(@PathVariable UUID id, Authentication authentication) {
        return ResponseEntity.ok().cacheControl(NO_STORE).body(users.reactivate(actor(authentication), id));
    }

    @PostMapping("/{id}/grant-admin")
    @Operation(
            summary = "Make an account an administrator",
            description = "The account must be active. The person gets the role in their access token at its next renewal (within 15 minutes), but "
                    + "the administration area lets them in at once. Recorded on the audit trail.")
    @ApiResponse(responseCode = "404", description = "No such account (NOT_FOUND)")
    @ApiResponse(responseCode = "409", description = "Already an administrator (CONFLICT)")
    @ApiResponse(responseCode = "422", description = "The account is suspended or deleted (BUSINESS_RULE_VIOLATION)")
    public ResponseEntity<AdminUserResponse> grantAdmin(@PathVariable UUID id, Authentication authentication) {
        return ResponseEntity.ok().cacheControl(NO_STORE).body(users.grantAdministrator(actor(authentication), id));
    }

    @PostMapping("/{id}/revoke-admin")
    @Operation(
            summary = "Take the administrator role from another administrator",
            description = "Takes effect on their very next request to the administration area. You cannot remove your own role, so the last "
                    + "administrator can never be removed. Recorded on the audit trail.")
    @ApiResponse(responseCode = "403", description = "The caller is not an administrator, or lost the role while the request was waiting (FORBIDDEN)")
    @ApiResponse(responseCode = "404", description = "No such account (NOT_FOUND)")
    @ApiResponse(responseCode = "409", description = "Not an administrator (CONFLICT)")
    @ApiResponse(responseCode = "422", description = "Your own account (BUSINESS_RULE_VIOLATION)")
    public ResponseEntity<AdminUserResponse> revokeAdmin(@PathVariable UUID id, Authentication authentication) {
        return ResponseEntity.ok().cacheControl(NO_STORE).body(users.revokeAdministrator(actor(authentication), id));
    }

    @PostMapping("/{id}/reset-two-step")
    @Operation(
            summary = "Remove an account's two-step sign-in",
            description = "For a person who lost both their phone and their recovery codes: they sign in with the password alone and can set it up again. "
                    + "Not for your own account. Recorded on the audit trail.")
    @ApiResponse(responseCode = "404", description = "No such account (NOT_FOUND)")
    @ApiResponse(responseCode = "409", description = "The account does not use two-step sign-in (CONFLICT)")
    @ApiResponse(responseCode = "422", description = "Your own account (BUSINESS_RULE_VIOLATION)")
    public ResponseEntity<AdminUserResponse> resetTwoStep(@PathVariable UUID id, Authentication authentication) {
        return ResponseEntity.ok().cacheControl(NO_STORE).body(users.resetTwoStep(actor(authentication), id));
    }

    /** Deny-by-default security guarantees a verified administrator's token here; its subject is the administrator's id. */
    private static UUID actor(Authentication authentication) {
        return UUID.fromString(authentication.getName());
    }
}
