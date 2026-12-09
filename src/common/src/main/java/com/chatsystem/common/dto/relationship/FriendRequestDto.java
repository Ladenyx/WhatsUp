package com.chatsystem.common.dto.relationship;

import com.chatsystem.common.domain.FriendRequestCancelReason;
import com.chatsystem.common.domain.FriendRequestStatus;
import java.time.Instant;
import java.util.UUID;

/** Persisted request state with sender identity for the incoming-requests tab (U-07, U-08). */
public record FriendRequestDto(
        UUID requestId,
        UUID senderId,
        UUID recipientId,
        String senderUsername,
        String senderFullName,
        FriendRequestStatus status,
        FriendRequestCancelReason cancelReason,
        Instant createdAt,
        Instant resolvedAt
) {
}
