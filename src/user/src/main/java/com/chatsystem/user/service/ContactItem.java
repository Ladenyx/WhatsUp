package com.chatsystem.user.service;

import com.chatsystem.common.domain.PresenceStatus;
import com.chatsystem.common.dto.relationship.FriendDto;
import java.util.UUID;

/** Only the identity and relationship fields actually displayed by Contacts. */
public record ContactItem(String id, String username, String fullName, PresenceStatus presence,
                          Relationship relationship, UUID requestId) {
    public enum Relationship { NONE, FRIEND, INCOMING, OUTGOING, BLOCKED, BLOCKED_ME }

    public static ContactItem friend(FriendDto user) {
        return new ContactItem(user.userId().toString(), user.username(), user.fullName(), user.presence(), Relationship.FRIEND, null);
    }
}
