package com.resalemarket.audit;

import java.util.UUID;

/** What the audit screen may narrow the trail by; every part is optional. */
public record AuditLogFilter(AuditAction action, AuditTarget targetType, String targetId, UUID actorId) {

    public AuditLogFilter {
        targetId = targetId == null || targetId.isBlank() ? null : targetId.strip();
    }
}
