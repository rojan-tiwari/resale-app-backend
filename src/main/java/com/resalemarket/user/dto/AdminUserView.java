package com.resalemarket.user.dto;

import com.resalemarket.user.entity.UserStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** An account as an administrator sees it: with the e-mail address and the standing of the account, never the password hash. */
@Schema(description = "An account as seen by an administrator")
public record AdminUserView(
        UUID id,
        @Schema(example = "sita.sharma@example.com") String email,
        @Schema(example = "Sita Sharma") String displayName,
        @Schema(nullable = true, example = "+9779812345678") String phone,
        UserStatus status,
        @Schema(description = "Role names, sorted", example = "[\"ROLE_USER\"]") List<String> roles,
        @Schema(description = "UTC") Instant createdAt,
        @Schema(description = "The last successful sign-in (UTC)", nullable = true) Instant lastLoginAt,
        @Schema(description = "While the account is locked after wrong passwords (UTC)", nullable = true) Instant lockedUntil,
        @Schema(description = "When it was suspended (UTC); only for a suspended account", nullable = true) Instant suspendedAt,
        @Schema(description = "Why it was suspended; only for a suspended account", nullable = true) String suspensionReason) {
}
