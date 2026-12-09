package com.chatsystem.server.relationship;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.chatsystem.common.socket.SocketEventType;
import com.chatsystem.server.api.ApiException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

class UnfriendServiceTest {
    @Test void unfriendLocksAndDeletesOnlyFriendshipAndCanBeRepeated() {
        var repository=mock(RelationshipRepository.class);
        var publisher=mock(ApplicationEventPublisher.class);
        var service=new UnfriendService(repository,publisher);
        var self=UUID.randomUUID(); var other=UUID.randomUUID();
        when(repository.deleteFriendship(self,other)).thenReturn(1,0);
        service.unfriend(self,other);
        service.unfriend(self,other);
        var order=inOrder(repository);
        order.verify(repository).lockPair(self,other);
        order.verify(repository).deleteFriendship(self,other);
        order.verify(repository).lockPair(self,other);
        order.verify(repository).deleteFriendship(self,other);
        order.verifyNoMoreInteractions(); // No chat/group/block operation is performed.
        var event=ArgumentCaptor.forClass(RelationshipNotifications.Change.class);
        verify(publisher).publishEvent(event.capture());
        assertThat(event.getValue().type()).isEqualTo(SocketEventType.FRIENDSHIP_REMOVED);
        assertThatThrownBy(() -> service.unfriend(self,self)).isInstanceOf(ApiException.class);
    }
}
