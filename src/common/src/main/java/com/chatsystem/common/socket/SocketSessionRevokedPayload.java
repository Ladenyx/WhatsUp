package com.chatsystem.common.socket;

import java.util.Objects;
import java.util.UUID;

/** Payload for {@code session.revoked} delivered immediately before closing the revoked TCP socket. */
public record SocketSessionRevokedPayload(UUID sessionId, SessionRevocationReason reason, String message) {
    public SocketSessionRevokedPayload {
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(message, "message");
        if (message.isBlank()) {
            throw new IllegalArgumentException("message must not be blank");
        }
    }
}
