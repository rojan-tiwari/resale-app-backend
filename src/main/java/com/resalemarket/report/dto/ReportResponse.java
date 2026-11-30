package com.resalemarket.report.dto;

import com.resalemarket.report.entity.ReportReason;
import com.resalemarket.report.entity.ReportStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

@Schema(description = "A report the member filed")
public record ReportResponse(UUID id, UUID listingId, ReportReason reason, ReportStatus status, @Schema(description = "UTC") Instant createdAt) {
}
