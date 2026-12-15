package com.chatsystem.server.relationship;

import com.chatsystem.common.socket.SocketEventType;
import com.chatsystem.server.api.ApiException;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UnfriendService {
    private final RelationshipRepository repository;
    private final ApplicationEventPublisher events;
    public UnfriendService(RelationshipRepository repository, ApplicationEventPublisher events) {
        this.repository = repository;
        this.events = events;
    }

    @Transactional
    public void unfriend(UUID self, UUID other) {
        if (other == null || other.equals(self)) throw ApiException.validation("userId", "INVALID", "Chọn tài khoản khác chính mình.");
        repository.lockPair(self, other);
        if (repository.deleteFriendship(self, other) > 0) {
            events.publishEvent(new RelationshipNotifications.Change(self, other, null, SocketEventType.FRIENDSHIP_REMOVED));
        }
    }
}
