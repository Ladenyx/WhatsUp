# Kiểm tra retention — Cụm 3

Chuẩn: [DEC-07](../decisions/account-lifecycle.md), [DEC-05](../decisions/group-permissions-and-e2ee.md),
[DEC-06](../decisions/password-reset-and-email.md), [kế hoạch 4.5](../management/plans/version-2-plan.md).

## Phạm vi và cấu hình

Không cần migration, tạo DB mới, reset volume hay chạy lại `schema.sql`. Dùng DB/config đang có.
Mặc định `chatsystem.retention.enabled=false`, tránh tự xóa dữ liệu khi mở backend phục vụ test khác.
Khi được phép dọn DB, bật `chatsystem.retention.enabled=true`: lượt đầu sau 60 giây, lượt sau cách lúc lượt trước kết thúc 1 giờ.

- Tài khoản xóa mềm và backup đã thay dùng mốc 720 giờ; DELETE tài khoản kiểm tra lại trạng thái/hạn để không purge user vừa được restore.
- Auth dùng `expires_at`. OTP hết hạn vẫn giữ đến hết cửa sổ tính giới hạn gửi 1 giờ; pending còn OTP cần giữ chưa bị cascade xóa.
  Giữ hàng phục vụ chống spam không gia hạn quyền dùng mã/yêu cầu đã hết hạn.
- Job này không dọn spam. Tác vụ 180 ngày và trigger archive spam thuộc PR #109, có cấu hình riêng.

## 1. Kiểm chứng an toàn trên DB hiện có

Tại thư mục gốc repo:

```sh
./mvnw -pl src/server -am test
./mvnw -pl src/server -am package -DskipTests

docker compose exec -T db sh -c 'psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -f /docker-entrypoint-initdb.d/manual/retention-verify.sql'
```

Cuối output phải có `Retention fixture checks passed` và `ROLLBACK`.
Script tạo UUID fixture riêng, dùng temp view giới hạn mọi DELETE vào fixture rồi rollback toàn bộ.
Không bật scheduler, không commit fixture, không in mật khẩu hay hội thoại có sẵn.
Nếu có lỗi, `ON_ERROR_STOP` đóng kết nối và transaction chưa commit được rollback.

Script kiểm tra:

- Tài khoản xóa mềm 31 ngày/đúng 30 ngày bị purge; tài khoản 10 ngày, thiếu một giây và ACTIVE còn nguyên.
- Backup thay 31 ngày/đúng 30 ngày bị xóa; bản thay 10 ngày, thiếu một giây và bản hiện hành được giữ dù `created_at` đã cũ.
- Auth hết hạn được dọn; mã còn hạn và OTP còn trong cửa sổ giới hạn giờ được giữ.
  Không tạo OTP/token có hạn 10 ngày trái CHECK: các bảng auth dùng đúng hạn 10/15/30 phút của schema.
- DM/bản mã nhóm, marker xóa riêng của peer, membership, epoch và envelope của peer còn nguyên.
  Sender/issuer bị purge được đặt NULL; envelope gửi cho thiết bị của chính user bị purge bị CASCADE theo FK, không xóa envelope của peer.
- Registration/app-open/message-send statistics còn nguyên; khóa thống kê giữ lại, liên kết tài khoản và login log được ẩn danh.
- Có trigger PR #109: archive report trước purge reporter/context sender. Chưa có trigger: FK spam hoãn riêng user đó, không xóa spam để ép FK qua.

Đây là kiểm chứng SQL/FK trong ROLLBACK, không phải một lượt scheduler commit trên DB local.

## 2. Test scheduler thật — chỉ khi đồng ý dọn toàn DB cấu hình

**Lượt scheduler thật không giới hạn ở fixture:** nó dọn mọi hàng đủ điều kiện trên DB cấu hình.
Không bật trên DB có dữ liệu chưa được phép xóa. Mục 1 là cách kiểm tra an toàn mặc định.

Dừng backend thử retention cũ. Mở và giữ một phiên psql để các biến `rt_*` còn tồn tại:

```sh
docker compose exec db sh -c 'psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
```

Dán SQL sau. ID/username ngẫu nhiên, không sửa tài khoản có sẵn. Hash/key giả chỉ là fixture, không dùng đăng nhập/khôi phục thật.

```sql
SELECT gen_random_uuid() AS rt_old, gen_random_uuid() AS rt_recent,
       gen_random_uuid() AS rt_owner, gen_random_uuid() AS rt_login,
       gen_random_uuid() AS rt_send \gset
BEGIN;
INSERT INTO users(id,username,email,full_name,created_at,status,deleted_at,status_before_delete,password_hash)
VALUES
 (:'rt_old','rt_'||substr(replace(:'rt_old','-',''),1,20),:'rt_old'||'@example.test','Retention old',
  CURRENT_TIMESTAMP-INTERVAL '90 days','DELETED',CURRENT_TIMESTAMP-INTERVAL '31 days','ACTIVE','fixture'),
 (:'rt_recent','rt_'||substr(replace(:'rt_recent','-',''),1,20),:'rt_recent'||'@example.test','Retention recent',
  CURRENT_TIMESTAMP-INTERVAL '90 days','DELETED',CURRENT_TIMESTAMP-INTERVAL '10 days','ACTIVE','fixture'),
 (:'rt_owner','rt_'||substr(replace(:'rt_owner','-',''),1,20),:'rt_owner'||'@example.test','Retention owner',
  CURRENT_TIMESTAMP-INTERVAL '90 days','ACTIVE',NULL,NULL,'fixture');
INSERT INTO e2ee_key_backups(user_id,revision,encrypted_payload,crypto_metadata,created_at,replaced_at)
VALUES
 (:'rt_owner',1,decode('01','hex'),'{}',CURRENT_TIMESTAMP-INTERVAL '60 days',CURRENT_TIMESTAMP-INTERVAL '31 days'),
 (:'rt_owner',2,decode('02','hex'),'{}',CURRENT_TIMESTAMP-INTERVAL '60 days',CURRENT_TIMESTAMP-INTERVAL '10 days'),
 (:'rt_owner',3,decode('03','hex'),'{}',CURRENT_TIMESTAMP-INTERVAL '60 days',NULL);
INSERT INTO password_reset_tokens(user_id,purpose,temporary_password_hash,issued_at,expires_at)
VALUES
 (:'rt_owner','USER_RESET','fixture',CURRENT_TIMESTAMP-INTERVAL '2 hours',CURRENT_TIMESTAMP-INTERVAL '105 minutes'),
 (:'rt_owner','USER_RESET','fixture',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP+INTERVAL '15 minutes');
SELECT account_key AS rt_stats FROM app_open_accounts WHERE user_id=:'rt_old' \gset
INSERT INTO login_logs(id,user_id,session_scope) VALUES(:'rt_login',:'rt_old','USER_CLIENT');
SELECT record_app_open(:'rt_old',gen_random_uuid(),'USER_CLIENT');
SELECT record_message_send(:'rt_send',:'rt_old',:'rt_owner',NULL,CURRENT_TIMESTAMP);
COMMIT;
```

Ở terminal khác, chỉ sau khi chấp nhận dọn toàn DB:

```sh
java -jar src/server/target/server.jar \
  --chatsystem.retention.enabled=true \
  --chatsystem.retention.initial-delay-ms=5000 \
  --chatsystem.retention.fixed-delay-ms=60000
```

Không chạy hai backend cùng cổng. Chờ log `Retention sweep: ...`, rồi Ctrl+C để tránh thêm lượt ngoài ý muốn.
Log chỉ có số hàng, không có username, mật khẩu hoặc nội dung chat.
Trong phiên psql đang giữ biến, đối chiếu:

```sql
SELECT id,status FROM users WHERE id IN (:'rt_old',:'rt_recent',:'rt_owner');
-- Chỉ còn rt_recent và rt_owner.
SELECT revision,replaced_at FROM e2ee_key_backups WHERE user_id=:'rt_owner' ORDER BY revision;
-- Chỉ còn revision 2 và 3; revision 3 vẫn replaced_at IS NULL.
SELECT issued_at,expires_at FROM password_reset_tokens WHERE user_id=:'rt_owner';
-- Chỉ còn token mới, nếu kiểm tra trong hạn 15 phút.
SELECT account_key,user_id FROM app_open_accounts WHERE account_key=:'rt_stats';
-- Khóa vẫn còn, user_id NULL.
SELECT count(*) FROM account_registration_events WHERE account_key=:'rt_stats'; -- 1
SELECT count(*) FROM app_open_events WHERE account_key=:'rt_stats'; -- 1
SELECT count(*) FROM message_send_events WHERE message_id=:'rt_send'; -- 1
SELECT user_id FROM login_logs WHERE id=:'rt_login'; -- Hàng vẫn còn, user_id NULL.
```

Chạy thêm một lượt: không xóa bản còn hạn, không tăng thống kê. Fixture còn hạn ở lại theo chính sách;
không reset DB hoặc tự xóa các hàng thống kê đã giữ để dọn fixture.

## 3. Kiểm chứng đã thực hiện

- 17 unit test retention: cutoffs, rollback, FK deferral không dừng user sau, eligibility recheck, toggle/schedule.
- `./mvnw -pl src/server -am clean test`: BUILD SUCCESS, 163 test (130 pass, 33 skip theo cấu hình PostgreSQL opt-in hiện có).
- `git diff --check`: pass. Không thêm endpoint, dependency hay UI test.
- Script mục 1 chạy trên PostgreSQL hiện có với trigger PR #109: pass và ROLLBACK toàn bộ.
  Nhánh chưa có trigger được đối chiếu FK canonical và unit test; chưa tuyên bố đã chạy scheduler commit ở trạng thái đó.
- Backend đã khởi động HTTP/TCP cổng ngẫu nhiên, kết nối DB hiện có bằng SELECT 1 và tự dừng; retention tắt.
- Chưa chạy mục 2 hoặc bật scheduler để xóa dữ liệu local thật. Cần teammate review trước merge/bật trên DB có dữ liệu cần giữ.
