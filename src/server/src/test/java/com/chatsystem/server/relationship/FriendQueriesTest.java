package com.chatsystem.server.relationship;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.chatsystem.common.domain.PresenceStatus;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.socket.PresenceService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FriendQueriesTest {
    private final RelationshipRepository repository = mock(RelationshipRepository.class);
    private final PresenceService presence = mock(PresenceService.class);
    private final RelationshipService service = new RelationshipService(repository, presence);
    private final UUID self = UUID.randomUUID();
    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();

    @Test
    void friendsUseLivePresenceAndOnlineEndpointKeepsOnlyOnlineFriends() {
        when(repository.findFriends(self, "An")).thenReturn(List.of(
                new RelationshipRepository.Contact(alice, "alice01", "An"),
                new RelationshipRepository.Contact(bob, "bob001", "Anh")));
        when(presence.isOnline(alice)).thenReturn(true);
        assertThat(service.friends(self, "An", false)).extracting(f -> f.presence())
                .containsExactly(PresenceStatus.ONLINE, PresenceStatus.OFFLINE);
        assertThat(service.friends(self, "An", true)).extracting(f -> f.userId()).containsExactly(alice);
    }

    @Test
    void emptyFriendsRemainEmptyAndMissingSessionIsRejected() {
        when(repository.findFriends(self, "")).thenReturn(List.of());
        assertThat(service.friends(self, "", false)).isEmpty();
        assertThatThrownBy(() -> RelationshipController.userId(new org.springframework.mock.web.MockHttpServletRequest()))
                .isInstanceOf(ApiException.class);
    }
}
