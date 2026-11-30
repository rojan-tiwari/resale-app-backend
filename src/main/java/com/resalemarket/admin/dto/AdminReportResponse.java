package com.resalemarket.admin.dto;

import com.resalemarket.report.dto.AdminReportView;
import com.resalemarket.report.entity.ReportReason;
import com.resalemarket.report.entity.ReportStatus;
import com.resalemarket.user.dto.AdminUserSummary;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

@Schema(description = "A report in the administrator's queue, with the listing it is about and who filed it")
public record AdminReportResponse(
        UUID id,
        ReportReason reason,
        @Schema(nullable = true) String description,
        ReportStatus status,
        @Schema(description = "UTC") Instant createdAt,
        @Schema(description = "UTC", nullable = true) Instant reviewedAt,
        @Schema(nullable = true) String resolutionNote,
        @Schema(description = "Who filed it; null when the account is unknown", nullable = true) AdminUserSummary reporter,
        @Schema(description = "The administrator who last acted on it", nullable = true) AdminUserSummary reviewer,
        @Schema(description = "The listing it is about, whatever its status now; null when it is unknown", nullable = true) AdminListingResponse listing) {

    public static AdminReportResponse of(AdminReportView view, AdminUserSummary reporter, AdminUserSummary reviewer, AdminListingResponse listing) {
        return new AdminReportResponse(
                view.id(), view.reason(), view.description(), view.status(), view.createdAt(), view.reviewedAt(), view.resolutionNote(), reporter, reviewer, listing);
    }
}
