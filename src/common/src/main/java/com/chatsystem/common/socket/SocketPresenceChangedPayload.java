package com.chatsystem.common.socket;

import com.chatsystem.common.domain.PresenceStatus;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Payload for {@code presence.changed} scoped strictly to eligible non-blocked contacts. */
public record SocketPresenceChangedPayload(UUID userId, PresenceStatus status, Instant changedAt) {
    public SocketPresenceChangedPayload {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(changedAt, "changedAt");
    }
}
