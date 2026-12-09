\set ON_ERROR_STOP on
BEGIN;
-- Reuse the existing database. Never reset or change existing account data.
CREATE EXTENSION IF NOT EXISTS pg_trgm;
SELECT count(*) = 0 AS messaging_absent, count(*) = 8 AS messaging_complete
FROM (VALUES ('conversations'),('conversation_members'),('messages'),('message_deletions'),
    ('e2ee_devices'),('e2ee_key_backups'),('e2ee_group_key_epochs'),('e2ee_group_key_envelopes')) AS t(name)
WHERE to_regclass('public.' || name) IS NOT NULL \gset
SELECT count(*) = 0 AS spam_absent, count(*) = 4 AS spam_complete
FROM (VALUES ('spam_reports'),('spam_report_evidences'),('spam_report_archives'),('spam_report_request_tombstones')) AS t(name)
WHERE to_regclass('public.' || name) IS NOT NULL \gset
\if :messaging_absent
    \if :spam_absent
        \ir ../sql/20-messaging-e2ee-spam.sql
    \else
        DO $$ BEGIN RAISE EXCEPTION 'Partial schema: inspect existing messaging/spam tables first'; END $$;
    \endif
\elif :messaging_complete
    \if :spam_absent
        \ir ../sql/21-spam-reports.sql
    \elif :spam_complete
        \echo Spam tables already present; installing retention functions without changing rows.
    \else
        DO $$ BEGIN RAISE EXCEPTION 'Partial spam schema: inspect before upgrading'; END $$;
    \endif
\else
    DO $$ BEGIN RAISE EXCEPTION 'Partial messaging schema: inspect before upgrading'; END $$;
\endif
\ir ../sql/22-spam-lifecycle.sql
COMMIT;
