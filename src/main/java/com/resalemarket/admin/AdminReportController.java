package com.resalemarket.admin;

import com.resalemarket.admin.dto.AdminReportResponse;
import com.resalemarket.common.config.OpenApiConfig;
import com.resalemarket.common.response.PageResponse;
import com.resalemarket.report.ReportCriteria;
import com.resalemarket.report.dto.ReportReviewRequest;
import com.resalemarket.report.entity.ReportReason;
import com.resalemarket.report.entity.ReportStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The report queue for administrators. Closed to everybody else by URL and by role; responses are never cached. */
@RestController
@RequestMapping("/api/v1/admin/reports")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Admin", description = "Moderation and administration (administrators only)")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class AdminReportController {

    private static final CacheControl NO_STORE = CacheControl.noStore();

    private final AdminReportService reports;

    public AdminReportController(AdminReportService reports) {
        this.reports = reports;
    }

    @GetMapping
    @Operation(
            summary = "Reports",
            description = "Paginated (only `page` and `size` are used). Reports that wait for a decision (`status=OPEN` or `UNDER_REVIEW`) come oldest "
                    + "first, so the queue is worked in the order it arrived; handled ones and the unfiltered list newest first.")
    @ApiResponse(responseCode = "403", description = "The caller is not an administrator (FORBIDDEN)")
    public ResponseEntity<PageResponse<AdminReportResponse>> list(
            @Parameter(description = "Only reports in this status") @RequestParam(required = false) ReportStatus status,
            @Parameter(description = "Only reports for this reason") @RequestParam(required = false) ReportReason reason,
            @Parameter(description = "Only reports about this listing") @RequestParam(required = false) UUID listingId,
            Pageable pageable) {
        return ResponseEntity.ok().cacheControl(NO_STORE).body(reports.list(new ReportCriteria(status, reason, listingId), pageable));
    }

    @GetMapping("/{id}")
    @Operation(summary = "One report")
    @ApiResponse(responseCode = "404", description = "No such report (NOT_FOUND)")
    public ResponseEntity<AdminReportResponse> get(@PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(NO_STORE).body(reports.get(id));
    }

    @PatchMapping("/{id}")
    @Operation(
            summary = "Decide on a report",
            description = "`UNDER_REVIEW` takes it up; `RESOLVED` closes it as upheld, and with `removeListing` also takes the listing down (the seller "
                    + "sees `note` as the reason) and closes every other unhandled report about it; `DISMISSED` closes it as unfounded. The reporter "
                    + "is notified of the outcome, and the decision is written to the audit trail. A handled report is final.")
    @ApiResponse(responseCode = "400", description = "OPEN as the new status, or a take-down without RESOLVED or without a note (VALIDATION_FAILED)")
    @ApiResponse(responseCode = "404", description = "No such report (NOT_FOUND)")
    @ApiResponse(responseCode = "422", description = "The report was already handled, or the move is not allowed (BUSINESS_RULE_VIOLATION)")
    public ResponseEntity<AdminReportResponse> review(
            @PathVariable UUID id, @Valid @RequestBody ReportReviewRequest request, Authentication authentication) {
        return ResponseEntity.ok().cacheControl(NO_STORE).body(reports.review(UUID.fromString(authentication.getName()), id, request));
    }
}
