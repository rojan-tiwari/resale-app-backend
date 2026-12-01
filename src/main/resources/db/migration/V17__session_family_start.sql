-- =============================================================================
-- V17: Remember when a session began
--
-- A refresh token is exchanged for a new one at every use, so a person who keeps
-- coming back would stay signed in for ever. family_started_at is the time the
-- first token of the session (the sign-in) was issued, kept by every token that
-- descends from it, so a session can be ended at an absolute age
-- (app.auth.session.max-age) however busy it is.
-- =============================================================================

ALTER TABLE refresh_tokens ADD COLUMN family_started_at TIMESTAMPTZ;

UPDATE refresh_tokens t
SET family_started_at = f.started
FROM (SELECT family_id, min(issued_at) AS started FROM refresh_tokens GROUP BY family_id) f
WHERE f.family_id = t.family_id;

ALTER TABLE refresh_tokens ALTER COLUMN family_started_at SET NOT NULL;

ALTER TABLE refresh_tokens
    ADD CONSTRAINT chk_refresh_tokens_family_start CHECK (family_started_at <= issued_at);
