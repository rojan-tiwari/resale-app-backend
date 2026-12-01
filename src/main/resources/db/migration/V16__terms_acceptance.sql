-- =============================================================================
-- V16: Record that the terms were accepted when the account was created
--
-- terms_accepted_at / terms_version are NULL for accounts that were not made
-- through the sign-up form (the first administrator from the environment) and
-- for accounts that existed before the terms were introduced.
-- =============================================================================

ALTER TABLE users
    ADD COLUMN terms_accepted_at TIMESTAMPTZ,
    ADD COLUMN terms_version     VARCHAR(20),
    ADD CONSTRAINT chk_users_terms_pair CHECK ((terms_accepted_at IS NULL) = (terms_version IS NULL));
