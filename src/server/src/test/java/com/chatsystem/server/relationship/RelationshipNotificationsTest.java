package com.chatsystem.server.relationship;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.chatsystem.common.socket.SocketEventType;
import com.chatsystem.server.socket.SocketEventDispatcher;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

class RelationshipNotificationsTest {
    @Test void blockPushDoesNotIdentifyTheBlockerAndListenerRunsAfterCommit() throws Exception {
        var dispatcher=mock(SocketEventDispatcher.class);
        var notifications=new RelationshipNotifications(dispatcher);
        var self=UUID.randomUUID(); var other=UUID.randomUUID();
        notifications.committed(new RelationshipNotifications.Change(self,other,null,SocketEventType.BLOCK_UPDATED));
        verify(dispatcher).sendToUser(eq(self),eq(SocketEventType.BLOCK_UPDATED),isNull(),eq(Map.of("userId",other)),isNull());
        verify(dispatcher).sendToUser(eq(other),eq(SocketEventType.BLOCK_UPDATED),isNull(),eq(Map.of("refreshRelationships",true)),isNull());
        var annotation=RelationshipNotifications.class.getMethod("committed",RelationshipNotifications.Change.class)
                .getAnnotation(TransactionalEventListener.class);
        assertThat(annotation.phase()).isEqualTo(TransactionPhase.AFTER_COMMIT);
        assertThat(annotation.fallbackExecution()).isFalse();
    }
}
