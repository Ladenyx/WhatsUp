# ĐẶC TẢ USE-CASE

## Thông tin chung (Metadata)

- **Use Case ID**: UC-USR-FRD-03
- **Use Case Name**: Gửi và thu hồi lời mời kết bạn
- **Author / Create by**: tkiet24
- **Date Create**: 04/11/2026
- **Last Updated**: 09/12/2026 — đồng bộ thu hồi lời mời theo DEC-03 và schema.
- **Primary Actor**: Người dùng gửi lời mời
- **Secondary Actor(s)**: Người nhận lời mời.

## Mô tả tổng quan (Summary / Description)

- **Brief Description**: Người dùng đề nghị kết bạn với một tài khoản khác hoặc thu hồi lời mời do mình gửi còn chờ.
- **Goal**: Lời mời được ghi nhận để người nhận quyết định hoặc được người gửi thu hồi trước khi xử lý.
- **Trigger**: Người dùng yêu cầu gửi lời mời kết bạn.

## Điều kiện (Conditions)

- **Pre-conditions**: Người dùng có phiên User Client hợp lệ và đã xác định tài khoản muốn kết bạn.
- **Post-conditions**: Gửi thành công tạo lời mời chờ xử lý; thu hồi thành công chuyển lời mời sang CANCELLED/SENDER_WITHDREW. Cả hai thao tác đều không tạo quan hệ bạn bè.

## Luồng sự kiện (Flow of Events)

### Basic Flow

1. **Người dùng** gửi yêu cầu kết bạn tới tài khoản đã chọn.
2. **Hệ thống** kiểm tra tài khoản và quan hệ hiện tại theo BR-01.
3. **Hệ thống** ghi nhận lời mời chờ xử lý cho người nhận và thông báo kết quả cho người gửi.

### Alternative Flows

- **A1 — Đã gửi lời mời**: Tại bước 2, đã có lời mời cùng chiều đang chờ. Hệ thống trả trạng thái hiện tại; kết thúc.
- **A2 — Đã nhận lời mời từ đối phương**: Tại bước 2, hệ thống giữ lời mời nhận vào để người dùng [chấp nhận hoặc từ chối](UC-USR-FRD-04-process-friend-request.md); kết thúc yêu cầu gửi.
- **A3 — Đã là bạn bè**: Tại bước 2, hệ thống thông báo quan hệ hiện tại; kết thúc.
- **A4 — Thu hồi lời mời đã gửi**: Từ trạng thái `OUTGOING` trong Tìm người dùng, người gửi chọn **Xoá** (thu hồi lời mời). Hệ thống kiểm tra người gửi, khóa cặp theo DEC-03, đọc lại trạng thái và chỉ chuyển lời mời còn `PENDING` sang `CANCELLED`, `cancel_reason = SENDER_WITHDREW`, ghi thời điểm giải quyết. Lời mời không còn trong danh sách nhận của đối phương; không tạo tình bạn hay chiều chặn.
- **A5 — Lời mời đã được xử lý trước khi thu hồi**: Trả trạng thái hiện tại; không ghi đè `ACCEPTED`, `REJECTED` hoặc `CANCELLED`, không hủy một tình bạn đã hình thành. Client chỉ báo đã thu hồi khi server trả `CANCELLED/SENDER_WITHDREW`.

### Exception Flows

- **E1 — Không đủ điều kiện gửi**: Tại bước 2, người dùng tự gửi cho mình, một bên đang chặn hoặc tài khoản đích không còn khả dụng. Hệ thống từ chối lời mời.
- **E2 — Không nhận được xác nhận**: Tại bước 3, hệ thống kiểm tra trạng thái lời mời trước khi thử lại.
- **E3 — Phiên hết hiệu lực**: Hệ thống từ chối yêu cầu và yêu cầu đăng nhập lại.

## Business Rules & Non-Functional Requirements

- **Business Rules (BR)**:
  - **BR-01**: Để gửi lời mời mới, hai tài khoản phải khác nhau, được phép tương tác, chưa là bạn, không có quan hệ chặn ở bất kỳ chiều nào và không có lời mời đang chờ giữa hai bên.
  - **BR-02**: Có lời mời nhận vào thì chỉ được chấp nhận hoặc từ chối; không tạo lời mời ngược chiều hay tự chấp nhận.
  - **BR-03**: Người nhận không cần online để nhận lời mời.
  - **BR-04**: Chỉ người gửi được thu hồi lời mời của mình. Thu hồi không cần người nhận online; không ảnh hưởng chat hoặc nhóm chung. Muốn gửi lại sau khi thu hồi phải tạo lời mời với UUID mới.
  - **BR-05**: Thu hồi đồng thời với đồng ý, từ chối hoặc chặn được tuần tự hóa bằng cùng khóa cặp. Chỉ chuyển tiếp đầu tiên còn hợp lệ được ghi; yêu cầu lặp không đổi thời điểm/lý do giải quyết hoặc tạo thông báo trùng.
- **Non-Functional Requirements (NFR)**:
  - **NFR-01**: Server kiểm tra điều kiện tại thời điểm ghi nhận; yêu cầu lặp hoặc đồng thời không tạo lời mời trùng.
  - **NFR-02**: Trạng thái lời mời gửi và nhận phải nhất quán giữa hai bên.

## Ghi chú đồng bộ UI — 09/12/2026

Ưu tiên đặc tả nghiệp vụ theo xác nhận của người phụ trách: bổ sung chức năng thu hồi lời mời, với nhãn nút **Xoá**, ở trạng thái đã gửi. Schema đã có `SENDER_WITHDREW` và DEC-03 đã liệt kê `cancelFriendRequest`. Frame WF-08-07 hiện chưa có nút này; cần đồng bộ thiết kế sau, không dùng sự thiếu sót của frame để loại bỏ nghiệp vụ trong docs. Không thêm tab hoặc dialog mới.
