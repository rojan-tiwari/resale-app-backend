package com.resalemarket.listing.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/** A listing as a row of the administrator's list: its card, who sells it, and why it was rejected if it was. */
@Schema(description = "A listing in the administrator's list")
public record AdminListingView(
        ListingSummaryResponse listing,
        @Schema(description = "The seller's id; their name and address are added by the administration screen") UUID sellerId,
        @Schema(description = "Why a moderator rejected it; only while it is rejected", nullable = true) String rejectionReason) {
}
