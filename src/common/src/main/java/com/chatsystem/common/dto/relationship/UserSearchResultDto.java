package com.chatsystem.common.dto.relationship;

import java.util.UUID;

/** Search-safe relationship state; blocked pairs never appear in results (U-07). */
public record UserSearchResultDto(
        UUID userId,
        String username,
        String fullName,
        Relationship relationship,
        UUID requestId
) {
    /** requestId is non-null only for the two pending-request states. */
    public enum Relationship {
        NONE, FRIEND, OUTGOING, INCOMING
    }
}
