package com.resalemarket.admin.dto;

import com.resalemarket.listing.dto.SellerListingCounts;
import com.resalemarket.user.dto.AdminUserView;
import com.resalemarket.user.entity.UserStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Schema(description = "An account as an administrator sees it, with how many listings it has")
public record AdminUserResponse(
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
        @Schema(description = "Why it was suspended; only for a suspended account", nullable = true) String suspensionReason,
        @Schema(description = "Listings the public can see now") long liveListings,
        @Schema(description = "All listings, whatever their status") long totalListings,
        @Schema(description = "Whether the account signs in with a code from an authenticator app") boolean twoStepEnabled) {

    public static AdminUserResponse of(AdminUserView user, SellerListingCounts counts, boolean twoStepEnabled) {
        return new AdminUserResponse(
                user.id(),
                user.email(),
                user.displayName(),
                user.phone(),
                user.status(),
                user.roles(),
                user.createdAt(),
                user.lastLoginAt(),
                user.lockedUntil(),
                user.suspendedAt(),
                user.suspensionReason(),
                counts.live(),
                counts.total(),
                twoStepEnabled);
    }
}
