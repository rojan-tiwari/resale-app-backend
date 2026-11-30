package com.resalemarket.report.dto;

import com.resalemarket.report.entity.ReportStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Schema(description = "An administrator's decision on a report")
public record ReportReviewRequest(
        @Schema(description = "UNDER_REVIEW to take it up, RESOLVED when action was taken, DISMISSED when there is no violation", example = "RESOLVED")
                @NotNull ReportStatus status,
        @Schema(description = "Kept on the report and the audit trail; shown to the seller as the reason when the listing is taken down. "
                + "Required with `removeListing`; at most 500 characters in that case, 1000 otherwise", nullable = true)
                @Size(max = 1000, message = "must be at most 1000 characters")
                String note,
        @Schema(description = "With RESOLVED: reject the reported listing (the seller sees the note as the reason) and close every other unhandled "
                + "report about it", nullable = true)
                Boolean removeListing) {

    public ReportReviewRequest {
        note = note == null || note.isBlank() ? null : note.strip();
    }

    public boolean removesListing() {
        return Boolean.TRUE.equals(removeListing);
    }
}
