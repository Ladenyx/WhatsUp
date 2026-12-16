-- Opt-in manual fixtures only. Never reset passwords, account status, relationships or old reports.
-- New accounts: spamreporter / User@123, spamsender / User@123, spamadmin / Admin@123.
\set ON_ERROR_STOP on
BEGIN;
INSERT INTO public.users(username,email,full_name,role,status,password_hash,email_verified_at)
SELECT v.username,v.username || '@spam-demo.local',v.name,v.role,'ACTIVE',v.hash,CURRENT_TIMESTAMP
FROM (VALUES
    ('spamreporter','Người báo cáo demo','USER','pbkdf2$sha256$65536$V2hhdHNVcFVzZXJTYWx0MQ==$g5dLpqBRue3mhrFRB+Xvbc91lZ1ojydYcTPWXhAPJAI='),
    ('spamsender','Người gửi demo','USER','pbkdf2$sha256$65536$V2hhdHNVcFVzZXJTYWx0MQ==$g5dLpqBRue3mhrFRB+Xvbc91lZ1ojydYcTPWXhAPJAI='),
    ('spamadmin','Admin kiểm duyệt demo','ADMIN','pbkdf2$sha256$65536$V2hhdHNVcEFkbWluU2FsdA==$aXmt/Mq+SpYsUB63qBsjcmXrmetLHFiThTOSbsY/hnQ=')
) AS v(username,name,role,hash)
WHERE NOT EXISTS (SELECT 1 FROM public.users u WHERE lower(u.username)=v.username);

INSERT INTO public.conversations(id,type,created_by_user_id,created_at)
SELECT '26000000-0000-4000-8000-000000000001','DIRECT',id,CURRENT_TIMESTAMP - INTERVAL '1 day'
FROM public.users WHERE username='spamreporter'
ON CONFLICT(id) DO NOTHING;
INSERT INTO public.conversation_members(conversation_id,user_id,joined_at)
SELECT '26000000-0000-4000-8000-000000000001',id,CURRENT_TIMESTAMP - INTERVAL '1 day'
FROM public.users WHERE username IN ('spamreporter','spamsender')
ON CONFLICT(conversation_id,user_id) DO NOTHING;
INSERT INTO public.messages(id,conversation_id,sender_user_id,created_at,content_plain)
SELECT v.id,'26000000-0000-4000-8000-000000000001',u.id,CURRENT_TIMESTAMP - v.age,v.content
FROM (VALUES
    ('26000000-0000-4000-8000-000000000011'::uuid,'spamreporter',INTERVAL '4 hours','Ban dang gui noi dung gi?'),
    ('26000000-0000-4000-8000-000000000012'::uuid,'spamsender',INTERVAL '3 hours','Nhan uu dai hom nay! Day la tin demo.'),
    ('26000000-0000-4000-8000-000000000013'::uuid,'spamsender',INTERVAL '2 hours','Noi dung quang cao lap lai de thu bao cao.')
) AS v(id,username,age,content) JOIN public.users u ON u.username=v.username
ON CONFLICT(id) DO NOTHING;

-- Canonical bytes for these fixtures follow DEC-10 exactly, not arbitrary placeholder fingerprints.
WITH parties AS (
    SELECT r.id AS reporter,t.id AS target,a.id AS admin FROM public.users r,public.users t,public.users a
    WHERE r.username='spamreporter' AND t.username='spamsender' AND a.username='spamadmin'
), evidence AS (
    SELECT m.*,m.id='26000000-0000-4000-8000-000000000012'::uuid AS selected,
        row_number() OVER(ORDER BY m.created_at,m.id)::integer AS display_order
    FROM public.messages m WHERE m.conversation_id='26000000-0000-4000-8000-000000000001'
      AND m.id IN ('26000000-0000-4000-8000-000000000011','26000000-0000-4000-8000-000000000012','26000000-0000-4000-8000-000000000013')
), canonical_evidence AS (
    SELECT '[' || string_agg(format(
        '{"source_message_id":%s,"sender_user_id":%s,"message_created_at":%s,"content_plain":%s,"is_selected":%s,"is_context":true,"display_order":%s}',
        to_json(id::text),to_json(sender_user_id::text),
        to_json(to_char(created_at AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"')),
        to_json(content_plain),CASE WHEN selected THEN 'true' ELSE 'false' END,display_order),',' ORDER BY display_order) || ']' AS payload
    FROM evidence
), fixtures AS (
    SELECT v.*,p.*,format('{"id":%s,"reporter_user_id":%s,"reported_user_id":%s,"conversation_id":"26000000-0000-4000-8000-000000000001","reason":%s,"evidence":%s}',
        to_json(v.id::text),to_json(p.reporter::text),to_json(p.target::text),to_json(v.reason),e.payload) AS canonical
    FROM (VALUES
        ('26000000-0000-4000-8000-000000000021'::uuid,'Bao cao demo cho kiem duyet','PENDING'),
        ('26000000-0000-4000-8000-000000000022'::uuid,'Bao cao demo da xem xet','REVIEWED')
    ) AS v(id,reason,status) CROSS JOIN parties p CROSS JOIN canonical_evidence e
), inserted AS (
    INSERT INTO public.spam_reports(id,reporter_user_id,reported_user_id,conversation_id,reason,received_at,
        request_fingerprint,review_status,reviewed_by_user_id,reviewed_at,review_note)
    SELECT id,reporter,target,'26000000-0000-4000-8000-000000000001',reason,CURRENT_TIMESTAMP - INTERVAL '1 hour',
        sha256(convert_to(canonical,'UTF8')),status,CASE WHEN status='REVIEWED' THEN admin END,
        CASE WHEN status='REVIEWED' THEN CURRENT_TIMESTAMP END,CASE WHEN status='REVIEWED' THEN 'Da xem bang chung demo' END
    FROM fixtures f WHERE NOT EXISTS (SELECT 1 FROM public.spam_report_request_tombstones t
        WHERE t.request_digest=sha256(convert_to('ChatSystem:spam-report-request:v1','UTF8') || decode('00','hex') || uuid_send(f.id)))
    ON CONFLICT(id) DO NOTHING RETURNING id
)
INSERT INTO public.spam_report_evidences(report_id,source_message_id,sender_user_id,message_created_at,content_plain,is_selected,is_context,display_order)
SELECT i.id,e.id,e.sender_user_id,e.created_at,e.content_plain,e.selected,true,e.display_order FROM inserted i CROSS JOIN evidence e;
COMMIT;
