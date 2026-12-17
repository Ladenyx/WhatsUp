# Manual test Contacts — U-06 đến U-11

Dùng hai User App với hai tài khoản khác nhau. Không bật chế độ mock.

## Chuẩn bị

Đóng app và backend cũ. Giữ cấu hình DB hiện tại, rồi chạy từ thư mục gốc:

```sh
docker compose up -d --wait db
docker compose exec -T db sh -c 'psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -f /docker-entrypoint-initdb.d/migrations/01-relationships.sql'
./mvnw -pl src/common,src/server,src/user -am install -DskipTests
```

Migration bổ sung bảng vào DB cũ, không reset dữ liệu. Nếu schema Messaging chỉ có
một phần, script dừng để kiểm tra thay vì tự sửa.

Nếu chưa có hai tài khoản test, nạp demo một lần:

```sh
docker compose exec -T db sh -c 'psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -f /docker-entrypoint-initdb.d/seed/demo-seed.sql'
```

Demo dùng `user01`, `user02` với mật khẩu `User@123`. Không seed lại giữa các bước.
Nếu tài khoản đã có, dùng mật khẩu hiện tại; seed không đổi mật khẩu cũ.

## Mở app

Giữ backend chạy trong một terminal:

```sh
java -jar src/server/target/server.jar
```

Mở thêm hai terminal, mỗi terminal chạy:

```sh
./mvnw -pl src/user javafx:run
```

App A đăng nhập tài khoản trung tâm; App B đăng nhập tài khoản còn lại.

## Các bước thử

1. **U-06:** Mở Tất cả bạn bè, lọc theo họ tên rồi xoá bộ lọc. Danh sách phải đúng.
2. **U-11:** Khi B mở app, A thấy B trong Online. Đóng B, đợi 10–15 giây: B offline. Mở lại B: online trở lại.
3. **U-09:** Chọn Hủy kết bạn rồi Huỷ: không thay đổi. Xác nhận lại: hai bên không còn là bạn.
4. **U-07:** A tìm `@username` của B và Kết bạn. Chọn **Xoá** để thu hồi: lời mời mất ở B. A có thể gửi lại.
5. **U-08:** B thử Từ chối một lời mời, rồi Đồng ý lời mời mới. Chỉ đồng ý mới tạo tình bạn hai chiều.
6. **U-10/U-11:** Trong tab Online, A thấy **Nhắn tin**, **Tạo nhóm** và **Chặn** cạnh B. Chọn **Chặn** rồi hủy: B vẫn là bạn. Chặn lại và xác nhận: B biến mất khỏi Online, có trong Đã chặn của A và không tìm thấy A. Bỏ chặn không tự kết bạn lại.
7. **Thao tác đồng thời:** A xoá lời mời lúc B đồng ý. Chỉ một kết quả được ghi; không mất tình bạn nếu đồng ý đã thắng.
8. **Lỗi mạng:** Đổi từ khóa nhanh, chuyển tab lúc đang tải, dừng/mở lại backend. Không hiện kết quả cũ sai bộ lọc, không báo rỗng giả hoặc tự lặp thao tác ghi.
9. **Điều hướng:** Thử Nhắn tin và Tạo nhóm. Phần này chỉ kiểm tra mở đúng màn; nghiệp vụ chat/nhóm thuộc phần khác.

Đóng và mở lại app để kiểm tra dữ liệu vẫn còn. Khi chưa đồng bộ presence,
trạng thái phải là chưa rõ, không tự chuyển thành offline.

## Đã kiểm tra

Unit tests: 189 passed, 55 skipped. Smoke REST/presence trên PostgreSQL tạm:
62 kiểm tra pass, gồm thu hồi và thao tác đồng thời. Migration đã được thử với
schema cũ và giữ tài khoản có sẵn. UI manual chưa được ghi nhận là đã pass.
