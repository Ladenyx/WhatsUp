package com.chatsystem.common.socket;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Payload for {@code presence.snapshot} sent after a {@code USER_CLIENT} connects. */
public record SocketPresenceSnapshotPayload(List<UUID> onlineUserIds) {
    public SocketPresenceSnapshotPayload {
        Objects.requireNonNull(onlineUserIds, "onlineUserIds");
        onlineUserIds = List.copyOf(onlineUserIds);
    }
}
