package com.resalemarket.audit.dto;

import com.resalemarket.audit.AuditAction;
import com.resalemarket.audit.AuditTarget;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Schema(description = "One entry of the administrator audit trail")
public record AuditLogResponse(
        @Schema(example = "1042") long id,
        @Schema(description = "The administrator; null when no person acted (start-up) or the account no longer exists", nullable = true)
                UUID actorId,
        @Schema(description = "The administrator's address when the action was done: it stays readable after the account is gone", nullable = true)
                String actorEmail,
        AuditAction action,
        AuditTarget targetType,
        @Schema(description = "The id of what the action was done to", nullable = true, example = "7c9e6679-7425-40de-944b-e07fc1f90ae7") String targetId,
        @Schema(description = "Facts of the action (a reason, the old and new status), never a secret") Map<String, Object> details,
        @Schema(description = "Where the request came from", nullable = true) String ipAddress,
        @Schema(description = "UTC") Instant createdAt) {
}
