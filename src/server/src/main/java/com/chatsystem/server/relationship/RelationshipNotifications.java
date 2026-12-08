package com.chatsystem.server.relationship;

import com.chatsystem.common.socket.SocketEventType;
import com.chatsystem.server.socket.SocketEventDispatcher;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/** Domain invalidations are delivered after commit, never for a rolled-back relationship mutation. */
@Component
public class RelationshipNotifications {
    public record Change(UUID actor, UUID other, UUID requestId, SocketEventType type) {}
    private static final Logger LOG = LoggerFactory.getLogger(RelationshipNotifications.class);
    private final SocketEventDispatcher dispatcher;

    public RelationshipNotifications(SocketEventDispatcher dispatcher) { this.dispatcher = dispatcher; }

    @TransactionalEventListener
    public void committed(Change change) {
        try {
            dispatcher.sendToUser(change.actor(), change.type(), change.requestId(), Map.of("userId", change.other()), null);
            // A block never discloses who blocked the recipient; the signal only invalidates cached rights.
            var otherPayload = change.type() == SocketEventType.BLOCK_UPDATED
                    ? Map.of("refreshRelationships", true) : Map.of("userId", change.actor());
            dispatcher.sendToUser(change.other(), change.type(), change.requestId(), otherPayload, null);
        } catch (RuntimeException failure) {
            // The write is already committed. A push failure must not turn it into a false REST failure.
            LOG.warn("Relationship push failed; clients will refresh their lists", failure);
        }
    }
}
