package com.resalemarket.report.dto;

import com.resalemarket.report.entity.ReportReason;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

@Schema(description = "Reporting a listing")
public record ReportRequest(
        @Schema(description = "The listing to report; it must be live") @NotNull UUID listingId,
        @Schema(example = "SCAM_FRAUD") @NotNull ReportReason reason,
        @Schema(description = "What is wrong; required for OTHER, at most 1000 characters", nullable = true)
                @Size(max = 1000, message = "must be at most 1000 characters")
                String description) {

    public ReportRequest {
        description = description == null || description.isBlank() ? null : description.strip();
    }
}
