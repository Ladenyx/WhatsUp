package com.chatsystem.common.socket;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Raw JSON Server -> Client TCP Socket event envelope. */
public record SocketEvent<T>(
        String type,
        UUID eventId,
        Long seq,
        UUID requestId,
        Instant timestamp,
        T payload
) {
    public SocketEvent {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(timestamp, "timestamp");
        Objects.requireNonNull(payload, "payload");
        SocketEventType parsed = SocketEventType.fromWireName(type);
        if (parsed.direction() != SocketEventType.Direction.SERVER_TO_CLIENT) {
            throw new IllegalArgumentException("SocketEvent requires SERVER_TO_CLIENT type, got: " + type);
        }
        if (parsed.sequenced() && (seq == null || seq < 1)) {
            throw new IllegalArgumentException("Sequenced event " + type + " requires positive seq");
        }
        if (!parsed.sequenced() && seq != null) {
            throw new IllegalArgumentException("Ephemeral event " + type + " must have null seq");
        }
    }

    public static <T> SocketEvent<T> ephemeral(
            SocketEventType eventType,
            UUID eventId,
            UUID requestId,
            Instant timestamp,
            T payload
    ) {
        Objects.requireNonNull(eventType, "eventType");
        return new SocketEvent<>(eventType.wireName(), eventId, null, requestId, timestamp, payload);
    }

    public static <T> SocketEvent<T> sequenced(
            SocketEventType eventType,
            UUID eventId,
            long seq,
            UUID requestId,
            Instant timestamp,
            T payload
    ) {
        Objects.requireNonNull(eventType, "eventType");
        return new SocketEvent<>(eventType.wireName(), eventId, seq, requestId, timestamp, payload);
    }

    public SocketEventType eventType() {
        return SocketEventType.fromWireName(type);
    }
}
