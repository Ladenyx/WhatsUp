-- DEC-10: one atomic path for expiry and purge; no original-ID mapping in archives.
-- Installing these functions/trigger changes no existing rows.
CREATE OR REPLACE FUNCTION archive_spam_report(p_id UUID, p_now TIMESTAMPTZ) RETURNS BOOLEAN
LANGUAGE plpgsql AS $$
BEGIN
    PERFORM pg_advisory_xact_lock(hashtextextended(p_id::text,26));
    PERFORM 1 FROM spam_reports WHERE id=p_id FOR UPDATE;
    IF NOT FOUND THEN RETURN false; END IF;
    INSERT INTO spam_report_archives(received_on,reviewed_on,archived_on,review_status,
        selected_count,context_count,overlap_count,evidence_count)
    SELECT (r.received_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date,
        (r.reviewed_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date,
        (p_now AT TIME ZONE 'Asia/Ho_Chi_Minh')::date,r.review_status,
        COUNT(*) FILTER(WHERE e.is_selected),COUNT(*) FILTER(WHERE e.is_context),
        COUNT(*) FILTER(WHERE e.is_selected AND e.is_context),COUNT(*)
    FROM spam_reports r JOIN spam_report_evidences e ON e.report_id=r.id
    WHERE r.id=p_id GROUP BY r.id;
    INSERT INTO spam_report_request_tombstones(request_digest)
    VALUES (sha256(convert_to('ChatSystem:spam-report-request:v1','UTF8') || decode('00','hex') || uuid_send(p_id)))
    ON CONFLICT DO NOTHING;
    DELETE FROM spam_reports WHERE id=p_id;
    RETURN true;
END $$;

CREATE OR REPLACE FUNCTION archive_spam_before_account_purge() RETURNS TRIGGER
LANGUAGE plpgsql AS $$
DECLARE report_id UUID;
BEGIN
    FOR report_id IN
        SELECT r.id FROM spam_reports r WHERE r.reporter_user_id=OLD.id OR r.reported_user_id=OLD.id
            OR r.reviewed_by_user_id=OLD.id
            OR EXISTS (SELECT 1 FROM spam_report_evidences e WHERE e.report_id=r.id AND e.sender_user_id=OLD.id)
        ORDER BY r.id
    LOOP
        PERFORM archive_spam_report(report_id,clock_timestamp());
    END LOOP;
    RETURN OLD;
END $$;
CREATE OR REPLACE TRIGGER users_spam_purge_archive
    BEFORE DELETE ON users FOR EACH ROW EXECUTE FUNCTION archive_spam_before_account_purge();
