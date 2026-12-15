-- In-place upgrade for an existing Auth/Analytics development database.
-- No DROP, no TRUNCATE, no new database, no changes to existing accounts/data.
-- Run with psql from the repository root or the mounted Docker script directory.
\set ON_ERROR_STOP on
BEGIN;
CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE EXTENSION IF NOT EXISTS unaccent;

-- One request per send attempt. The client supplies a stable id for retries.
CREATE TABLE IF NOT EXISTS friend_requests (
    id UUID PRIMARY KEY,
    sender_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    recipient_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    status TEXT NOT NULL DEFAULT 'PENDING',
    cancel_reason TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    resolved_at TIMESTAMPTZ,
    CONSTRAINT friend_requests_distinct_users_check CHECK (sender_id <> recipient_id),
    CONSTRAINT friend_requests_status_check CHECK (
        status IN ('PENDING', 'ACCEPTED', 'REJECTED', 'CANCELLED')),
    CONSTRAINT friend_requests_created_at_check CHECK (isfinite(created_at)),
    CONSTRAINT friend_requests_resolution_check CHECK (
        (status = 'PENDING' AND resolved_at IS NULL AND cancel_reason IS NULL)
        OR (status IN ('ACCEPTED', 'REJECTED') AND resolved_at IS NOT NULL
            AND isfinite(resolved_at) AND resolved_at >= created_at AND cancel_reason IS NULL)
        OR (status = 'CANCELLED' AND resolved_at IS NOT NULL
            AND isfinite(resolved_at) AND resolved_at >= created_at
            AND cancel_reason IS NOT NULL
            AND cancel_reason IN ('SENDER_WITHDREW', 'BLOCKED'))
    )
);
-- A pending request excludes a second request in either direction.
CREATE UNIQUE INDEX IF NOT EXISTS friend_requests_pending_pair_uq ON friend_requests (
    LEAST(sender_id, recipient_id), GREATEST(sender_id, recipient_id))
    WHERE status = 'PENDING';
CREATE INDEX IF NOT EXISTS friend_requests_recipient_pending_idx ON friend_requests (recipient_id, created_at DESC)
    WHERE status = 'PENDING';
CREATE INDEX IF NOT EXISTS friend_requests_sender_pending_idx ON friend_requests (sender_id, created_at DESC)
    WHERE status = 'PENDING';

-- A canonical unordered pair represents a two-way friendship.
CREATE TABLE IF NOT EXISTS friendships (
    user_low_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    user_high_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_low_id, user_high_id),
    CONSTRAINT friendships_order_check CHECK (user_low_id < user_high_id),
    CONSTRAINT friendships_created_at_check CHECK (isfinite(created_at))
);
CREATE INDEX IF NOT EXISTS friendships_user_high_idx ON friendships (user_high_id, user_low_id);

-- Blocks are directional. Either direction suppresses direct interaction in server logic.
CREATE TABLE IF NOT EXISTS blocks (
    blocker_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    blocked_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (blocker_id, blocked_id),
    CONSTRAINT blocks_distinct_users_check CHECK (blocker_id <> blocked_id),
    CONSTRAINT blocks_created_at_check CHECK (isfinite(created_at))
);
CREATE INDEX IF NOT EXISTS blocks_blocked_idx ON blocks (blocked_id, blocker_id);

-- Account status, request transitions, and block/friendship atomicity are server rules.
-- Soft deletion preserves rows; physical account purge cascades through these FKs.

-- Presence already queries active direct-conversation memberships. Install that existing
-- domain DDL only when ALL of its tables are absent; never replay it over existing tables.
DO $$
DECLARE existing_tables integer;
BEGIN
    SELECT count(*) INTO existing_tables FROM pg_tables WHERE schemaname = 'public'
        AND tablename IN ('conversations', 'conversation_members', 'messages', 'message_deletions',
            'e2ee_devices', 'e2ee_key_backups', 'e2ee_group_key_epochs', 'e2ee_group_key_envelopes',
            'spam_reports', 'spam_report_evidences', 'spam_report_archives', 'spam_report_request_tombstones');
    IF existing_tables NOT IN (0, 12) THEN
        RAISE EXCEPTION 'Messaging schema is partially installed; stop and reconcile it before this upgrade';
    END IF;
END $$;
SELECT to_regclass('public.conversations') IS NULL AS install_messaging \gset
\if :install_messaging
\ir ../sql/20-messaging-e2ee-spam.sql
\endif
COMMIT;
