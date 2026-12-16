package com.chatsystem.common.socket;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record SocketTypingChangedPayload(UUID conversationId, UUID userId, String fullName,
                                         boolean typing, Instant expiresAt) {
    public SocketTypingChangedPayload {
        Objects.requireNonNull(conversationId, "conversationId");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(fullName, "fullName");
        if (typing) Objects.requireNonNull(expiresAt, "expiresAt");
    }
}
