package com.chatsystem.common.socket;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Raw JSON Client -> Server TCP Socket command envelope. */
public record SocketCommand<T>(String type, UUID requestId, Instant timestamp, T payload) {
    public SocketCommand {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(timestamp, "timestamp");
        Objects.requireNonNull(payload, "payload");
        SocketEventType parsed = SocketEventType.fromWireName(type);
        if (parsed.direction() != SocketEventType.Direction.CLIENT_TO_SERVER) {
            throw new IllegalArgumentException("SocketCommand requires CLIENT_TO_SERVER type, got: " + type);
        }
    }

    public static <T> SocketCommand<T> of(SocketEventType eventType, UUID requestId, Instant timestamp, T payload) {
        Objects.requireNonNull(eventType, "eventType");
        return new SocketCommand<>(eventType.wireName(), requestId, timestamp, payload);
    }

    public SocketEventType eventType() {
        return SocketEventType.fromWireName(type);
    }
}
