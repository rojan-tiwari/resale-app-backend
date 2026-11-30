package com.resalemarket.audit;

import com.resalemarket.audit.dto.AuditLogResponse;
import com.resalemarket.common.config.OpenApiConfig;
import com.resalemarket.common.response.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The audit trail for administrators. Reading it is itself restricted to administrators twice: by URL and by role. Never cached. */
@RestController
@RequestMapping("/api/v1/admin/audit-logs")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Admin", description = "Moderation and administration (administrators only)")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class AuditLogController {

    private final AuditLogService auditLogService;

    public AuditLogController(AuditLogService auditLogService) {
        this.auditLogService = auditLogService;
    }

    @GetMapping
    @Operation(
            summary = "The administrator audit trail",
            description = "Newest first, paginated (only `page` and `size` are used). Every filter is optional and they combine.")
    @ApiResponse(responseCode = "401", description = "No access token, or it is invalid or expired (UNAUTHORIZED)")
    @ApiResponse(responseCode = "403", description = "The caller is not an administrator (FORBIDDEN)")
    public ResponseEntity<PageResponse<AuditLogResponse>> list(
            @Parameter(description = "Only this kind of action") @RequestParam(required = false) AuditAction action,
            @Parameter(description = "Only actions done to this kind of thing") @RequestParam(required = false) AuditTarget targetType,
            @Parameter(description = "Only actions done to this id") @RequestParam(required = false) String targetId,
            @Parameter(description = "Only actions of this administrator") @RequestParam(required = false) UUID actorId,
            Pageable pageable) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(auditLogService.search(new AuditLogFilter(action, targetType, targetId, actorId), pageable));
    }
}
