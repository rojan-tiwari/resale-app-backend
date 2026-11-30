package com.resalemarket.dashboard.dto;

import com.resalemarket.audit.dto.AuditLogResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

@Schema(description = "The administrator's overview of the marketplace")
public record AdminDashboardResponse(
        @Schema(description = "When these figures were counted (UTC); they are reused for a short while") Instant generatedAt,
        Users users,
        Listings listings,
        Reports reports,
        Messaging messaging,
        @Schema(description = "The categories with the most live listings, most first") List<CategoryCount> topCategories,
        @Schema(description = "New accounts per day, the last 14 days, oldest first (days are Nepal days)") List<DailyCount> signupsByDay,
        @Schema(description = "New listings per day, the last 14 days, oldest first (days are Nepal days)") List<DailyCount> listingsByDay,
        @Schema(description = "The latest administrative actions, newest first") List<AuditLogResponse> recentActivity) {

    @Schema(description = "Accounts")
    public record Users(long total, long active, long suspended, long administrators, long joinedLast7Days) {
    }

    @Schema(description = "Listings")
    public record Listings(long total, long live, long pendingReview, long sold, long rejected, long createdLast7Days) {
    }

    @Schema(description = "Reports of listings")
    public record Reports(long open, long underReview, long handledLast7Days) {
    }

    @Schema(description = "Messaging")
    public record Messaging(long conversations, long messagesLast7Days) {
    }

    public record CategoryCount(Integer id, String name, long liveListings) {
    }

    public record DailyCount(LocalDate date, long count) {
    }
}
