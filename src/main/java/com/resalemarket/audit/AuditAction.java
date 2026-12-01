package com.resalemarket.audit;

/** What an administrator did. Stored as text in {@code admin_audit_logs.action}; a new kind needs no migration. */
public enum AuditAction {
    /** The first administrator account was created from the environment at start-up (no person acted). */
    ADMIN_BOOTSTRAPPED,
    USER_SUSPENDED,
    USER_REACTIVATED,
    /** An administrator gave the administrator role to a member. */
    USER_ADMIN_GRANTED,
    /** An administrator took the administrator role from another administrator. */
    USER_ADMIN_REVOKED,
    /** An administrator removed the two-step sign-in of an account whose owner lost the phone and the recovery codes. */
    USER_TWO_STEP_RESET,
    /** A listing that waited for review was approved and went live. */
    LISTING_APPROVED,
    LISTING_REJECTED,
    /** A live listing was archived by an administrator. */
    LISTING_TAKEN_DOWN,
    CATEGORY_CREATED,
    CATEGORY_UPDATED,
    CATEGORY_ACTIVATED,
    CATEGORY_DEACTIVATED,
    REPORT_REVIEW_STARTED,
    REPORT_RESOLVED,
    REPORT_DISMISSED
}
