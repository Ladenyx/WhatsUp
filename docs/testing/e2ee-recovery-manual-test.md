# U-25 — Nghiệm thu tin cậy thiết bị, sao lưu và khôi phục

[DEC-05](../decisions/group-permissions-and-e2ee.md) · [Hợp đồng API](../architecture/contracts/openapi.yaml) · [Chạy JAR](../../release/README.md)

## Chuẩn bị

Dùng JDK 25, Docker Compose và DB **thử nghiệm mới**. Chạy ở gốc repo. Không xóa volume đang dùng.
Nếu muốn giữ DB cũ, dùng project Compose khác và cổng trống, ví dụ
`export COMPOSE_PROJECT_NAME=chatsystem-u25 POSTGRES_PORT=55433` trước các lệnh Compose, rồi sửa URL JDBC tương ứng.
Đừng dùng lại tài khoản đã có thiết bị từ lần thử khác: thiết bị cũ dù offline hoặc bị thu hồi vẫn chặn INITIAL.

1. Chuẩn bị `.env` từ `.env.example` nếu chưa có; đặt mật khẩu DB cục bộ.
   Tạo `config/server.properties` từ `release/server.example.properties` nếu chưa có.
   Đặt `spring.datasource.url`, `spring.datasource.username`, `spring.datasource.password` khớp Compose.
   Mặc định DB `chatsystem` ở 127.0.0.1:55432, REST 8080, TCP 9090. Không commit cấu hình thật.
2. Khởi động PostgreSQL (volume mới tự nạp schema), nạp demo một lần và build:

```sh
docker compose up -d --wait db
docker compose exec -T db sh -c 'psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -f /docker-entrypoint-initdb.d/seed/demo-seed.sql'
./mvnw -Prelease -pl src/server,src/user -am package -DskipTests
java -jar src/server/target/server.jar
```

3. Để server chạy. Mở hai terminal khác, mỗi terminal chạy **một** lệnh dưới đây.
   Hai thư mục phải khác nhau, ban đầu trống, ngoài repo. Không bật mock, không chia sẻ thư mục khóa.

```sh
# Máy A
java --enable-native-access=ALL-UNNAMED -Dchatsystem.keys.dir="$HOME/.chatsystem/u25-a" -jar src/user/target/user.jar
# Máy B
java --enable-native-access=ALL-UNNAMED -Dchatsystem.keys.dir="$HOME/.chatsystem/u25-b" -jar src/user/target/user.jar
```

## Thử hai phiên cùng tài khoản

1. Chỉ đăng nhập **A** bằng `user01` (mật khẩu demo xem [hướng dẫn release](../../release/README.md) hoặc đầu file seed). Tạo nhóm với `user02`, gửi tin có nội dung dễ nhận biết. Đợi tin đã lưu. Không cần user02 online.
2. A → **Cài đặt → Hồ sơ & Bảo mật → Khóa E2EE**: thấy **Chưa thiết lập**. Chọn **Thiết lập mã**. Xác nhận mã mới gồm 8 cụm 4 ký tự hex. Lưu riêng ở nơi an toàn, tích **Tôi đã lưu mã khôi phục** rồi **Lưu mã khôi phục**. Chờ thành công, quay lại và mở tab kiểm tra **Đã thiết lập & đồng bộ**, revision 1. Không chụp mã hoặc ghi mã vào log.
3. Đăng nhập **B** bằng chính `user01`. A không bị đăng xuất. Trên B vẫn dùng được hồ sơ và chat 1–1, nhưng mở nhóm bị chặn với `403 E2EE_DEVICE_UNTRUSTED`; không gửi bản rõ. Tab khóa báo **Cần mở khóa**. Không cho tạo backup đè bản cũ.
4. B → **Nhập mã** → **Hủy**: phiên vẫn còn. Mở lại, thử 6 chữ số (không thể gửi), sau đó đổi một ký tự hex của mã thật và thử khôi phục. Phải báo lỗi, thiết bị vẫn pending, revision vẫn là 1.
5. Đóng A để chắc chắn không có thiết bị khác tự chia sẻ khóa. Trên B nhập/dán mã đúng vào U-SCR-06, bấm **Khôi phục khóa**. Quay lại, mở lại nhóm, đọc tin ở bước 1 và gửi tin mới. Đóng rồi khởi động B bằng đúng thư mục cũ, đăng nhập lại: đọc được cả hai tin mà không nhập lại mã.
6. B → **Khóa E2EE → Đổi mã**. Nhập mã hiện tại, lưu mã mới và xác nhận. Kiểm tra revision 2, bản 1 có thời điểm thay và được giữ 30 ngày. Mã cũ không mở được bản hiện hành. Đổi mật khẩu tài khoản không đổi revision.
7. Tùy chọn: mở lại A, cùng mở form đổi mã trên A và B ở revision 2. Chỉ một lần lưu được phép tạo revision 3. Thiết bị còn lại phải tải lại; khi hai PUT cùng tới server, bản thua trả `409 E2EE_BACKUP_REVISION_CONFLICT`.

## Đối chiếu PostgreSQL

Chỉ xem trạng thái, không xuất payload, chữ ký, private key hay token:

```sh
docker compose exec -T db sh -c 'psql -X -U "$POSTGRES_USER" -d "$POSTGRES_DB"' <<'SQL'
SELECT d.id, d.trust_method, d.trusted_at, d.revoked_at,
       d.approved_by_device_id, d.trust_proof IS NOT NULL AS has_proof
FROM e2ee_devices d JOIN users u ON u.id=d.user_id WHERE u.username='user01' ORDER BY d.created_at;
SELECT revision, replaced_at, octet_length(encrypted_payload) AS bytes
FROM e2ee_key_backups b JOIN users u ON u.id=b.user_id WHERE u.username='user01' ORDER BY revision;
SQL
```

A là INITIAL, B từ NULL thành RECOVERY có proof, cả hai không có approver. Chỉ một backup có replaced_at NULL.
TRUSTED_DEVICE và revoke chỉ có API, không có màn hình quản lý. Thu hồi không xóa khóa đã cấp.
Backup là ảnh chụp khi lưu; epoch phát sinh sau đó cần thiết bị có khóa chia sẻ hoặc tạo bản mới qua đổi mã.

## Test tự động bổ sung

Chạy riêng trên DB demo mới, server đang chạy; **không** dùng chung DB với các lần thử trên.
Test này tạo thiết bị và thay backup cho tài khoản demo.

```sh
./mvnw -pl src/user -am -Dchatsystem.recoveryTests=true -Dtest=E2eeRecoveryLiveTest -Dsurefire.failIfNoSpecifiedTests=false test
```

## U-SCR-06 (preview ngoại tuyến)

![Nhập mã khôi phục 128 bit](../images/e2ee-recovery.png)
