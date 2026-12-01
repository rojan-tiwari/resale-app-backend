-- =============================================================================
-- V15: Two-step sign-in with an authenticator app (TOTP, RFC 6238)
--
-- user_totp holds at most one credential per account. The secret is stored
-- encrypted (AES-256-GCM, bound to the user id) and never leaves the server
-- after the setup screen. A row with confirmed_at NULL is a setup that was
-- started but not finished: it does not protect the account yet.
--
-- last_used_step is the 30-second time step of the last accepted code; a code
-- is only accepted for a later step, so a code that was seen once (over a
-- shoulder, in a phishing page) cannot be replayed.
--
-- user_recovery_codes are single-use codes for a lost phone. They are stored as
-- keyed hashes (HMAC-SHA256 with a server-side key), never in the clear.
-- Both tables cascade with the account.
-- =============================================================================

CREATE TABLE user_totp (
    user_id          UUID         PRIMARY KEY,
    secret_encrypted VARCHAR(255) NOT NULL,
    confirmed_at     TIMESTAMPTZ,
    last_used_step   BIGINT       NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT fk_user_totp_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT chk_user_totp_step CHECK (last_used_step >= 0)
);

CREATE TABLE user_recovery_codes (
    id         UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id    UUID        NOT NULL,
    code_hash  CHAR(64)    NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    used_at    TIMESTAMPTZ,
    CONSTRAINT fk_user_recovery_codes_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT uq_user_recovery_codes_hash UNIQUE (code_hash)
);

CREATE INDEX idx_user_recovery_codes_user ON user_recovery_codes (user_id);
