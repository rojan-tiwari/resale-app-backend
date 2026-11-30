package com.resalemarket.report.dto;

import com.resalemarket.report.entity.ReportReason;
import com.resalemarket.report.entity.ReportStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** A report as a row of the administrator's queue; the reporter, the reviewer and the listing are ids that the administration screen names. */
@Schema(description = "A report in the administrator's queue")
public record AdminReportView(
        UUID id,
        UUID listingId,
        UUID reporterId,
        ReportReason reason,
        @Schema(nullable = true) String description,
        ReportStatus status,
        @Schema(description = "The administrator who last acted on it", nullable = true) UUID reviewedBy,
        @Schema(description = "UTC", nullable = true) Instant reviewedAt,
        @Schema(nullable = true) String resolutionNote,
        @Schema(description = "UTC") Instant createdAt,
        @Schema(description = "Reports about the same listing that still wait for a decision, this one included when it does")
                long unhandledOnListing) {
}
