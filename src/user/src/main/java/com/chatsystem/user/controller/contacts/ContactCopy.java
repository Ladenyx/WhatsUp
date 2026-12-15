package com.chatsystem.user.controller.contacts;

import com.chatsystem.common.domain.FriendRequestCancelReason;
import com.chatsystem.common.dto.relationship.FriendRequestDto;

/** Short visible copy; controllers retain the full action names for tooltips and accessibility. */
final class ContactCopy {
    private ContactCopy() {}

    static String buttonLabel(String action, String fullLabel) {
        return switch (action) {
            case "withdraw" -> "Xoá";
            case "view-request" -> "Xem";
            default -> fullLabel;
        };
    }

    static String requestStatus(FriendRequestDto request) {
        return switch (request.status()) {
            case PENDING -> "Đã gửi lời mời";
            case ACCEPTED -> "Đã kết bạn";
            case REJECTED -> "Lời mời đã bị từ chối";
            case CANCELLED -> request.cancelReason() == FriendRequestCancelReason.SENDER_WITHDREW
                    ? "Đã thu hồi" : "Lời mời đã huỷ";
        };
    }
}
