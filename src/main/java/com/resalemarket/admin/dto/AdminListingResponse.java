package com.resalemarket.admin.dto;

import com.resalemarket.listing.dto.AdminListingView;
import com.resalemarket.listing.dto.ListingSummaryResponse;
import com.resalemarket.user.dto.AdminUserSummary;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A listing in the administrator's list, with who sells it")
public record AdminListingResponse(
        ListingSummaryResponse listing,
        @Schema(description = "Who sells it, whatever the standing of their account; null when the account is unknown", nullable = true)
                AdminUserSummary seller,
        @Schema(description = "Why a moderator rejected it; only while it is rejected", nullable = true) String rejectionReason,
        @Schema(description = "Reports about it that still wait for a decision") long unhandledReports) {

    public static AdminListingResponse of(AdminListingView view, AdminUserSummary seller, long unhandledReports) {
        return new AdminListingResponse(view.listing(), seller, view.rejectionReason(), unhandledReports);
    }
}
