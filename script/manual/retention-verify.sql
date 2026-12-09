\set ON_ERROR_STOP on
-- Fixture-only check on the existing DB. Nothing is committed; views scope all DELETEs.
BEGIN;
SET LOCAL TIME ZONE 'UTC';
SET LOCAL search_path = pg_temp, public;
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';
CREATE TEMP TABLE retention_ids (name text PRIMARY KEY, id uuid NOT NULL DEFAULT gen_random_uuid());
INSERT INTO retention_ids(name) SELECT unnest(ARRAY[
 'user_old','user_recent','user_exact','user_near','user_peer','user_blocked','user_spam',
 'dm','group','msg_old','msg_peer','msg_group','epoch','dev_old','dev_child','dev_peer',
 'pending_old','pending_valid','pending_guard','report_blocked','report_spam','login_old']);
CREATE FUNCTION pg_temp.rid(text) RETURNS uuid LANGUAGE sql STABLE AS
 'SELECT id FROM pg_temp.retention_ids WHERE name=$1';
CREATE FUNCTION pg_temp.check_retention(boolean,text) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
 IF $1 IS DISTINCT FROM true THEN RAISE EXCEPTION 'Retention check failed: %', $2; END IF;
END $$;

INSERT INTO public.users(id,username,email,full_name,created_at,status,deleted_at,status_before_delete,password_hash)
SELECT id,'rt_'||substr(replace(id::text,'-',''),1,20),id::text||'@example.test','Retention fixture',
 CURRENT_TIMESTAMP-INTERVAL '90 days',
 CASE WHEN name='user_peer' THEN 'ACTIVE' ELSE 'DELETED' END,
 CASE name WHEN 'user_peer' THEN NULL WHEN 'user_recent' THEN CURRENT_TIMESTAMP-INTERVAL '10 days'
  WHEN 'user_exact' THEN CURRENT_TIMESTAMP-INTERVAL '720 hours'
  WHEN 'user_near' THEN CURRENT_TIMESTAMP-INTERVAL '720 hours'+INTERVAL '1 second'
  ELSE CURRENT_TIMESTAMP-INTERVAL '31 days' END,
 CASE WHEN name='user_peer' THEN NULL ELSE 'ACTIVE' END,'fixture-not-a-login-hash'
FROM retention_ids WHERE name LIKE 'user_%';
CREATE TEMP TABLE retention_stats AS SELECT account_key,user_id FROM public.app_open_accounts
WHERE user_id IN (SELECT id FROM retention_ids WHERE name LIKE 'user_%');
INSERT INTO public.login_logs(id,user_id,session_scope) VALUES(pg_temp.rid('login_old'),pg_temp.rid('user_old'),'USER_CLIENT');
SELECT public.record_app_open(pg_temp.rid('user_old'),gen_random_uuid(),'USER_CLIENT') IS NOT NULL AS fixture_app_open;
SELECT public.record_message_send(pg_temp.rid('msg_old'),pg_temp.rid('user_old'),pg_temp.rid('user_peer'),NULL,CURRENT_TIMESTAMP) IS NOT NULL AS fixture_send;

INSERT INTO public.conversations(id,type,group_name,created_by_user_id) VALUES
 (pg_temp.rid('dm'),'DIRECT',NULL,pg_temp.rid('user_old')),(pg_temp.rid('group'),'GROUP','Retention fixture',pg_temp.rid('user_old'));
INSERT INTO public.conversation_members(conversation_id,user_id,role)
VALUES(pg_temp.rid('dm'),pg_temp.rid('user_old'),'MEMBER'),(pg_temp.rid('dm'),pg_temp.rid('user_peer'),'MEMBER'),
 (pg_temp.rid('group'),pg_temp.rid('user_old'),'ADMIN'),(pg_temp.rid('group'),pg_temp.rid('user_peer'),'ADMIN');
INSERT INTO public.messages(id,conversation_id,sender_user_id,content_plain)
VALUES(pg_temp.rid('msg_old'),pg_temp.rid('dm'),pg_temp.rid('user_old'),'fixture old message'),
 (pg_temp.rid('msg_peer'),pg_temp.rid('dm'),pg_temp.rid('user_peer'),'fixture peer message');
INSERT INTO public.messages(id,conversation_id,sender_user_id,content_cipher,crypto_metadata)
VALUES(pg_temp.rid('msg_group'),pg_temp.rid('group'),pg_temp.rid('user_old'),decode('01','hex'),'{}');
INSERT INTO public.message_deletions(message_id,user_id) VALUES(pg_temp.rid('msg_old'),pg_temp.rid('user_peer'));
INSERT INTO public.e2ee_devices(id,user_id,encryption_public_key,signing_public_key,created_at,trusted_at,trust_method)
VALUES(pg_temp.rid('dev_old'),pg_temp.rid('user_old'),decode('01','hex'),decode('02','hex'),CURRENT_TIMESTAMP-INTERVAL '60 days',CURRENT_TIMESTAMP-INTERVAL '60 days','INITIAL'),
 (pg_temp.rid('dev_peer'),pg_temp.rid('user_peer'),decode('01','hex'),decode('02','hex'),CURRENT_TIMESTAMP-INTERVAL '60 days',CURRENT_TIMESTAMP-INTERVAL '60 days','INITIAL');
INSERT INTO public.e2ee_devices(id,user_id,encryption_public_key,signing_public_key,created_at,trusted_at,trust_method,approved_by_device_id,trust_proof)
VALUES(pg_temp.rid('dev_child'),pg_temp.rid('user_old'),decode('01','hex'),decode('02','hex'),CURRENT_TIMESTAMP-INTERVAL '50 days',CURRENT_TIMESTAMP-INTERVAL '50 days','TRUSTED_DEVICE',pg_temp.rid('dev_old'),'{}');
INSERT INTO public.e2ee_group_key_epochs(id,conversation_id,epoch_no)
VALUES(pg_temp.rid('epoch'),pg_temp.rid('group'),1);
INSERT INTO public.e2ee_group_key_envelopes(epoch_id,recipient_device_id,issued_by_device_id,wrapped_key,crypto_metadata)
VALUES(pg_temp.rid('epoch'),pg_temp.rid('dev_peer'),pg_temp.rid('dev_old'),decode('01','hex'),'{}'),
 (pg_temp.rid('epoch'),pg_temp.rid('dev_old'),pg_temp.rid('dev_old'),decode('01','hex'),'{}');
INSERT INTO public.e2ee_key_backups(user_id,revision,encrypted_payload,crypto_metadata,created_at,replaced_at)
SELECT pg_temp.rid('user_peer'),n,decode('01','hex'),'{}',CURRENT_TIMESTAMP-INTERVAL '60 days',
 CASE n WHEN 1 THEN CURRENT_TIMESTAMP-INTERVAL '31 days'
 WHEN 2 THEN CURRENT_TIMESTAMP-INTERVAL '10 days'
 WHEN 3 THEN CURRENT_TIMESTAMP-INTERVAL '720 hours'
 WHEN 4 THEN CURRENT_TIMESTAMP-INTERVAL '720 hours'+INTERVAL '1 second'
 ELSE NULL END FROM generate_series(1,5) n;
INSERT INTO public.e2ee_key_backups(user_id,revision,encrypted_payload,crypto_metadata)
VALUES(pg_temp.rid('user_old'),1,decode('01','hex'),'{}');

INSERT INTO public.pending_registrations(id,username,email,password_hash,created_at,expires_at)
SELECT id,'rt_'||substr(replace(id::text,'-',''),1,20),id::text||'@example.test','fixture',
 CURRENT_TIMESTAMP-age,CURRENT_TIMESTAMP-age+INTERVAL '30 minutes'
FROM (VALUES('pending_old',INTERVAL '2 hours'),('pending_valid',INTERVAL '10 minutes'),
 ('pending_guard',INTERVAL '40 minutes')) p(name,age) JOIN retention_ids USING(name);
INSERT INTO public.email_verification_codes(purpose,pending_registration_id,target_email,code_verifier,issued_at,expires_at)
VALUES('REGISTRATION',pg_temp.rid('pending_old'),'retention@example.test','fixture',CURRENT_TIMESTAMP-INTERVAL '2 hours',CURRENT_TIMESTAMP-INTERVAL '110 minutes'),
 ('REGISTRATION',pg_temp.rid('pending_guard'),'retention@example.test','fixture',CURRENT_TIMESTAMP-INTERVAL '20 minutes',CURRENT_TIMESTAMP-INTERVAL '10 minutes');
INSERT INTO public.email_verification_codes(purpose,user_id,target_email,code_verifier,issued_at,expires_at)
VALUES('ACCOUNT_EMAIL',pg_temp.rid('user_peer'),'retention@example.test','fixture',CURRENT_TIMESTAMP-INTERVAL '5 minutes',CURRENT_TIMESTAMP+INTERVAL '5 minutes'),
 ('ACCOUNT_EMAIL',pg_temp.rid('user_peer'),'retention@example.test','fixture',CURRENT_TIMESTAMP-INTERVAL '1 hour',CURRENT_TIMESTAMP-INTERVAL '50 minutes');
INSERT INTO public.password_reset_tokens(user_id,purpose,temporary_password_hash,issued_at,expires_at)
VALUES(pg_temp.rid('user_peer'),'USER_RESET','fixture',CURRENT_TIMESTAMP-INTERVAL '31 days',CURRENT_TIMESTAMP-INTERVAL '31 days'+INTERVAL '15 minutes'),
 (pg_temp.rid('user_peer'),'USER_RESET','fixture',CURRENT_TIMESTAMP-INTERVAL '5 minutes',CURRENT_TIMESTAMP+INTERVAL '10 minutes');
INSERT INTO public.spam_reports(id,reporter_user_id,reported_user_id,conversation_id,reason,request_fingerprint)
VALUES(pg_temp.rid('report_blocked'),pg_temp.rid('user_blocked'),pg_temp.rid('user_peer'),pg_temp.rid('dm'),'fixture',decode(repeat('01',32),'hex')),
 (pg_temp.rid('report_spam'),pg_temp.rid('user_peer'),pg_temp.rid('user_recent'),pg_temp.rid('dm'),'fixture',decode(repeat('02',32),'hex'));
INSERT INTO public.spam_report_evidences(report_id,source_message_id,sender_user_id,message_created_at,content_plain,is_selected,is_context,display_order)
VALUES(pg_temp.rid('report_blocked'),gen_random_uuid(),pg_temp.rid('user_peer'),CURRENT_TIMESTAMP,'fixture',true,true,1),
 (pg_temp.rid('report_spam'),gen_random_uuid(),pg_temp.rid('user_spam'),CURRENT_TIMESTAMP,'fixture',true,true,1);

-- Updatable temporary views: SQL below can only see the random fixture IDs above.
CREATE TEMP VIEW users AS SELECT * FROM public.users WHERE id IN (SELECT id FROM retention_ids WHERE name LIKE 'user_%');
CREATE TEMP VIEW e2ee_key_backups AS SELECT * FROM public.e2ee_key_backups WHERE user_id IN (SELECT id FROM retention_ids WHERE name LIKE 'user_%');
CREATE TEMP VIEW pending_registrations AS SELECT * FROM public.pending_registrations WHERE id IN (SELECT id FROM retention_ids WHERE name LIKE 'pending_%');
CREATE TEMP VIEW email_verification_codes AS SELECT * FROM public.email_verification_codes
WHERE user_id IN (SELECT id FROM retention_ids WHERE name LIKE 'user_%') OR pending_registration_id IN (SELECT id FROM retention_ids WHERE name LIKE 'pending_%');
CREATE TEMP VIEW password_reset_tokens AS SELECT * FROM public.password_reset_tokens WHERE user_id IN (SELECT id FROM retention_ids WHERE name LIKE 'user_%');

-- Same predicates as RetentionRepository; Java supplies UTC Instant/Timestamp parameters.
DELETE FROM e2ee_key_backups WHERE replaced_at IS NOT NULL AND replaced_at <= CURRENT_TIMESTAMP-INTERVAL '720 hours';
DELETE FROM email_verification_codes WHERE expires_at <= CURRENT_TIMESTAMP AND issued_at <= CURRENT_TIMESTAMP-INTERVAL '1 hour';
DELETE FROM pending_registrations p WHERE expires_at <= CURRENT_TIMESTAMP AND NOT EXISTS
 (SELECT 1 FROM email_verification_codes c WHERE c.pending_registration_id=p.id);
DELETE FROM password_reset_tokens WHERE expires_at <= CURRENT_TIMESTAMP;
DO $$ DECLARE candidate uuid; BEGIN
 FOR candidate IN SELECT id FROM users WHERE status='DELETED' AND deleted_at <= CURRENT_TIMESTAMP-INTERVAL '720 hours' ORDER BY deleted_at,id LOOP
  BEGIN
   DELETE FROM users WHERE id=candidate AND status='DELETED' AND deleted_at <= CURRENT_TIMESTAMP-INTERVAL '720 hours';
  EXCEPTION WHEN foreign_key_violation THEN
   RAISE NOTICE 'Fixture account deferred by FK; continuing';
  END;
 END LOOP;
END $$;

DO $$ BEGIN
PERFORM pg_temp.check_retention(NOT EXISTS(SELECT FROM public.users WHERE id IN(pg_temp.rid('user_old'),pg_temp.rid('user_exact'))),'31-day and exact 30-day users removed');
PERFORM pg_temp.check_retention((SELECT count(*) FROM users WHERE id IN(pg_temp.rid('user_recent'),pg_temp.rid('user_near'),pg_temp.rid('user_peer')))=3,'recent, near-boundary and active users kept');
PERFORM pg_temp.check_retention((SELECT count(*) FROM e2ee_key_backups WHERE user_id=pg_temp.rid('user_peer'))=3,'only replaced backups >=30 days removed');
PERFORM pg_temp.check_retention(EXISTS(SELECT FROM e2ee_key_backups WHERE revision=5 AND replaced_at IS NULL),'current backup kept');
PERFORM pg_temp.check_retention(NOT EXISTS(SELECT FROM e2ee_key_backups WHERE user_id=pg_temp.rid('user_old')),'purged user backups removed');
PERFORM pg_temp.check_retention((SELECT count(*) FROM pending_registrations)=2,'valid and rate-limit registration kept');
PERFORM pg_temp.check_retention((SELECT count(*) FROM email_verification_codes)=2,'valid OTP and expired OTP within hourly limiter kept');
PERFORM pg_temp.check_retention((SELECT count(*) FROM password_reset_tokens)=1 AND EXISTS(SELECT FROM password_reset_tokens WHERE expires_at>CURRENT_TIMESTAMP),'valid password token kept');
PERFORM pg_temp.check_retention((SELECT count(*) FROM public.account_registration_events WHERE account_key IN(SELECT account_key FROM retention_stats))=7,'registration statistics preserved');
PERFORM pg_temp.check_retention(EXISTS(SELECT FROM public.app_open_events WHERE account_key=(SELECT account_key FROM retention_stats WHERE user_id=pg_temp.rid('user_old'))),'app-open statistics preserved');
PERFORM pg_temp.check_retention(EXISTS(SELECT FROM public.message_send_events WHERE message_id=pg_temp.rid('msg_old')),'message-send statistics preserved');
PERFORM pg_temp.check_retention(EXISTS(SELECT FROM public.app_open_accounts WHERE account_key=(SELECT account_key FROM retention_stats WHERE user_id=pg_temp.rid('user_old')) AND user_id IS NULL),'statistics identity anonymized');
PERFORM pg_temp.check_retention(EXISTS(SELECT FROM public.login_logs WHERE id=pg_temp.rid('login_old') AND user_id IS NULL),'login history anonymized, not deleted');
PERFORM pg_temp.check_retention(EXISTS(SELECT FROM public.messages WHERE id=pg_temp.rid('msg_old') AND sender_user_id IS NULL AND content_plain='fixture old message'),'old sender anonymized, DM payload kept');
PERFORM pg_temp.check_retention(EXISTS(SELECT FROM public.messages WHERE id=pg_temp.rid('msg_peer') AND sender_user_id=pg_temp.rid('user_peer') AND content_plain='fixture peer message'),'peer DM preserved');
PERFORM pg_temp.check_retention(EXISTS(SELECT FROM public.messages WHERE id=pg_temp.rid('msg_group') AND sender_user_id IS NULL AND content_cipher=decode('01','hex')),'group ciphertext preserved');
PERFORM pg_temp.check_retention(EXISTS(SELECT FROM public.message_deletions WHERE message_id=pg_temp.rid('msg_old') AND user_id=pg_temp.rid('user_peer')),'peer deletion marker preserved');
PERFORM pg_temp.check_retention(EXISTS(SELECT FROM public.conversation_members WHERE conversation_id=pg_temp.rid('group') AND user_id=pg_temp.rid('user_peer')),'peer membership preserved');
PERFORM pg_temp.check_retention(EXISTS(SELECT FROM public.e2ee_group_key_epochs WHERE id=pg_temp.rid('epoch')),'epoch preserved');
PERFORM pg_temp.check_retention(EXISTS(SELECT FROM public.e2ee_group_key_envelopes WHERE epoch_id=pg_temp.rid('epoch') AND recipient_device_id=pg_temp.rid('dev_peer') AND issued_by_device_id IS NULL),'peer envelope preserved and issuer anonymized');
PERFORM pg_temp.check_retention(NOT EXISTS(SELECT FROM public.e2ee_devices WHERE user_id=pg_temp.rid('user_old')),'linked approver/child devices purged safely');
 IF EXISTS(SELECT FROM pg_trigger WHERE tgrelid='public.users'::regclass AND tgname='users_spam_purge_archive' AND tgenabled<>'D') THEN
  PERFORM pg_temp.check_retention(NOT EXISTS(SELECT FROM public.users WHERE id=pg_temp.rid('user_blocked')) AND NOT EXISTS(SELECT FROM public.spam_reports WHERE id=pg_temp.rid('report_blocked')),'installed spam trigger permits reporter purge');
  PERFORM pg_temp.check_retention(NOT EXISTS(SELECT FROM public.users WHERE id=pg_temp.rid('user_spam')),'installed spam trigger permits sender purge');
  PERFORM pg_temp.check_retention(NOT EXISTS(SELECT FROM public.spam_reports WHERE id=pg_temp.rid('report_spam')),'shared evidence archived by independent spam trigger');
 ELSE
  PERFORM pg_temp.check_retention(EXISTS(SELECT FROM public.users WHERE id=pg_temp.rid('user_blocked')) AND EXISTS(SELECT FROM public.spam_reports WHERE id=pg_temp.rid('report_blocked')),'pre-109 reporter FK safely defers purge');
  PERFORM pg_temp.check_retention(EXISTS(SELECT FROM public.users WHERE id=pg_temp.rid('user_spam')),'pre-109 spam FK safely defers purge');
 END IF;
END $$;
SELECT 'Retention fixture checks passed; rolling back all fixtures and temporary objects' AS result;
ROLLBACK;
