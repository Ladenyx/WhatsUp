# Báo cáo và kiểm duyệt spam — U-26, A-10, A-11

Nguồn nghiệp vụ: [DEC-10](../../decisions/spam-moderation-and-retention.md),
[User RPT-01](../../requirements/use-cases/user/spam-reporting/UC-USR-RPT-01-submit-spam-report.md),
[Admin SPAM-01..03](../../requirements/use-cases/admin/spam-moderation/UC-ADM-SPAM-01-browse-spam-reports.md).

- User chỉ gửi: 1–20 Selected, tối đa 30 Context mới nhất từ local, gộp theo ID. Xem trước đủ nhãn, người gửi, giờ, nội dung trước đồng ý chia sẻ bản rõ. Không tải bù, cắt nội dung hoặc đổi gói sau xác nhận.
- Server xác định reporter từ phiên USER_CLIENT, kiểm tra quyền/metadata; dùng canonical UTF-8 <= 1 MiB và SHA-256. Lưu toàn gói trong một transaction. Retry cùng ID/gói trả biên nhận tiếp nhận cũ; khác gói 409; tombstone 410. Biên nhận User không trả ghi chú kiểm duyệt.
- Admin hệ thống dùng ADMIN_APP: danh sách metadata có phân trang, lọc theo ngày Việt Nam, username và email của tài khoản bị báo cáo, trạng thái xử lý; sắp xếp theo giờ hoặc username. Chi tiết chỉ snapshot được chia sẻ, không đọc lịch sử chat thay bằng chứng.
- Khóa tài khoản và đánh dấu REVIEWED độc lập. Khóa qua A-03 kèm spamReportId, server kiểm tra liên kết userId/hạn hồ sơ. Giữ A-DLG-02. REVIEWED bắt buộc ghi chú, chỉ một lần chuyển, yêu cầu tiếp theo trả trạng thái cũ, không ghi đè.
- Hết 4320 giờ: chặn đọc/ghi/retry ngay, archive metadata theo ngày + tombstone + xóa snapshot trong một transaction. Tác vụ dọn định kỳ không thay thế guard mỗi lần truy cập. Purge tài khoản phải archive toàn hồ sơ trước DELETE, không NULL FK hay xóa lẻ evidence.
- Giữ ba bước nghiệp vụ User (chọn, xem trước/đồng ý, biên nhận); không thêm thanh bước ngoài Figma. Giữ chức năng V1: bảng/bộ lọc/inspector, evidence bubbles, khóa và đánh dấu xử lý của Admin. Phản hồi cũ không ghi đè màn hình/phiên mới; lỗi không giả thành rỗng; không tự thử lại thao tác ghi.
- Main chưa có chat thật (#99): HttpSpamReportService nhận ConversationCatalog local có UUID thật; không biến fixture thành bằng chứng thật. Entry point hội thoại thật để PR #99 nối sau. Manual harness dùng cùng dialog và catalog demo xuất từ DB hiện có, không thêm nút app.

Chi tiết DTO và endpoint: [OpenAPI](../../architecture/contracts/openapi.yaml).

## Nguồn giao diện

- User: [WF-07-50 / chọn tin](https://www.figma.com/design/4kSG28zCQIaiT5JpAoxAKb?node-id=328-13349), [WF-07-44 / xem trước](https://www.figma.com/design/4kSG28zCQIaiT5JpAoxAKb?node-id=326-13124), [REPORT-GROUP](https://www.figma.com/design/4kSG28zCQIaiT5JpAoxAKb?node-id=434-15534), các trạng thái P1 cùng trang.
- Admin: [Báo cáo spam](https://www.figma.com/design/4kSG28zCQIaiT5JpAoxAKb?node-id=225-1379). Các phần chưa có mẫu (lọc trạng thái, ghi chú REVIEWED, dialog bong bóng) giữ chức năng V1 và đồng bộ kiểu dáng Figma, theo xác nhận của chủ dự án.
- Unslop dùng để bỏ trang trí/chữ lặp, không đổi nghiệp vụ hoặc tự thiết kế thêm nút. Các controller Vùng Đỏ và shell ngoài cụm này không được sửa.

Nhãn nút được rút gọn theo yêu cầu chủ dự án: **Xem trước**, **Sửa**, **Gửi**, **Xác nhận**, **Khóa**, **Xử lý**, **Xem tin**. Tiêu đề, tài khoản đích, hệ quả thao tác và thông báo chia sẻ bản rõ vẫn giữ đầy đủ; không đổi hành vi hoặc thêm nút.
