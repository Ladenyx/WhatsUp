#!/bin/sh
# Opt-in export restricted to the three fixed synthetic demo message IDs.
# Never exports the user's existing private conversations.
set -eu
cd "$(dirname "$0")/../.."
mkdir -p src/user/target
out=src/user/target/spam-local.json
umask 077
docker compose exec -T db sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -At' > "$out" <<'SQL'
SELECT json_build_object(
    'conversationId','26000000-0000-4000-8000-000000000001',
    'reporterId',(SELECT id FROM users WHERE username='spamreporter'),
    'users',(SELECT json_agg(json_build_object('id',id,'username',username,'fullName',full_name,'role',role,'status',status))
        FROM users WHERE username IN ('spamreporter','spamsender')),
    'messages',(SELECT json_agg(json_build_object('id',id,'senderId',sender_user_id,'createdAt',created_at,'content',content_plain) ORDER BY created_at,id)
        FROM messages WHERE conversation_id='26000000-0000-4000-8000-000000000001'
        AND id IN ('26000000-0000-4000-8000-000000000011','26000000-0000-4000-8000-000000000012','26000000-0000-4000-8000-000000000013')
        AND recalled_at IS NULL AND content_plain IS NOT NULL)
);
SQL
printf 'Saved demo snapshot: %s\n' "$out"
