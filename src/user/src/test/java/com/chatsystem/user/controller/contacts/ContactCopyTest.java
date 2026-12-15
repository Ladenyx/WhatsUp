package com.chatsystem.user.controller.contacts;

import static org.junit.jupiter.api.Assertions.*;

import com.chatsystem.common.domain.FriendRequestCancelReason;
import com.chatsystem.common.domain.FriendRequestStatus;
import com.chatsystem.common.dto.relationship.FriendRequestDto;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ContactCopyTest {
    @Test void shortLabelsKeepOtherActionsUnambiguous() {
        assertEquals("Xoá", ContactCopy.buttonLabel("withdraw", "Thu hồi lời mời"));
        assertEquals("Xem", ContactCopy.buttonLabel("view-request", "Xem lời mời"));
        assertEquals("Hủy kết bạn", ContactCopy.buttonLabel("unfriend", "Hủy kết bạn"));
        assertEquals("Chặn", ContactCopy.buttonLabel("block", "Chặn"));
    }

    @Test void requestFeedbackUsesPlainVietnameseRatherThanProtocolStates() {
        assertEquals("Đã gửi lời mời", ContactCopy.requestStatus(request(FriendRequestStatus.PENDING, null)));
        assertEquals("Đã kết bạn", ContactCopy.requestStatus(request(FriendRequestStatus.ACCEPTED, null)));
        assertEquals("Lời mời đã bị từ chối", ContactCopy.requestStatus(request(FriendRequestStatus.REJECTED, null)));
        assertEquals("Đã thu hồi", ContactCopy.requestStatus(request(FriendRequestStatus.CANCELLED, FriendRequestCancelReason.SENDER_WITHDREW)));
        assertEquals("Lời mời đã huỷ", ContactCopy.requestStatus(request(FriendRequestStatus.CANCELLED, FriendRequestCancelReason.BLOCKED)));
    }

    private FriendRequestDto request(FriendRequestStatus status, FriendRequestCancelReason reason) {
        Instant now = Instant.now();
        return new FriendRequestDto(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "user01", "User",
                status, reason, now, status == FriendRequestStatus.PENDING ? null : now);
    }
}
