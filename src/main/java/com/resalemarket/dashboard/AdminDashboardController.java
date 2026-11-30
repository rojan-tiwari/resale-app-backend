package com.resalemarket.dashboard;

import com.resalemarket.common.config.OpenApiConfig;
import com.resalemarket.dashboard.dto.AdminDashboardResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The administrator's overview. Closed to everybody else by URL and by role; never cached by browsers. */
@RestController
@RequestMapping("/api/v1/admin/dashboard")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Admin", description = "Moderation and administration (administrators only)")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class AdminDashboardController {

    private final DashboardService dashboardService;

    public AdminDashboardController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    @GetMapping
    @Operation(
            summary = "Marketplace overview",
            description = "Accounts, listings, reports and messages (with what happened in the last seven days), the categories with the most live "
                    + "listings, new accounts and new listings for each of the last 14 days, and the latest administrative actions. The figures are "
                    + "reused on the server for 30 seconds (`generatedAt` says when they were counted).")
    @ApiResponse(responseCode = "403", description = "The caller is not an administrator (FORBIDDEN)")
    public ResponseEntity<AdminDashboardResponse> overview() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(dashboardService.admin());
    }
}
