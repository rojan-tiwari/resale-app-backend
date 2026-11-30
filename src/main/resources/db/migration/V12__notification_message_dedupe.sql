-- =============================================================================
-- V12: One unread "new message" notification per conversation
--
-- A chat of twenty messages must not put twenty entries into the recipient's notification list. The first message of a run
-- creates a NEW_MESSAGE notification; later messages find it still unread and add nothing (INSERT ... ON CONFLICT DO NOTHING);
-- opening the conversation marks it read, so the next message starts a new one. Making it a unique index, not a check in the
-- code, keeps it true when two messages arrive at the same moment.
-- =============================================================================

CREATE UNIQUE INDEX ux_notifications_unread_message
    ON notifications (user_id, reference_id)
    WHERE type = 'NEW_MESSAGE' AND read_at IS NULL;

-- Housekeeping (Phase 7) deletes old, already-read notifications; this keeps that scan off the whole table.
CREATE INDEX idx_notifications_read_at ON notifications (read_at)
    WHERE read_at IS NOT NULL;
