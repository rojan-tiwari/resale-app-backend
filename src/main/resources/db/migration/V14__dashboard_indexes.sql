-- =============================================================================
-- V14: Indexes for the administrator dashboard
--
-- The dashboard counts what happened in the last days (new accounts, new listings, messages sent) and draws the last two weeks day by
-- day. Without an index on the creation time each of those would read the whole table. They are plain b-tree indexes on a column that
-- only ever grows, so writes append at the right-hand end and stay cheap.
-- =============================================================================

CREATE INDEX idx_users_created_at ON users (created_at DESC);
CREATE INDEX idx_listings_created_at ON listings (created_at DESC);
CREATE INDEX idx_messages_created_at ON messages (created_at DESC);
