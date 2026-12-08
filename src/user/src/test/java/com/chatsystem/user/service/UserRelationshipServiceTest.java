package com.chatsystem.user.service;

import static org.junit.jupiter.api.Assertions.*;

import com.chatsystem.common.domain.PresenceStatus;
import com.chatsystem.common.dto.relationship.FriendDto;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UserRelationshipServiceTest {
    @Test
    void mapsRealFriendIdentityWithoutMockIdsAndPreservesPresence() {
        UUID id = UUID.randomUUID();
        var row = ContactItem.friend(new FriendDto(id, "alice01", "Alice", PresenceStatus.ONLINE));
        assertEquals(id.toString(), row.id());
        assertEquals(ContactItem.Relationship.FRIEND, row.relationship());
        assertEquals(PresenceStatus.ONLINE, row.presence());
        assertNull(row.requestId());
    }
}
