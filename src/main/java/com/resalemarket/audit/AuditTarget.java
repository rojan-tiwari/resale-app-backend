package com.resalemarket.audit;

/** The kind of thing an audited action was done to. Stored as text in {@code admin_audit_logs.target_type}. */
public enum AuditTarget {
    USER,
    LISTING,
    CATEGORY,
    REPORT
}
