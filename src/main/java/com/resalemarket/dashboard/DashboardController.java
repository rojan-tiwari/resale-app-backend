package com.resalemarket.dashboard;

import com.resalemarket.common.config.OpenApiConfig;
import com.resalemarket.dashboard.dto.MemberDashboardResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in member's overview. Needs an access token and is about that member only; never cached. */
@RestController
@RequestMapping("/api/v1/dashboard")
@Tag(name = "Dashboard", description = "The member's own overview")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class DashboardController {

    private final DashboardService dashboardService;

    public DashboardController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    @GetMapping
    @Operation(
            summary = "My dashboard",
            description = "My listings by status, their views, how many people saved them, what I saved, what I have not read (messages and "
                    + "notifications) and my five newest listings.")
    public ResponseEntity<MemberDashboardResponse> mine(Authentication authentication) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(dashboardService.member(UUID.fromString(authentication.getName())));
    }
}
