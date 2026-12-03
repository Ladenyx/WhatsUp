-- Idempotent demo seed for local development and course testing (Đợt 1).
-- Passwords verified by Pbkdf2PasswordHasherTest:
--   sysadmin             -> Admin@123
--   user01..03,locked01,deleted01 -> User@123
BEGIN;

INSERT INTO public.users (
    username, email, full_name, role, status, status_before_delete,
    password_hash, email_verified_at, created_at, deleted_at
)
SELECT
    v.username,
    v.email,
    v.full_name,
    v.role,
    v.status,
    v.status_before_delete,
    v.password_hash,
    v.email_verified_at,
    v.created_at,
    v.deleted_at
FROM (
    VALUES
        (
            'sysadmin',
            'sysadmin@whatsup.local',
            'Quản Trị Hệ Thống',
            'ADMIN',
            'ACTIVE',
            NULL::text,
            'pbkdf2$sha256$65536$V2hhdHNVcEFkbWluU2FsdA==$aXmt/Mq+SpYsUB63qBsjcmXrmetLHFiThTOSbsY/hnQ=',
            CURRENT_TIMESTAMP - INTERVAL '30 days',
            CURRENT_TIMESTAMP - INTERVAL '30 days',
            NULL::timestamptz
        ),
        (
            'user01',
            'minhan@whatsup.local',
            'Nguyễn Minh An',
            'USER',
            'ACTIVE',
            NULL::text,
            'pbkdf2$sha256$65536$V2hhdHNVcFVzZXJTYWx0MQ==$g5dLpqBRue3mhrFRB+Xvbc91lZ1ojydYcTPWXhAPJAI=',
            CURRENT_TIMESTAMP - INTERVAL '25 days',
            CURRENT_TIMESTAMP - INTERVAL '25 days',
            NULL::timestamptz
        ),
        (
            'user02',
            'giahuy@whatsup.local',
            'Trần Gia Huy',
            'USER',
            'ACTIVE',
            NULL::text,
            'pbkdf2$sha256$65536$V2hhdHNVcFVzZXJTYWx0MQ==$g5dLpqBRue3mhrFRB+Xvbc91lZ1ojydYcTPWXhAPJAI=',
            CURRENT_TIMESTAMP - INTERVAL '20 days',
            CURRENT_TIMESTAMP - INTERVAL '20 days',
            NULL::timestamptz
        ),
        (
            'user03',
            'thaovy@whatsup.local',
            'Lê Thảo Vy',
            'USER',
            'ACTIVE',
            NULL::text,
            'pbkdf2$sha256$65536$V2hhdHNVcFVzZXJTYWx0MQ==$g5dLpqBRue3mhrFRB+Xvbc91lZ1ojydYcTPWXhAPJAI=',
            CURRENT_TIMESTAMP - INTERVAL '15 days',
            CURRENT_TIMESTAMP - INTERVAL '15 days',
            NULL::timestamptz
        ),
        (
            'locked01',
            'quocbao@whatsup.local',
            'Phạm Quốc Bảo',
            'USER',
            'LOCKED',
            NULL::text,
            'pbkdf2$sha256$65536$V2hhdHNVcFVzZXJTYWx0MQ==$g5dLpqBRue3mhrFRB+Xvbc91lZ1ojydYcTPWXhAPJAI=',
            CURRENT_TIMESTAMP - INTERVAL '10 days',
            CURRENT_TIMESTAMP - INTERVAL '10 days',
            NULL::timestamptz
        ),
        (
            'deleted01',
            'haidang@whatsup.local',
            'Võ Hải Đăng',
            'USER',
            'DELETED',
            'ACTIVE',
            'pbkdf2$sha256$65536$V2hhdHNVcFVzZXJTYWx0MQ==$g5dLpqBRue3mhrFRB+Xvbc91lZ1ojydYcTPWXhAPJAI=',
            CURRENT_TIMESTAMP - INTERVAL '8 days',
            CURRENT_TIMESTAMP - INTERVAL '8 days',
            CURRENT_TIMESTAMP - INTERVAL '2 days'
        )
) AS v(
    username, email, full_name, role, status, status_before_delete,
    password_hash, email_verified_at, created_at, deleted_at
)
WHERE NOT EXISTS (
    SELECT 1 FROM public.users u WHERE lower(u.username) = lower(v.username)
);

-- Sample friendships for Admin App user friend inspection (A-06).
INSERT INTO public.friendships (user_low_id, user_high_id, created_at)
SELECT
    LEAST(u1.id, u2.id),
    GREATEST(u1.id, u2.id),
    CURRENT_TIMESTAMP - v.age
FROM (
    VALUES
        ('user01', 'user02', INTERVAL '12 days'),
        ('user01', 'user03', INTERVAL '9 days'),
        ('user02', 'user03', INTERVAL '5 days')
) AS v(left_username, right_username, age)
JOIN public.users u1 ON lower(u1.username) = v.left_username
JOIN public.users u2 ON lower(u2.username) = v.right_username
ON CONFLICT (user_low_id, user_high_id) DO NOTHING;

-- Sample login history for per-user (A-05) and global (A-07) login logs.
INSERT INTO public.login_logs (id, user_id, login_at, session_scope)
SELECT
    v.event_id,
    u.id,
    CURRENT_TIMESTAMP - v.age,
    v.scope
FROM (
    VALUES
        ('11111111-1111-4111-8111-000000000001'::uuid, 'sysadmin', INTERVAL '3 days', 'ADMIN_APP'),
        ('11111111-1111-4111-8111-000000000002'::uuid, 'user01',   INTERVAL '2 days 4 hours', 'USER_CLIENT'),
        ('11111111-1111-4111-8111-000000000003'::uuid, 'user02',   INTERVAL '1 day 6 hours', 'USER_CLIENT'),
        ('11111111-1111-4111-8111-000000000004'::uuid, 'user01',   INTERVAL '18 hours', 'USER_CLIENT'),
        ('11111111-1111-4111-8111-000000000005'::uuid, 'user03',   INTERVAL '7 hours', 'USER_CLIENT'),
        ('11111111-1111-4111-8111-000000000006'::uuid, 'sysadmin', INTERVAL '2 hours', 'ADMIN_APP')
) AS v(event_id, username, age, scope)
JOIN public.users u ON lower(u.username) = v.username
ON CONFLICT (id) DO NOTHING;

COMMIT;
