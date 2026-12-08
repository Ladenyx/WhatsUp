package com.chatsystem.user.service;

import com.chatsystem.common.domain.PresenceStatus;
import com.chatsystem.common.dto.relationship.*;
import java.util.UUID;

/** Only the identity and relationship fields actually displayed by Contacts. */
public record ContactItem(String id, String username, String fullName, PresenceStatus presence,
                          Relationship relationship, UUID requestId) {
    public enum Relationship { NONE, FRIEND, INCOMING, OUTGOING, BLOCKED, BLOCKED_ME }

    public boolean canWithdraw() {
        return relationship == Relationship.OUTGOING && requestId != null;
    }

    public boolean matches(String query, boolean includeUsername) {
        String value = query == null ? "" : query.strip().toLowerCase(java.util.Locale.ROOT);
        if (fullName.toLowerCase(java.util.Locale.ROOT).contains(value)) return true;
        String handle = value.startsWith("@") ? value.substring(1) : value;
        return includeUsername && !handle.isEmpty() && username.toLowerCase(java.util.Locale.ROOT).contains(handle);
    }

    public static ContactItem blocked(BlockedUserDto user) {
        return new ContactItem(user.userId().toString(), user.username(), user.fullName(), null, Relationship.BLOCKED, null);
    }

    public static ContactItem incoming(FriendRequestDto request) {
        return new ContactItem(request.senderId().toString(), request.senderUsername(), request.senderFullName(),
                null, Relationship.INCOMING, request.requestId());
    }

    public static ContactItem search(UserSearchResultDto user) {
        return new ContactItem(user.userId().toString(), user.username(), user.fullName(), null,
                Relationship.valueOf(user.relationship().name()), user.requestId());
    }

    public static ContactItem friend(FriendDto user) {
        return new ContactItem(user.userId().toString(), user.username(), user.fullName(), user.presence(), Relationship.FRIEND, null);
    }
}
