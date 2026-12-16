-- All fixtures run inside the isolated runner transaction, never the application database.
CREATE TEMP TABLE _spam_archives_before AS SELECT id FROM spam_report_archives;
INSERT INTO users(id,username,email,full_name,role) VALUES
    (pg_temp.id(0,951),'spamtest951','spam951@example.test','Reporter','USER'),
    (pg_temp.id(0,952),'spamtest952','spam952@example.test','Target','USER'),
    (pg_temp.id(0,953),'spamtest953','spam953@example.test','Context sender','USER'),
    (pg_temp.id(0,954),'spamtest954','spam954@example.test','Reviewer','ADMIN');
INSERT INTO conversations(id,type) VALUES(pg_temp.id(1,951),'DIRECT');
INSERT INTO messages(id,conversation_id,sender_user_id,content_plain)
VALUES(pg_temp.id(2,951),pg_temp.id(1,951),pg_temp.id(0,952),'Chat history stays');
INSERT INTO spam_reports(id,reporter_user_id,reported_user_id,conversation_id,reason,received_at,request_fingerprint,
    review_status,reviewed_by_user_id,reviewed_at,review_note)
VALUES(pg_temp.id(6,951),pg_temp.id(0,951),pg_temp.id(0,952),pg_temp.id(1,951),'Shared reason',
    CURRENT_TIMESTAMP - INTERVAL '1 hour',decode(repeat('ab',32),'hex'),'REVIEWED',pg_temp.id(0,954),CURRENT_TIMESTAMP,'Review note');
INSERT INTO spam_report_evidences VALUES
    (pg_temp.id(6,951),pg_temp.id(2,951),pg_temp.id(0,952),CURRENT_TIMESTAMP,'Selected and context',true,true,1),
    (pg_temp.id(6,951),pg_temp.id(2,952),pg_temp.id(0,953),CURRENT_TIMESTAMP,'Context only',false,true,2);

SAVEPOINT before_spam_purge;
DELETE FROM users WHERE id=pg_temp.id(0,951);
SELECT pg_temp.assert_true('spam/purge reporter removes the whole snapshot',
    NOT EXISTS(SELECT FROM spam_reports WHERE id=pg_temp.id(6,951))
    AND NOT EXISTS(SELECT FROM spam_report_evidences WHERE report_id=pg_temp.id(6,951)));
SELECT pg_temp.assert_true('spam/purge reporter creates unlinkable archive and retry guard',
    EXISTS(SELECT FROM spam_report_archives WHERE id<>pg_temp.id(6,951) AND selected_count=1 AND context_count=2
        AND overlap_count=1 AND evidence_count=2 AND review_status='REVIEWED')
    AND EXISTS(SELECT FROM spam_report_request_tombstones WHERE request_digest=sha256(
        convert_to('ChatSystem:spam-report-request:v1','UTF8') || decode('00','hex') || uuid_send(pg_temp.id(6,951)))));
SELECT pg_temp.assert_true('spam/purge reporter preserves chat history',
    EXISTS(SELECT FROM messages WHERE id=pg_temp.id(2,951) AND content_plain='Chat history stays'));
ROLLBACK TO before_spam_purge;
RELEASE SAVEPOINT before_spam_purge;

SAVEPOINT before_spam_purge;
DELETE FROM users WHERE id=pg_temp.id(0,952);
SELECT pg_temp.assert_true('spam/purge target removes the whole snapshot',
    NOT EXISTS(SELECT FROM spam_reports WHERE id=pg_temp.id(6,951))
    AND NOT EXISTS(SELECT FROM spam_report_evidences WHERE report_id=pg_temp.id(6,951)));
SELECT pg_temp.assert_true('spam/purge target creates unlinkable archive and retry guard',
    EXISTS(SELECT FROM spam_report_archives WHERE id<>pg_temp.id(6,951) AND selected_count=1 AND context_count=2
        AND overlap_count=1 AND evidence_count=2 AND review_status='REVIEWED')
    AND EXISTS(SELECT FROM spam_report_request_tombstones WHERE request_digest=sha256(
        convert_to('ChatSystem:spam-report-request:v1','UTF8') || decode('00','hex') || uuid_send(pg_temp.id(6,951)))));
SELECT pg_temp.assert_true('spam/purge target preserves chat history',
    EXISTS(SELECT FROM messages WHERE id=pg_temp.id(2,951) AND content_plain='Chat history stays'));
ROLLBACK TO before_spam_purge;
RELEASE SAVEPOINT before_spam_purge;

SAVEPOINT before_spam_purge;
DELETE FROM users WHERE id=pg_temp.id(0,953);
SELECT pg_temp.assert_true('spam/purge context-only sender removes the whole snapshot',
    NOT EXISTS(SELECT FROM spam_reports WHERE id=pg_temp.id(6,951))
    AND NOT EXISTS(SELECT FROM spam_report_evidences WHERE report_id=pg_temp.id(6,951)));
SELECT pg_temp.assert_true('spam/purge context-only sender creates unlinkable archive and retry guard',
    EXISTS(SELECT FROM spam_report_archives WHERE id<>pg_temp.id(6,951) AND selected_count=1 AND context_count=2
        AND overlap_count=1 AND evidence_count=2 AND review_status='REVIEWED')
    AND EXISTS(SELECT FROM spam_report_request_tombstones WHERE request_digest=sha256(
        convert_to('ChatSystem:spam-report-request:v1','UTF8') || decode('00','hex') || uuid_send(pg_temp.id(6,951)))));
SELECT pg_temp.assert_true('spam/purge context-only sender preserves chat history',
    EXISTS(SELECT FROM messages WHERE id=pg_temp.id(2,951) AND content_plain='Chat history stays'));
ROLLBACK TO before_spam_purge;
RELEASE SAVEPOINT before_spam_purge;

SAVEPOINT before_spam_purge;
DELETE FROM users WHERE id=pg_temp.id(0,954);
SELECT pg_temp.assert_true('spam/purge reviewer removes the whole snapshot',
    NOT EXISTS(SELECT FROM spam_reports WHERE id=pg_temp.id(6,951))
    AND NOT EXISTS(SELECT FROM spam_report_evidences WHERE report_id=pg_temp.id(6,951)));
SELECT pg_temp.assert_true('spam/purge reviewer creates unlinkable archive and retry guard',
    EXISTS(SELECT FROM spam_report_archives WHERE id<>pg_temp.id(6,951) AND selected_count=1 AND context_count=2
        AND overlap_count=1 AND evidence_count=2 AND review_status='REVIEWED')
    AND EXISTS(SELECT FROM spam_report_request_tombstones WHERE request_digest=sha256(
        convert_to('ChatSystem:spam-report-request:v1','UTF8') || decode('00','hex') || uuid_send(pg_temp.id(6,951)))));
SELECT pg_temp.assert_true('spam/purge reviewer preserves chat history',
    EXISTS(SELECT FROM messages WHERE id=pg_temp.id(2,951) AND content_plain='Chat history stays'));
ROLLBACK TO before_spam_purge;
RELEASE SAVEPOINT before_spam_purge;

SELECT archive_spam_report(pg_temp.id(6,951),CURRENT_TIMESTAMP + INTERVAL '4320 hours');
SELECT pg_temp.assert_true('spam/expiry leaves no original report or evidence',
    NOT EXISTS(SELECT FROM spam_reports WHERE id=pg_temp.id(6,951))
    AND NOT EXISTS(SELECT FROM spam_report_evidences WHERE report_id=pg_temp.id(6,951)));
SELECT pg_temp.assert_true('spam/archiving twice is a no-op',
    NOT archive_spam_report(pg_temp.id(6,951),CURRENT_TIMESTAMP + INTERVAL '4320 hours'));
-- All remaining fixture rows are removed by the outer test transaction rollback.
DELETE FROM spam_report_archives WHERE id NOT IN (SELECT id FROM _spam_archives_before);
DELETE FROM spam_report_request_tombstones WHERE request_digest=sha256(
    convert_to('ChatSystem:spam-report-request:v1','UTF8') || decode('00','hex') || uuid_send(pg_temp.id(6,951)));
DELETE FROM messages WHERE conversation_id=pg_temp.id(1,951);
DELETE FROM conversations WHERE id=pg_temp.id(1,951);
DELETE FROM users WHERE id IN(pg_temp.id(0,951),pg_temp.id(0,952),pg_temp.id(0,953),pg_temp.id(0,954));
DROP TABLE _spam_archives_before;
