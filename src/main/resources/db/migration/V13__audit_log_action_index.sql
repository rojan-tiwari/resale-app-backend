-- =============================================================================
-- V13: Filter the administrator audit trail by action
--
-- The audit screen filters by what was done ("show me every suspension"), newest first. The trail only grows, so the filter is
-- served by an index of its own instead of reading every row.
-- =============================================================================

CREATE INDEX idx_admin_audit_logs_action ON admin_audit_logs (action, created_at DESC);
