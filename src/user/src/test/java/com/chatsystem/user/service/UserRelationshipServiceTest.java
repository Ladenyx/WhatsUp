package com.chatsystem.user.service;

import static org.junit.jupiter.api.Assertions.*;

import com.chatsystem.common.domain.PresenceStatus;
import com.chatsystem.common.dto.relationship.FriendDto;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UserRelationshipServiceTest {
    @Test
    void mapsIncomingRequestUsingItsSenderAndStableRequestId() {
        UUID sender = UUID.randomUUID(), receiver = UUID.randomUUID(), request = UUID.randomUUID();
        var dto = new com.chatsystem.common.dto.relationship.FriendRequestDto(request, sender, receiver,
                "alice01", "Alice", com.chatsystem.common.domain.FriendRequestStatus.PENDING, null, java.time.Instant.now(), null);
        var row = ContactItem.incoming(dto);
        assertEquals(sender.toString(), row.id());
        assertEquals(request, row.requestId());
        assertEquals(ContactItem.Relationship.INCOMING, row.relationship());
        assertNull(row.presence());
    }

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
