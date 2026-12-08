package com.chatsystem.server.relationship;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.chatsystem.common.dto.relationship.BlockedUserDto;
import com.chatsystem.server.api.ApiException;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

class BlockServiceTest {
    @Test void blockLocksBeforeReadingAndRemovesFriendshipAndBothPendingDirectionsTogether() {
        var repository=mock(RelationshipRepository.class);
        var events=mock(ApplicationEventPublisher.class);
        var now=Instant.parse("2026-12-08T00:00:00Z");
        var service=new BlockService(repository,events,Clock.fixed(now,ZoneOffset.UTC));
        var self=UUID.randomUUID(); var other=UUID.randomUUID();
        var blocked=new BlockedUserDto(other,"other01","Other",now);
        when(repository.findActiveUser(other)).thenReturn(Optional.of(new RelationshipRepository.Contact(other,"other01","Other")));
        when(repository.findBlockedUsers(self)).thenReturn(List.of(blocked));
        assertThat(service.block(self,other)).isEqualTo(blocked);
        var order=inOrder(repository);
        order.verify(repository).lockPair(self,other);
        order.verify(repository).findActiveUser(other);
        order.verify(repository).insertBlock(self,other);
        order.verify(repository).deleteFriendship(self,other);
        order.verify(repository).cancelPendingRequests(self,other,now);
        order.verify(repository).findBlockedUsers(self);
        verify(events).publishEvent(any(RelationshipNotifications.Change.class));
        assertThatThrownBy(() -> service.block(self,self)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.block(self,null)).isInstanceOf(ApiException.class);
    }
    @Test void unblockDeletesOnlyOwnedDirectionAndNeverRestoresFriendshipOrRequests() {
        var repository=mock(RelationshipRepository.class);
        var events=mock(ApplicationEventPublisher.class);
        var service=new BlockService(repository,events,Clock.systemUTC());
        var self=UUID.randomUUID(); var other=UUID.randomUUID();
        service.unblock(self,other);
        var order=inOrder(repository);
        order.verify(repository).lockPair(self,other);
        order.verify(repository).deleteBlock(self,other);
        order.verifyNoMoreInteractions();
        verifyNoInteractions(events); // Repeating an already-completed unblock has no new event.
        verify(repository,never()).insertFriendship(any(),any());
        verify(repository,never()).insertRequest(any(),any(),any(),any());
    }
}
