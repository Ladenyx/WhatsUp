package com.chatsystem.common.socket;

import java.util.Objects;
import java.util.UUID;

/** Payload for the initial {@code system.auth} handshake command sent right after TCP connect. */
public record SocketAuthPayload(String token, UUID deviceId) {
    public SocketAuthPayload {
        Objects.requireNonNull(token, "token");
        if (token.isBlank()) {
            throw new IllegalArgumentException("token must not be blank");
        }
    }
}
