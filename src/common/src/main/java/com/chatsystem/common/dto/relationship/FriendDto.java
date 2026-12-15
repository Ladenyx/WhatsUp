package com.chatsystem.common.dto.relationship;

import com.chatsystem.common.domain.PresenceStatus;
import java.util.UUID;

/** Current friend with a server-computed presence snapshot (U-06, U-11). */
public record FriendDto(UUID userId, String username, String fullName, PresenceStatus presence) {
}
