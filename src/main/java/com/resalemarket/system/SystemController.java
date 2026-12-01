package com.resalemarket.system;

import com.resalemarket.common.config.LegalProperties;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/system")
@Tag(name = "System", description = "Health and build information")
public class SystemController {

    private final SystemInfoService systemInfoService;
    private final LegalProperties legal;

    public SystemController(SystemInfoService systemInfoService, LegalProperties legal) {
        this.systemInfoService = systemInfoService;
        this.legal = legal;
    }

    @GetMapping("/legal")
    @Operation(summary = "Who runs the marketplace and which terms apply", description = "Public. Feeds the terms and privacy pages; cacheable for a few minutes.")
    public ResponseEntity<LegalResponse> legal() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(java.time.Duration.ofMinutes(5)).cachePublic())
                .body(new LegalResponse(legal.operatorName(), legal.contactEmail(), legal.termsVersion()));
    }

    @GetMapping("/ping")
    @Operation(
            summary = "Check that the API and database are reachable",
            description = "Public. Always answers 200 while the API is up; a database failure is reported "
                    + "in the payload (database.status = DOWN). Use /actuator/health for load balancers.")
    public ResponseEntity<SystemInfoResponse> ping() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(systemInfoService.getSystemInfo());
    }
}
