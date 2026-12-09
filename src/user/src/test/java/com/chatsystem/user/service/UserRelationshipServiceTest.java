package com.chatsystem.user.service;

import static org.junit.jupiter.api.Assertions.*;

import com.chatsystem.common.domain.PresenceStatus;
import com.chatsystem.common.dto.relationship.FriendDto;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UserRelationshipServiceTest {
    @Test
    void onlyOutgoingPendingRowsWithRequestIdentityOfferWithdrawal() {
        UUID request=UUID.randomUUID();
        assertTrue(new ContactItem("u","user02","Test",null,ContactItem.Relationship.OUTGOING,request).canWithdraw());
        assertFalse(new ContactItem("u","user02","Test",null,ContactItem.Relationship.INCOMING,request).canWithdraw());
        assertFalse(new ContactItem("u","user02","Test",null,ContactItem.Relationship.FRIEND,null).canWithdraw());
        assertFalse(new ContactItem("u","user02","Test",null,ContactItem.Relationship.OUTGOING,null).canWithdraw());
    }

    @Test
    void searchRowKeepsPendingRequestIdentityWithoutInventingPresence() {
        UUID user=UUID.randomUUID(), request=UUID.randomUUID();
        var row=ContactItem.search(new com.chatsystem.common.dto.relationship.UserSearchResultDto(user,"alice01","Alice",
                com.chatsystem.common.dto.relationship.UserSearchResultDto.Relationship.OUTGOING,request));
        assertEquals(ContactItem.Relationship.OUTGOING,row.relationship());
        assertEquals(request,row.requestId());
        assertNull(row.presence());
    }

    @Test
    void nameAndUsernameFilterHandlesCaseAtPrefixAndLiteralCharacters() {
        var row = new ContactItem("user", "Alice01", "Nguyễn Mi%_nh", PresenceStatus.ONLINE, ContactItem.Relationship.FRIEND, null);
        assertTrue(row.matches("  @ALICE  ", true));
        assertTrue(row.matches("mi%_", false));
        assertFalse(row.matches("alice", false));
        assertFalse(row.matches("@", true));
    }

    @Test
    void blockedRowsNeverExposePresenceOrRestoreFriendship() {
        UUID id=UUID.randomUUID();
        var row=ContactItem.blocked(new com.chatsystem.common.dto.relationship.BlockedUserDto(id,"bob001","Bob",java.time.Instant.now()));
        assertEquals(ContactItem.Relationship.BLOCKED,row.relationship());
        assertNull(row.presence());
        assertNull(row.requestId());
    }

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
