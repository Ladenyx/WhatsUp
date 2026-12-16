package com.chatsystem.common.socket;

import java.util.Objects;
import java.util.UUID;

public record SocketTypingUpdatePayload(UUID conversationId, boolean typing) {
    public SocketTypingUpdatePayload {
        Objects.requireNonNull(conversationId, "conversationId");
    }
}
