package com.chatsystem.server.messaging;

import com.chatsystem.common.api.*;
import com.chatsystem.common.domain.PresenceStatus;
import com.chatsystem.common.dto.messaging.*;
import com.chatsystem.common.socket.SocketEventType;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.socket.PresenceService;
import com.chatsystem.server.socket.SocketEventDispatcher;
import java.util.Objects;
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
                row.title(),row.peerUserId(),presence.isOnline(row.peerUserId()) ? PresenceStatus.ONLINE : PresenceStatus.OFFLINE,
                row.encrypted(),row.unreadCount(),row.memberCount(),row.lastMessagePreview(),row.lastMessageAt(),
                row.createdAt(),row.closedAt())).toList(),page.nextCursor(),page.hasMore());
    }

    public MessageWindowResponse history(UUID user,UUID conversation,int limit,String cursor) {
        requireLimit(limit);
        repository.requireDirectPeer(conversation,user);
        return repository.history(user,conversation,limit,MessageCursor.decode(cursor));
    }

    public MessageDto send(UUID sender,SendMessageRequest request,UUID requestId) {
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

    private void requireUnblocked(UUID user,UUID peer) {
        if (repository.isBlocked(user,peer)) throw new ApiException(ErrorCode.BLOCKED_BY_RELATIONSHIP,
                "Không thể gửi tin do quan hệ chặn giữa hai tài khoản.");
    }

    private static void requireLimit(int limit) {
        if (limit<1 || limit>50) throw new ApiException(ErrorCode.VALIDATION_ERROR,"Số tin mỗi trang phải từ 1 đến 50.");
    }

    private record Accepted(MessageDto message,UUID peer,boolean created) {}
}
