package com.chatsystem.common.dto.relationship;

import java.util.UUID;

/** Client retains requestId for retries; sender identity comes only from the authenticated session. */
public record SendFriendRequestRequest(UUID requestId, UUID recipientId) {
}
