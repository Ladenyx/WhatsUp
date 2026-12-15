package com.chatsystem.server.relationship;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.dto.relationship.BlockedUserDto;
import com.chatsystem.common.socket.SocketEventType;
import com.chatsystem.server.api.ApiException;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BlockService {
    private final RelationshipRepository repository;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    public BlockService(RelationshipRepository repository, ApplicationEventPublisher events, Clock clock) {
        this.repository = repository;
        this.events = events;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<BlockedUserDto> blocked(UUID self) { return repository.findBlockedUsers(self); }

    @Transactional
    public BlockedUserDto block(UUID self, UUID other) {
        pair(self, other);
        if (repository.findActiveUser(other).isEmpty()) throw new ApiException(ErrorCode.NOT_FOUND, "Tài khoản không còn khả dụng.");
        repository.insertBlock(self, other);
        repository.deleteFriendship(self, other);
        repository.cancelPendingRequests(self, other, clock.instant());
        events.publishEvent(new RelationshipNotifications.Change(self, other, null, SocketEventType.BLOCK_UPDATED));
        return repository.findBlockedUsers(self).stream().filter(user -> user.userId().equals(other)).findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Tài khoản không còn khả dụng."));
    }

    @Transactional
    public void unblock(UUID self, UUID other) {
        pair(self, other);
        if (repository.deleteBlock(self, other) > 0) {
            events.publishEvent(new RelationshipNotifications.Change(self, other, null, SocketEventType.BLOCK_UPDATED));
        }
    }

    private void pair(UUID self, UUID other) {
        if (other == null || other.equals(self)) throw ApiException.validation("userId", "INVALID", "Chọn tài khoản khác chính mình.");
        repository.lockPair(self, other);
    }
}
