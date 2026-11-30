package com.resalemarket.report;

import com.resalemarket.common.config.OpenApiConfig;
import com.resalemarket.report.dto.ReportRequest;
import com.resalemarket.report.dto.ReportResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Reporting a listing. Needs an access token; responses are never cached. The moderation of reports is under {@code /admin/reports}. */
@RestController
@RequestMapping("/api/v1/reports")
@Tag(name = "Reports", description = "Report a suspicious listing")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class ReportController {

    private final ReportService reportService;
    private final ReportRateLimits rateLimits;

    public ReportController(ReportService reportService, ReportRateLimits rateLimits) {
        this.reportService = reportService;
        this.rateLimits = rateLimits;
    }

    @PostMapping
    @Operation(
            summary = "Report a listing",
            description = "A member reports a live listing that is not their own: a scam, a misleading description, a prohibited item, a duplicate, "
                    + "spam, or something else (which needs an explanation). One unhandled report per member and listing. The outcome arrives "
                    + "as a notification.")
    @ApiResponse(responseCode = "201", description = "Reported")
    @ApiResponse(responseCode = "400", description = "Invalid input, or `OTHER` without a description (VALIDATION_FAILED)")
    @ApiResponse(responseCode = "404", description = "No such listing, or it is not live (NOT_FOUND)")
    @ApiResponse(responseCode = "409", description = "The member already has an unhandled report about it (CONFLICT)")
    @ApiResponse(responseCode = "422", description = "The member's own listing (BUSINESS_RULE_VIOLATION)")
    @ApiResponse(responseCode = "429", description = "Too many reports recently (TOO_MANY_REQUESTS)")
    public ResponseEntity<ReportResponse> file(Authentication authentication, @Valid @RequestBody ReportRequest request) {
        UUID reporterId = UUID.fromString(authentication.getName());
        rateLimits.file(reporterId);
        ReportResponse filed = reportService.file(reporterId, request);
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(filed);
    }
}
