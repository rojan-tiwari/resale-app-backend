/**
 * <b>Audit trail</b> (Phase 6).
 *
 * <p>An append-only record of what administrators did: suspending an account, approving or removing a listing, handling a report,
 * changing a category. Owns {@code admin_audit_logs} and depends on no other module, so any module may record an action through
 * {@link com.resalemarket.audit.AuditLogService} without creating a cycle. A record is written in the transaction of the action it
 * describes: either both happen or neither does. Nothing here updates or deletes a row.
 */
package com.resalemarket.audit;
