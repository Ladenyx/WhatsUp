package com.chatsystem.common.dto.relationship;

import java.time.Instant;
import java.util.UUID;

/** A block owned by the caller, without private presence or the opposite block direction (U-10). */
public record BlockedUserDto(UUID userId, String username, String fullName, Instant blockedAt) {
    /** Payload for POST /blocks; blocker identity comes only from the authenticated session. */
    public record BlockRequest(UUID userId) {
    }
}
