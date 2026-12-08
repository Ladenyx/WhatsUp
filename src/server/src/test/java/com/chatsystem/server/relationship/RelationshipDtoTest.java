package com.chatsystem.server.relationship;

import static org.assertj.core.api.Assertions.assertThat;

import com.chatsystem.common.domain.FriendRequestCancelReason;
import com.chatsystem.common.domain.FriendRequestStatus;
import com.chatsystem.common.domain.PresenceStatus;
import com.chatsystem.common.dto.relationship.BlockedUserDto;
import com.chatsystem.common.dto.relationship.FriendDto;
import com.chatsystem.common.dto.relationship.FriendRequestDto;
import com.chatsystem.common.dto.relationship.SendFriendRequestRequest;
import com.chatsystem.common.dto.relationship.UserSearchResultDto;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class RelationshipDtoTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final UUID alice = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private final UUID bob = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private final UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000003");
    private final Instant now = Instant.parse("2026-12-08T00:00:00Z");

    @Test
    void roundTripsFriendsSearchRequestsAndBlocksUsingContractFieldNames() {
        roundTrip(new FriendDto(bob, "bob001", "Bob", PresenceStatus.ONLINE), FriendDto.class);
        roundTrip(new UserSearchResultDto(bob, "bob001", "Bob",
                UserSearchResultDto.Relationship.OUTGOING, requestId), UserSearchResultDto.class);
        roundTrip(new UserSearchResultDto(bob, "bob001", "Bob",
                UserSearchResultDto.Relationship.NONE, null), UserSearchResultDto.class);
        roundTrip(new SendFriendRequestRequest(requestId, bob), SendFriendRequestRequest.class);
        roundTrip(new FriendRequestDto(requestId, alice, bob, "alice01", "Alice",
                FriendRequestStatus.PENDING, null, now, null), FriendRequestDto.class);
        roundTrip(new FriendRequestDto(requestId, alice, bob, "alice01", "Alice",
                FriendRequestStatus.CANCELLED, FriendRequestCancelReason.BLOCKED, now, now), FriendRequestDto.class);
        roundTrip(new BlockedUserDto(bob, "bob001", "Bob", now), BlockedUserDto.class);
        roundTrip(new BlockedUserDto.BlockRequest(bob), BlockedUserDto.BlockRequest.class);
    }

    private <T> void roundTrip(T value, Class<T> type) {
        assertThat(json.readValue(json.writeValueAsString(value), type)).isEqualTo(value);
    }
}
