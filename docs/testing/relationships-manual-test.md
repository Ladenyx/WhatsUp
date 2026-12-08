# Manual test UI — Relationship Management (U-06 → U-11)

Nhánh gộp: `feature/v2-u06-u11-relationships`. Test trực tiếp trên User App,
không bật `chatsystem.mock`, không chạy `-Pui-tests`. Dùng hai tài khoản khác nhau.

## 1. Chuẩn bị một lần, giữ nguyên DB cũ

Đóng User App cũ và Ctrl+C backend cũ. Từ thư mục gốc repo:

```sh
docker compose up -d --wait db
docker compose exec -T db sh -c 'psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -f /docker-entrypoint-initdb.d/migrations/01-relationships.sql'
./mvnw -pl src/common,src/server,src/user -am install -DskipTests
```

Giữ cấu hình DB đang kết nối thành công trong `config/server.properties`.
Migration bổ sung schema trên chính DB hiện có; không tạo DB mới, không reset
volume, không đổi tài khoản/mật khẩu. Nếu schema Messaging mới có một phần,
script dừng và rollback thay vì tự sửa dữ liệu.

Nếu chưa có hai tài khoản test, có thể nạp demo **một lần**:

```sh
docker compose exec -T db sh -c 'psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -f /docker-entrypoint-initdb.d/seed/demo-seed.sql'
```

Demo: `user01`, `user02`, `user03`, mật khẩu `User@123`. Không seed lại giữa các
bước vì seed có thể tạo lại các tình bạn demo vừa hủy.

## 2. Mở backend và hai User App

Terminal 1, giữ backend chạy:

```sh
java -jar src/server/target/server.jar
```

Terminal 2 và terminal 3, mỗi terminal chạy:

```sh
./mvnw -pl src/user javafx:run
```

- App A đăng nhập `user01`; App B đăng nhập `user02` (hoặc hai tài khoản thật).
- Cả hai mở **Bạn bè & Kết nối**. Dữ liệu ở đây là REST/PostgreSQL thật.
- Presence đã bắt đầu từ lúc vào workspace, không cần cả hai cùng ở tab Contacts.

## 3. Checklist theo thứ tự

| Bước | Thao tác UI | Kết quả cần thấy |
| --- | --- | --- |
| U-06 | A mở Tất cả bạn bè; lọc theo họ tên B | Đúng người, username và trạng thái. Xóa bộ lọc trả lại danh sách. |
| U-11 | B vẫn mở app; A mở Đang online | B xuất hiện nếu đang là bạn. Lọc theo tên hoạt động. |
| Presence | Đóng App B, đợi khoảng 10–15 giây; mở lại và đăng nhập | B chuyển offline rồi online lại. Không bị coi offline chỉ vì chuyển màn hình. |
| U-09 / hủy dialog | A chọn Hủy kết bạn với B rồi Quay lại | Quan hệ không đổi. |
| U-09 / xác nhận | A xác nhận Hủy kết bạn | B mất khỏi danh sách bạn A và ngược lại; không tạo chiều chặn. |
| U-07 | A sang Tìm người dùng, nhập `@user02`, chọn Kết bạn | Chỉ sau xác nhận server mới hiện Đã gửi lời mời và nút **Thu hồi lời mời** theo docs ưu tiên. |
| U-07 / thu hồi | Trước khi B xử lý, A chọn Thu hồi lời mời ở kết quả tìm kiếm | Lời mời biến mất ở B; A trở về trạng thái chưa kết bạn và có thể gửi lời mời mới. Không đổi chat/nhóm hoặc tạo chiều chặn. |
| U-08 / từ chối | A gửi lại; B sang Lời mời kết bạn, lọc theo **họ tên** A rồi Từ chối | Lời mời biến mất; chưa trở thành bạn. A có thể gửi lời mời mới. |
| U-08 / đồng ý | A gửi lại; B chọn Đồng ý | Hai bên xuất hiện trong Tất cả bạn bè; online được cập nhật. |
| Race thu hồi/đồng ý | Với lời mời mới, A chọn Thu hồi và B chọn Đồng ý gần như cùng lúc | Chỉ một kết quả thắng. Nếu đã đồng ý thì giữ tình bạn; nếu đã thu hồi thì không tạo tình bạn. Không báo thu hồi thành công giả. |
| U-10 / hủy dialog | A chọn Chặn B rồi Quay lại | Quan hệ không đổi. |
| U-10 / chặn | A xác nhận Chặn B | Tình bạn biến mất hai phía; B có trong Đã chặn của A. B tìm A không có kết quả. |
| U-10 / bỏ chặn | A mở Đã chặn, Bỏ chặn B và xác nhận | B mất khỏi danh sách chặn; tình bạn/lời mời cũ **không** khôi phục. Muốn kết bạn lại phải gửi lời mời mới. |
| Điều hướng | Khi đang là bạn, thử Nhắn tin và Tạo nhóm ở Online/Search | Giữ nguyên lời gọi điều hướng V1 sang Conversations/Create Group. Không nối nút Chặn ở drawer U-SCR-09. |
| Async/lỗi | Gõ đổi từ khóa nhanh; chuyển tab/màn hình khi đang tải; dừng backend rồi khởi động lại | Không bị phản hồi cũ ghi đè. Có thông báo lỗi/Thử lại, không báo danh sách rỗng giả. Không tự gửi lại thao tác ghi chưa rõ kết quả. |

Lưu ý phạm vi: Chat, lịch sử và nghiệp vụ tạo nhóm thật thuộc các phần/PR khác.
Các controller chat/group trong Vùng Đỏ không được thay đổi trong cụm này.
Tình bạn, lời mời, chặn/bỏ chặn ở Contacts đã nối live.

Khi mất kết nối, trạng thái presence chưa đồng bộ được hiển thị là chưa rõ,
không suy thành offline. Tài khoản bị chặn không được xuất hiện trong search;
client không tiết lộ chiều chặn của đối phương.

## 4. Kiểm tra tự động đã thực hiện

- `./mvnw -pl src/common,src/server,src/user -am test`: 187 passed, 55 skipped,
  không failure/error; không thêm `*UiIT`.
- Smoke REST + TCP presence trên PostgreSQL tạm: 62 kiểm tra thành công (gồm quyền thu hồi, gọi lặp và race accept/cancel).
- Migration từ schema Auth/Analytics 10 bảng lên đầy đủ 25 bảng, chạy hai lần
  và xác nhận tài khoản có sẵn còn nguyên. DB tạm được dọn sau lượt.
- YAML OpenAPI, các `$ref`, operation IDs và path parameters được kiểm tra cục bộ.
- UI manual do người review thực hiện theo checklist trên; chưa ghi nhận là đã pass.
