# Manual test báo cáo và kiểm duyệt spam

Phạm vi: U-26, A-10, A-11. Chuẩn nghiệp vụ là [DEC-10](../decisions/spam-moderation-and-retention.md),
[UC User RPT-01](../requirements/use-cases/user/spam-reporting/UC-USR-RPT-01-submit-spam-report.md)
và [UC Admin SPAM-01..03](../requirements/use-cases/admin/spam-moderation/UC-ADM-SPAM-01-browse-spam-reports.md).

## 1. Chuẩn bị DB hiện có

Chạy từ thư mục gốc repo, dùng nguyên `.env` và `config/server.properties` đang hoạt động.
Không tạo DB phát triển mới, không xóa volume, không chạy lại `schema.sql` trên DB cũ.

```sh
docker compose up -d db
docker compose exec -T db sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -f /docker-entrypoint-initdb.d/migrations/02-spam.sql'
```

Migration giữ nguyên dữ liệu: bổ sung bảng nếu cả cụm còn thiếu, dừng khi schema chỉ có một phần,
cài hàm archive và trigger xử lý trước purge. Chạy lại không reset dữ liệu.
Với bản đang giao, migration đã được kiểm chứng trên DB local: digest toàn bộ bảng trước–sau không đổi.

Seed dưới đây là **tùy chọn, do dev chủ động chạy** để có dữ liệu bấm thử:

```sh
docker compose exec -T db sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -f /docker-entrypoint-initdb.d/seed/spam-demo.sql'
```

Seed thêm ba tài khoản riêng, một hội thoại demo, ba tin nhắn và hai hồ sơ mẫu.
Không sửa user01, mật khẩu cũ, tình bạn, tài khoản đã khóa hoặc kết quả kiểm duyệt cũ.
Không cần chạy `demo-seed.sql` chung.

- User báo cáo: `spamreporter` / `User@123`.
- User bị báo cáo: `spamsender` / `User@123`.
- Admin: `spamadmin` / `Admin@123`.

Đây là mật khẩu fixture công khai, chỉ dùng local. Nếu tài khoản đã tồn tại và từng đổi mật khẩu,
seed giữ mật khẩu hiện tại. Nếu `spamsender` đã khóa từ lần thử trước, chủ động mở khóa ở Quản lý người dùng;
seed không tự mở khóa. Báo cáo mẫu đã xử lý cũng không được đổi về PENDING.

## 2. Build và chạy app

Build một lần để các module dùng đúng phiên bản local:

```sh
./mvnw -pl src/common,src/server,src/user,src/admin -am install -DskipTests
```

Terminal Server:

```sh
java -jar src/server/target/server.jar
```

Terminal User App bình thường:

```sh
./mvnw -pl src/user javafx:run
```

Terminal Admin App:

```sh
./mvnw -pl src/admin javafx:run
```

Nếu backend cũ đang chạy, dừng bằng Ctrl+C rồi chạy JAR vừa build. Giữ DB cũ.

### Cách mở U-26 để test ngay trước khi PR #99 merge

Main chưa có catalog hội thoại thật. Luồng mở từ `ConversationInfoController` thuộc Vùng Đỏ,
không được nối giả bằng các ID mock. Vì vậy chạy User App bình thường hiện **chưa đủ để test gửi thật từ hội thoại**.

Dùng cầu nối manual riêng, không thêm nút hay sửa bố cục app:

```sh
sh script/manual/export-spam-demo.sh
sh script/manual/run-spam-manual.sh
```

Lệnh export chỉ lấy ba ID tin demo cố định của seed, không quét lịch sử riêng tư.
File local `src/user/target/spam-local.json` được Git bỏ qua. Launcher mở màn đăng nhập thật;
đăng nhập `spamreporter`, sau đó tự mở đúng dialog U-DLG-04 với catalog local của hội thoại demo.
Đóng User App bình thường trước khi dùng launcher để tránh nhầm cửa sổ/phiên.
Launcher chỉ mở báo cáo sau khi đăng nhập đúng tài khoản trong snapshot và vào workspace;
đóng dialog sẽ kết thúc launcher, không quay về hội thoại mock để gửi nhầm.

Sau PR #99, truyền catalog local đã giải mã và UUID thật qua `ReportContext` hoặc adapter tương ứng;
không tải lịch sử từ server để bù Context trong service báo cáo.

## 3. Gửi báo cáo trên User — U-26

1. Đăng nhập trong manual launcher. Dialog hiện hai tin của `spamsender` để chọn.
2. Bỏ chọn hết, để lý do trống rồi bấm **Xem trước**: không được gửi, phải báo cần chọn tin/lý do.
3. Chọn một tin, nhập lý do có nội dung. Bấm **Xem trước**.
4. Kiểm tra có đầy đủ ba tin demo: tin được chọn và tin ngữ cảnh; một tin giao chỉ xuất hiện một lần.
   Phải thấy người gửi, thời gian, nội dung, nhãn và số Selected/Context/giao/tổng.
5. Kiểm tra thông báo chia sẻ bản rõ cho Admin. Bấm **Sửa**, đổi lý do, xem trước lại.
6. Bấm **Gửi**, chọn **Hủy** ở xác nhận: chưa có hồ sơ mới.
7. Bấm **Gửi**, rồi **Xác nhận**. Trong lúc chờ, bấm liên tục không được tạo hai báo cáo.
8. Biên nhận **Báo cáo đã được tiếp nhận** phải có UUID và thời điểm do server trả.
   Ghi lại mã này để mở đúng hồ sơ trên Admin, không nhầm hai hồ sơ seed.

Nếu mất phản hồi, giữ nguyên dialog và gói đã xem trước, rồi bấm **Thử lại**.
Service dùng lại đúng UUID/nội dung; không tự thử lại và không lấy thêm tin mới.
Đổi lựa chọn/lý do rồi xem trước lại là một gói mới, không phải retry.
Retry cùng ID/gói (201 rồi 200), khác fingerprint, tombstone và biên 20/30/1 MiB đã có unit test riêng;
bấm nhanh trên UI chỉ kiểm chứng chống gửi trùng trong lúc chờ.

Đối chiếu DB mà không in bản rõ hoặc mật khẩu:

```sh
docker compose exec -T db sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"' <<'SQL'
SELECT r.id, reporter.username AS reporter, target.username AS reported_user,
       r.received_at, r.review_status, count(e.source_message_id) AS evidence_count,
       count(*) FILTER (WHERE e.is_selected) AS selected_count,
       count(*) FILTER (WHERE e.is_context) AS context_count
FROM spam_reports r
JOIN users reporter ON reporter.id=r.reporter_user_id
JOIN users target ON target.id=r.reported_user_id
LEFT JOIN spam_report_evidences e ON e.report_id=r.id
WHERE reporter.username='spamreporter'
GROUP BY r.id, reporter.username, target.username
ORDER BY r.received_at DESC;
SQL
```

Kỳ vọng: một hồ sơ mới cho lần xác nhận; 1 Selected, 3 Context, 3 Evidence với lựa chọn một tin ở trên.
Xác nhận/hủy báo cáo không tự khóa tài khoản, xóa tin hay thay tình bạn.

## 4. Tra cứu và xem bằng chứng trên Admin — A-10

1. Đăng nhập `spamadmin`, mở **Báo cáo spam**.
2. Lọc `spamsender`: có hồ sơ demo và báo cáo vừa gửi. Lọc `spamreporter`: không được hiểu đây là bộ lọc người gửi báo cáo.
   Kết hợp username `spamsender` với một phần email của tài khoản này, thử đổi chữ hoa/thường: vẫn có báo cáo vừa gửi.
   Nhập email của người gửi báo cáo thay thế: không có kết quả. Bấm **Xóa** để đặt lại cả hai ô.
3. Chọn khoảng ngày chứa thời điểm gửi theo giờ Việt Nam. Ngày kết thúc bao gồm hết ngày đó.
   Đảo Từ ngày/Đến ngày: hiện lỗi, không gửi truy vấn với khoảng sai.
4. Thử **Tất cả**, **Chờ xử lý**, **Đã xử lý** và bốn cách sắp xếp.
   Chuyển bộ lọc hoặc hàng nhanh: phản hồi cũ không được đè dữ liệu mới.
5. Chọn mã hồ sơ vừa ghi ở User. Inspector phân biệt người báo cáo và tài khoản bị báo cáo.
6. Mở **Xem tin**: dialog bong bóng chỉ chứa Evidence đã chia sẻ, không phải lịch sử riêng tư đầy đủ.
   Kiểm tra nhãn tin bị báo cáo, người gửi và thời gian. Đóng dialog.
7. Thao tác xem không đổi PENDING, không khóa tài khoản.

Lỗi tải phải là lỗi, không giả thành danh sách rỗng hay bằng chứng đầy đủ.
Đổi bộ lọc hoặc rời rồi mở lại màn hình để tải lại. Mất phiên/quyền phải xác thực lại.

## 5. Khóa tài khoản và đánh dấu xử lý — A-11

1. Mở đúng báo cáo còn PENDING. Ghi nhận UUID tài khoản bị báo cáo, không lấy UUID người báo cáo.
2. Bấm **Khóa**. A-DLG-02 phải hiện đúng username/UUID và hệ quả thu hồi phiên.
3. Bấm **Hủy**: trạng thái tài khoản và báo cáo giữ nguyên.
4. Mở lại xác nhận và khóa. Tài khoản `spamsender` phải thành LOCKED.
   Có thể đăng nhập `spamsender` ở một User App trước đó để kiểm tra phiên bị thu hồi sau khóa.
5. Chạy lại truy vấn DB ở trên hoặc mở lại hồ sơ: báo cáo vẫn **PENDING**; khóa không tự đánh dấu xử lý.
6. Để ghi chú rỗng/toàn khoảng trắng, bấm **Xử lý**: bị từ chối.
7. Nhập ghi chú có nội dung, bấm **Xử lý**. Với bộ lọc Tất cả, hồ sơ hiện lại ở chế độ chỉ đọc;
   nếu đang lọc Chờ xử lý, hồ sơ biến mất khỏi kết quả là đúng.
8. Mở hồ sơ ở bộ lọc Đã xử lý: có ghi chú và thời điểm xử lý, không có ô cho sửa hoặc ghi đè.
   API ghi reviewedByUserId; yêu cầu sau đó, kể cả Admin khác, chỉ nhận kết quả cũ.
9. Đăng xuất/đăng nhập lại: trạng thái tài khoản và hồ sơ vẫn được lưu, không phụ thuộc cửa sổ vừa mở.

Nếu mất phản hồi khi khóa, không tự kết luận thành công. Mỗi lần thử lại service đối chiếu chi tiết/trạng thái hiện tại trước,
server vẫn kiểm tra lại mã hồ sơ, hạn lưu và UUID đích. Hồ sơ mất/hết hạn phải đóng bằng chứng và tải lại danh sách.

Đối chiếu metadata xử lý:

```sh
docker compose exec -T db sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"' <<'SQL'
SELECT r.id, target.username, target.status AS account_status, r.review_status,
       reviewer.username AS reviewed_by, r.reviewed_at, r.review_note IS NOT NULL AS has_review_note
FROM spam_reports r
JOIN users target ON target.id=r.reported_user_id
LEFT JOIN users reviewer ON reviewer.id=r.reviewed_by_user_id
WHERE target.username='spamsender'
ORDER BY r.received_at DESC;
SQL
```

## 6. Kiểm chứng đã thực hiện

- `./mvnw -pl src/common,src/server,src/user,src/admin -am test`: BUILD SUCCESS.
  255 test được báo cáo, 187 chạy pass, 68 skip theo cấu hình hiện có; không chạy profile UI.
- `git diff --check`: pass. OpenAPI parse và toàn bộ local `$ref`: pass.
- Native PostgreSQL tạm: `python3 script/test-db.py --native --flow all`, 383 checks pass;
  có kiểm tra purge cả reporter/target/context-only sender/reviewer, archive/tombstone và giữ lịch sử chat.
  Runner cũng kiểm tra cạnh tranh SQL review tham chiếu: một chuyển trạng thái, giữ ghi chú đầu tiên.
- Seed đã được chạy hai lần trong transaction ROLLBACK: không vi phạm CHECK/FK, không sửa tài khoản cũ.
- Migration trên DB local đã chạy sau khi được cho phép: retention function/purge trigger có mặt,
  digest các hàng ở mọi bảng trước–sau giữ nguyên. **Chưa chạy seed hoặc export demo thật trên DB local.**
- Bootstrap Docker volume mới và cả bốn luồng SQL (`all`, `auth-friends`, `messaging-e2ee-spam`, `logs-analytics`): pass; project test tự dọn. Hai helper `.sh` nằm trong `script/manual/`, không bị PostgreSQL chạy khi init.
- Manual launcher đã compile. FXML User/Admin đã load và render component để đối chiếu Figma: form chọn tin, preview sáng/tối, form nhóm, biên nhận, phản hồi chưa xác nhận, inspector và xác nhận khóa. Đây là render component với fixture, **không phải** bấm nghiệm thu end-to-end hay chứng minh gửi thật thành công.
- Không viết/chạy `*UiIT` mới. Công cụ desktop hiện chưa nhận diện cửa sổ JavaFX; cần bấm nghiệm thu theo mục 3–5 trước khi kết luận UI đạt.
- Đối chiếu giao diện theo [nguồn Figma trong spec](../specs/spam-moderation/spec.md#nguồn-giao-diện). Phần Admin chưa có mẫu giữ chức năng V1 theo quyết định của chủ dự án. Không tuyên bố shell/chat ngoài phạm vi đã giống Figma.
- Postman CLI local 1.75 không hỗ trợ `status`; không có kết quả Postman cloud được tuyên bố.

Expiry đúng 4320 giờ, retry/tombstone và review không ghi đè được kiểm tra bằng test;
không cần đổi đồng hồ máy hoặc sửa thời gian của hồ sơ thật để thử.
