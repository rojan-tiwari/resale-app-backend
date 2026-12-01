package com.resalemarket.account;

import com.resalemarket.account.dto.DeleteAccountRequest;
import com.resalemarket.common.config.OpenApiConfig;
import com.resalemarket.common.ratelimit.RateLimit;
import com.resalemarket.common.ratelimit.RateLimiter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** A person's own data: taking a copy, and having the account deleted. Everything here needs an access token and is never cached. */
@RestController
@RequestMapping("/api/v1/users/me")
@Tag(name = "Your data", description = "Download everything held about your account, or delete it")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class AccountController {

    private final AccountExportService exports;
    private final AccountService accounts;
    private final RateLimiter exportLimit;

    public AccountController(AccountExportService exports, AccountService accounts, Clock clock) {
        this.exports = exports;
        this.accounts = accounts;
        // A copy reads many tables: a handful an hour is plenty for a person and keeps a stolen token from using it as a bulk reader.
        this.exportLimit = new RateLimiter(new RateLimit(5, Duration.ofHours(1)), clock);
    }

    @GetMapping("/export")
    @Operation(
            summary = "Download your data",
            description = "A JSON file with everything held about the signed-in account: the account and profile, ads and their photos' details, saved ads, "
                    + "conversations and the messages you sent, notifications, reports you filed and your sign-ins. Never a password, key or token.")
    @ApiResponse(responseCode = "200", description = "The file, as an attachment")
    @ApiResponse(responseCode = "429", description = "More than 5 downloads in an hour (TOO_MANY_REQUESTS)")
    public ResponseEntity<Map<String, Object>> export(Authentication authentication) {
        UUID userId = userId(authentication);
        exportLimit.check(userId.toString());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("resalemarket-my-data.json").build().toString())
                .body(exports.export(userId));
    }

    @PostMapping("/delete")
    @Operation(
            summary = "Delete your account",
            description = "For good. Needs the password and, with two-step sign-in, a current code. Your sessions end, your ads are archived with their photos and "
                    + "descriptions removed, saved ads and notifications are deleted and your name, phone number and e-mail address are removed. Messages you sent "
                    + "stay in the other person's conversation. An administrator must first have their role removed by another administrator.")
    @ApiResponse(responseCode = "204", description = "Deleted")
    @ApiResponse(responseCode = "400", description = "Wrong password or code (VALIDATION_FAILED)")
    @ApiResponse(responseCode = "422", description = "The account is an administrator's (BUSINESS_RULE_VIOLATION)")
    @ApiResponse(responseCode = "429", description = "Too many attempts (TOO_MANY_REQUESTS)")
    public ResponseEntity<Void> delete(@Valid @RequestBody DeleteAccountRequest request, Authentication authentication) {
        accounts.delete(userId(authentication), request.currentPassword(), request.code());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    /** Deny-by-default security guarantees a verified access token here; its subject is the account's id. */
    private static UUID userId(Authentication authentication) {
        return UUID.fromString(authentication.getName());
    }
}
