package com.chatsystem.server.relationship;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.FriendRequestStatus;
import com.chatsystem.common.dto.relationship.*;
import com.chatsystem.common.socket.SocketEventType;
import com.chatsystem.server.api.ApiException;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FriendRequestService {
    public record SendResult(FriendRequestDto request, boolean created) {}
    private final RelationshipRepository repository;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public FriendRequestService(RelationshipRepository repository, ApplicationEventPublisher events, Clock clock) {
        this.repository = repository;
        this.events = events;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<UserSearchResultDto> search(UUID self, String query) {
        if (query == null || query.strip().isEmpty() || query.strip().equals("@")) {
            throw ApiException.validation("query", "REQUIRED", "Nhập họ tên hoặc tên đăng nhập cần tìm.");
        }
        return repository.searchUsers(self, query);
    }

    @Transactional(readOnly = true)
    public List<FriendRequestDto> incoming(UUID self, String name) { return repository.findIncomingRequests(self, name); }

    @Transactional(readOnly = true)
    public FriendRequestDto get(UUID self, UUID id) {
        var request = find(id);
        if (!request.senderId().equals(self) && !request.recipientId().equals(self)) throw notFound();
        return request;
    }

    @Transactional
    public SendResult send(UUID self, SendFriendRequestRequest body) {
        if (body == null || body.requestId() == null) throw ApiException.validation("requestId", "REQUIRED", "Thiếu mã lời mời.");
        pair(self, body.recipientId());
        available(self);
        available(body.recipientId());
        var previous = repository.findRequest(body.requestId());
        if (previous.isPresent()) return replay(self, body, previous.get());
        unblocked(self, body.recipientId());
        if (repository.areFriends(self, body.recipientId())) throw conflict("Hai tài khoản đã là bạn bè.");
        var pending = repository.findPendingRequest(self, body.recipientId());
        if (pending.isPresent()) {
            if (pending.get().senderId().equals(self)) return new SendResult(pending.get(), false);
            throw conflict("Bạn đã nhận lời mời từ tài khoản này. Hãy xem mục Lời mời kết bạn.");
        }
        int inserted = repository.insertRequest(body.requestId(), self, body.recipientId(), clock.instant());
        var saved = find(body.requestId());
        if (inserted == 0) return replay(self, body, saved);
        changed(self, body.recipientId(), body.requestId(), SocketEventType.FRIEND_REQUEST_CREATED);
        return new SendResult(saved, true);
    }

    @Transactional
    public FriendRequestDto resolve(UUID self, UUID id, boolean accept) {
        var original = find(id); // Immutable participants are needed to determine the pair lock.
        if (!original.recipientId().equals(self)) throw notFound();
        repository.lockPair(original.senderId(), original.recipientId());
        var current = find(id); // Decision/eligibility is read only after acquiring the lock.
        if (current.status() != FriendRequestStatus.PENDING) return current;
        if (accept) {
            available(current.senderId());
            available(current.recipientId());
            unblocked(current.senderId(), current.recipientId());
        }
        var decision = accept ? FriendRequestStatus.ACCEPTED : FriendRequestStatus.REJECTED;
        if (repository.resolvePendingRequest(id, current.senderId(), self, decision, clock.instant()) == 1) {
            if (accept) {
                repository.insertFriendship(current.senderId(), self);
                changed(current.senderId(), self, id, SocketEventType.FRIENDSHIP_CREATED);
            }
            changed(current.senderId(), self, id, SocketEventType.FRIEND_REQUEST_UPDATED);
        }
        return find(id);
    }

    @Transactional
    public FriendRequestDto cancel(UUID self, UUID id) {
        var original = find(id);
        if (!original.senderId().equals(self)) throw notFound();
        repository.lockPair(original.senderId(), original.recipientId());
        var current = find(id);
        if (!current.senderId().equals(self)) throw notFound();
        if (current.status() != FriendRequestStatus.PENDING) return current;
        if (repository.withdrawPendingRequest(id, self, current.recipientId(), clock.instant()) == 1) {
            changed(self, current.recipientId(), id, SocketEventType.FRIEND_REQUEST_UPDATED);
        }
        return find(id);
    }

    private SendResult replay(UUID self, SendFriendRequestRequest body, FriendRequestDto saved) {
        if (!saved.senderId().equals(self) || !saved.recipientId().equals(body.recipientId())) {
            throw new ApiException(ErrorCode.IDEMPOTENCY_CONFLICT, "Mã lời mời đã được sử dụng.");
        }
        return new SendResult(saved, false);
    }

    private void pair(UUID self, UUID other) {
        if (other == null || other.equals(self)) throw ApiException.validation("recipientId", "INVALID", "Chọn tài khoản khác chính mình.");
        repository.lockPair(self, other);
    }

    private void available(UUID userId) {
        if (repository.findActiveUser(userId).isEmpty()) throw notFound();
    }

    private void unblocked(UUID first, UUID second) {
        if (repository.isBlocked(first, second)) {
            throw new ApiException(ErrorCode.BLOCKED_BY_RELATIONSHIP, "Không thể thực hiện yêu cầu với tài khoản này.");
        }
    }

    private FriendRequestDto find(UUID id) { return repository.findRequest(id).orElseThrow(FriendRequestService::notFound); }
    private static ApiException notFound() { return new ApiException(ErrorCode.NOT_FOUND, "Không tìm thấy tài khoản hoặc lời mời hợp lệ."); }
    private static ApiException conflict(String message) { return new ApiException(ErrorCode.CONFLICT, message); }
    private void changed(UUID first, UUID second, UUID id, SocketEventType type) {
        events.publishEvent(new RelationshipNotifications.Change(first, second, id, type));
    }
}
