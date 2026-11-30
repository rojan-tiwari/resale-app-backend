package com.resalemarket.dashboard.dto;

import com.resalemarket.listing.dto.ListingSummaryResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "The signed-in member's overview: their listings, how they are doing, and what needs their attention")
public record MemberDashboardResponse(
        ListingCounts listings,
        @Schema(description = "Views of the member's listings, archived ones left out") long totalViews,
        @Schema(description = "Times the member's live listings are saved by other members") long favouritesReceived,
        @Schema(description = "Listings the member has saved") long savedByMe,
        @Schema(description = "Messages other people sent that the member has not read") long unreadMessages,
        @Schema(description = "In how many conversations") long unreadConversations,
        @Schema(description = "Notifications the member has not read") long unreadNotifications,
        @Schema(description = "The member's most recent listings, newest first, archived ones left out") List<ListingSummaryResponse> recentListings) {

    /** How many listings the member has in each status. */
    @Schema(description = "The member's listings by status")
    public record ListingCounts(long draft, long pendingReview, long active, long reserved, long sold, long rejected, long archived, long total) {
    }
}
