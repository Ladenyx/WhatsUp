package com.chatsystem.server.messaging;

import com.chatsystem.common.api.*;
import com.chatsystem.common.crypto.GroupCrypto;
import com.chatsystem.common.domain.PresenceStatus;
import com.chatsystem.common.domain.MessageDeliveryState;
import com.chatsystem.common.socket.SocketReceiptPayload;
import java.time.Instant;
import com.chatsystem.common.dto.messaging.*;
import com.chatsystem.common.socket.SocketEventType;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.socket.PresenceService;
import com.chatsystem.server.socket.SocketEventDispatcher;
import java.util.Objects;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ConversationService {
    private final ConversationRepository repository;
    private final TransactionTemplate transactions;
    private final SocketEventDispatcher dispatcher;
    private final PresenceService presence;

    public ConversationService(ConversationRepository repository, PlatformTransactionManager manager,
            SocketEventDispatcher dispatcher, PresenceService presence) {
        this.repository=repository;this.transactions=new TransactionTemplate(manager);
        this.dispatcher=dispatcher;this.presence=presence;
    }

    public UUID openDirect(UUID user, UUID peerId, String username) {
        if (peerId==null && (username==null || username.isBlank()))
            throw new ApiException(ErrorCode.VALIDATION_ERROR,"Nhập tên đăng nhập người nhận.");
        return transactions.execute(status -> {
            UUID peer=repository.activePeer(peerId,username==null ? null : username.strip());
            if (user.equals(peer)) throw new ApiException(ErrorCode.VALIDATION_ERROR,"Hãy chọn một người dùng khác.");
            repository.lockPair(user,peer);
            requireUnblocked(user,peer);
            return repository.findOrCreateDirect(user,peer);
        });
    }

    public CursorPage<ConversationSummaryDto> list(UUID user,int limit,String cursor) {
        requireLimit(limit);
        var page=repository.list(user,limit,MessageCursor.decode(cursor));
        return new CursorPage<>(page.items().stream().map(row -> new ConversationSummaryDto(row.id(),row.type(),
                row.title(),row.peerUserId(),row.peerUserId() == null ? null : (presence.isOnline(row.peerUserId()) ? PresenceStatus.ONLINE : PresenceStatus.OFFLINE),
                row.encrypted(),row.unreadCount(),row.memberCount(),row.lastMessagePreview(),row.lastMessageAt(),
                row.createdAt(),row.closedAt())).toList(),page.nextCursor(),page.hasMore());
    }

    public MessageWindowResponse history(UUID user,UUID conversation,int limit,String cursor) {
        requireLimit(limit);
        return transactions.execute(status -> {
            requireConversation(conversation,user);
            return repository.history(user,conversation,limit,MessageCursor.decode(cursor));
        });
    }

    public MessageWindowResponse history(UUID user, UUID conversation, int limit,
            String before, String after, UUID aroundMessageId) {
        requireLimit(limit);
        int modes = (before == null ? 0 : 1) + (after == null ? 0 : 1) + (aroundMessageId == null ? 0 : 1);
        if (modes > 1) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Chỉ chọn một cách tải lịch sử.");
        }
        return transactions.execute(status -> {
            requireConversation(conversation, user);
            if (aroundMessageId != null) {
                return repository.aroundMessage(user, conversation, limit, aroundMessageId);
            }
            if (after != null) {
                return repository.newerHistory(user, conversation, limit, MessageCursor.decode(after));
            }
            return repository.history(user, conversation, limit, MessageCursor.decode(before));
        });
    }

    public Map<String, Object> deleteForSelf(UUID user, UUID conversation, List<UUID> messageIds) {
        if (messageIds == null || messageIds.isEmpty() || messageIds.size() > ApiHeaders.MAX_BULK_DELETE_SIZE
                || messageIds.stream().anyMatch(Objects::isNull)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Chọn từ 1 đến 50 tin nhắn để xóa phía mình.");
        }
        Set<UUID> ids = Set.copyOf(messageIds);
        transactions.executeWithoutResult(status -> {
            requireConversation(conversation, user);
            if (!repository.messageIdsBelongTo(conversation, ids)) {
                throw new ApiException(ErrorCode.NOT_FOUND, "Một số tin không thuộc hội thoại này.");
            }
            repository.deleteForSelf(user, conversation, ids);
        });
        Map<String, Object> result = Map.of("conversationId", conversation, "messageIds", ids);
        dispatcher.sendToUser(user, SocketEventType.MESSAGE_DELETED_FOR_SELF, null, result, null);
        return result;
    }

    public Map<String, Object> clearHistory(UUID user, UUID conversation, UUID throughMessageId) {
        if (throughMessageId == null) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Thiếu tin nhắn đánh dấu phạm vi xóa.");
        }
        var through = transactions.execute(status -> {
            requireConversation(conversation, user);
            var message = repository.findMessage(throughMessageId);
            if (message == null || !conversation.equals(message.conversationId())) {
                throw new ApiException(ErrorCode.NOT_FOUND, "Phạm vi xóa lịch sử không hợp lệ.");
            }
            var boundary = new MessageCursor(message.createdAt(), message.id());
            repository.clearHistory(user, conversation, boundary);
            return boundary;
        });
        Map<String, Object> result = Map.of("conversationId", conversation, "throughMessageId", through.id(),
                "throughCreatedAt", through.time());
        dispatcher.sendToUser(user, SocketEventType.CONVERSATION_CLEARED, null, result, null);
        return result;
    }

    public CursorPage<MessageSearchHitDto> search(UUID user, UUID conversation, String query, int limit, String cursor) {
        requireLimit(limit);
        if (query == null || query.isBlank() || query.strip().length() > 200) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Nhập từ khóa từ 1 đến 200 ký tự.");
        }
        if (conversation != null) {
            repository.requireDirectPeer(conversation, user);
        }
        return repository.search(user, conversation, query.strip(), limit, MessageCursor.decode(cursor));
    }

    public MessageDto send(UUID sender,SendMessageRequest request,UUID requestId) {
        return send(sender, null, request, requestId);
    }

    public MessageDto send(UUID sender, UUID device, SendMessageRequest request, UUID requestId) {
        if (repository.isGroup(request.conversationId())) return sendGroup(sender, device, request, requestId);
        if (request.conversationId()==null || request.contentPlain()==null || request.contentPlain().isBlank()
                || request.contentPlain().length()>8000 || request.contentCipher()!=null)
            throw new ApiException(ErrorCode.VALIDATION_ERROR,"Tin nhắn riêng phải có từ 1 đến 8000 ký tự.");
        var accepted=transactions.execute(status -> {
            UUID peer=repository.requireDirectPeer(request.conversationId(),sender);
            repository.lockPair(sender,peer);
            repository.activePeer(peer,null);
            requireUnblocked(sender,peer);
            repository.lockMessage(request.messageId());
            MessageDto existing=repository.findMessage(request.messageId());
            if (existing!=null) {
                if (!sender.equals(existing.senderUserId()) || !request.conversationId().equals(existing.conversationId())
                        || !Objects.equals(request.contentPlain(),existing.contentPlain()))
                    throw new ApiException(ErrorCode.IDEMPOTENCY_CONFLICT,"ID tin nhắn đã được sử dụng.");
                return new Accepted(existing,peer,false);
            }
            MessageDto message=repository.insertMessage(sender,request);
            repository.recordSend(message,peer);
            return new Accepted(message,peer,true);
        });
        // The transaction has committed here. PostgreSQL remains authoritative if a push is lost.
        if (accepted.created()) {
            dispatcher.sendToUser(sender,SocketEventType.MESSAGE_CREATED,requestId,accepted.message(),null);
            dispatcher.sendToUser(accepted.peer(),SocketEventType.MESSAGE_CREATED,null,accepted.message(),null);
        }
        return accepted.message();
    }

    private MessageDto sendGroup(UUID sender, UUID device, SendMessageRequest request, UUID requestId) {
        UUID epoch;
        try {
            if (request.contentPlain() != null || request.contentCipher() == null) throw new IllegalArgumentException();
            byte[] cipher = java.util.Base64.getDecoder().decode(request.contentCipher());
            if (cipher.length < 17 || cipher.length > 32016) throw new IllegalArgumentException();
            epoch = GroupCrypto.epoch(request.cryptoMetadata());
        } catch (RuntimeException error) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Tin nhóm phải được mã hóa AES-GCM tại client.");
        }
        var accepted = transactions.execute(status -> {
            repository.requireGroupMember(request.conversationId(), sender);
            repository.lockMessage(request.messageId());
            var existing = repository.findMessage(request.messageId());
            if (existing != null) {
                if (!sender.equals(existing.senderUserId()) || !request.conversationId().equals(existing.conversationId())
                        || !Objects.equals(request.contentCipher(), existing.contentCipher())
                        || !Objects.equals(request.cryptoMetadata(), existing.cryptoMetadata())) {
                    throw new ApiException(ErrorCode.IDEMPOTENCY_CONFLICT, "ID tin nhắn đã được sử dụng.");
                }
                return new GroupAccepted(existing, List.of(), false);
            }
            repository.requireCurrentEpoch(request.conversationId(), sender, device, epoch);
            var message = repository.insertMessage(sender, request);
            repository.recordGroupSend(message);
            return new GroupAccepted(message, repository.groupMembers(request.conversationId()), true);
        });
        if (accepted.created()) for (UUID member : accepted.members()) {
            dispatcher.sendToUser(member, SocketEventType.MESSAGE_CREATED, member.equals(sender) ? requestId : null,
                    accepted.message(), () -> repository.isCurrentGroupMember(request.conversationId(), member));
        }
        return accepted.message();
    }

    public MessageReactionEventDto toggleReaction(UUID user, UUID conversation, UUID message, String emoji) {
        var update = transactions.execute(status -> {
            var audience = requireInteraction(conversation, user);
            var reactions = repository.toggleReaction(user, conversation, message, emoji);
            return new Update<>(audience, new MessageReactionEventDto(conversation, message, user, reactions));
        });
        publish(conversation, SocketEventType.MESSAGE_REACTED, update);
        return update.payload();
    }

    public void receipt(UUID user, UUID conversation, List<UUID> delivered, UUID readThrough) {
        boolean read = readThrough != null;
        var update = transactions.execute(status -> {
            var audience = requireInteraction(conversation, user);
            UUID boundary;
            if (read) {
                if (!repository.markRead(conversation, user, readThrough)) return null;
                boundary = readThrough;
            } else {
                boundary = repository.markDelivered(conversation, user, delivered);
                if (boundary == null) return null;
            }
            var payload = new SocketReceiptPayload(conversation, user, read ? List.of() : List.of(boundary),
                    boundary, read ? MessageDeliveryState.READ : MessageDeliveryState.DELIVERED, Instant.now());
            return new Update<>(audience, payload);
        });
        if (update != null) publish(conversation, SocketEventType.RECEIPT_UPDATED, update);
    }

    private Audience requireInteraction(UUID conversation, UUID user) {
        if (repository.isGroup(conversation)) {
            repository.requireGroupMember(conversation, user);
            return new Audience(repository.groupMembers(conversation), true);
        }
        UUID peer = repository.requireDirectPeer(conversation, user);
        repository.lockPair(user, peer);
        requireUnblocked(user, peer);
        return new Audience(List.of(user, peer), false);
    }

    private void publish(UUID conversation, SocketEventType type, Update<?> update) {
        var audience = update.audience();
        for (var member : audience.members()) {
            dispatcher.sendToUser(member, type, null, update.payload(), audience.group()
                    ? () -> repository.isCurrentGroupMember(conversation, member) : null);
        }
    }

    private record Audience(List<UUID> members, boolean group) {}
    private record Update<T>(Audience audience, T payload) {}

    private void requireConversation(UUID conversation, UUID user) {
        if (repository.isGroup(conversation)) repository.requireGroupMember(conversation, user);
        else repository.requireDirectPeer(conversation, user);
    }
    private record GroupAccepted(MessageDto message, List<UUID> members, boolean created) {}

    private void requireUnblocked(UUID user,UUID peer) {
        if (repository.isBlocked(user,peer)) throw new ApiException(ErrorCode.BLOCKED_BY_RELATIONSHIP,
                "Không thể gửi tin do quan hệ chặn giữa hai tài khoản.");
    }

    private static void requireLimit(int limit) {
        if (limit<1 || limit>50) throw new ApiException(ErrorCode.VALIDATION_ERROR,"Số tin mỗi trang phải từ 1 đến 50.");
    }

    private record Accepted(MessageDto message,UUID peer,boolean created) {}
}
