package com.chatsystem.server.messaging;

import static com.chatsystem.common.domain.MessageDeliveryState.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.dto.messaging.MessageReactionDto;
import com.chatsystem.common.dto.messaging.SendMessageRequest;
import com.chatsystem.common.socket.SocketEventType;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.socket.PresenceService;
import com.chatsystem.server.socket.SocketEventDispatcher;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

class MessageInteractionTest {
    private final ConversationRepository repository = mock(ConversationRepository.class);
    private final SocketEventDispatcher dispatcher = mock(SocketEventDispatcher.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final UUID sender = UUID.randomUUID();
    private final UUID peer = UUID.randomUUID();
    private final UUID conversation = UUID.randomUUID();
    private final ConversationService service = new ConversationService(repository, transactions,
            dispatcher, mock(PresenceService.class));

    MessageInteractionTest() {
        when(transactions.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(repository.requireDirectPeer(conversation, sender)).thenReturn(peer);
    }

    @Test
    void blockedCommandsDoNotWriteOrPublish() {
        when(repository.isBlocked(sender, peer)).thenReturn(true);
        UUID message = UUID.randomUUID();
        assertThatThrownBy(() -> service.receipt(sender, conversation, List.of(), message))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.toggleReaction(sender, conversation, message, "👍"))
                .isInstanceOf(ApiException.class);
        verify(repository, never()).markRead(any(), any(), any());
        verify(repository, never()).toggleReaction(any(), any(), any(), any());
        verifyNoInteractions(dispatcher);
    }

    @Test
    void onlyAdvancingReceiptsArePublishedAfterCommit() {
        UUID message = UUID.randomUUID();
        when(repository.markRead(conversation, peer, message)).thenReturn(true, false);
        when(repository.requireDirectPeer(conversation, peer)).thenReturn(sender);
        service.receipt(peer, conversation, List.of(), message);
        service.receipt(peer, conversation, List.of(), message);
        var order = inOrder(transactions, dispatcher);
        order.verify(transactions).commit(any());
        order.verify(dispatcher, times(2)).sendToUser(any(), eq(SocketEventType.RECEIPT_UPDATED),
                isNull(), any(), any());
        verify(dispatcher, times(2)).sendToUser(any(), any(), any(), any(), any());
    }

    @Test
    void broadcastsTheFullSnapshotIncludingRemovalOnlyAfterCommit() {
        UUID message = UUID.randomUUID();
        when(repository.toggleReaction(sender, conversation, message, "👍"))
                .thenReturn(Map.of(sender, "👍")).thenReturn(Map.of());
        var added = service.toggleReaction(sender, conversation, message, "👍");
        var removed = service.toggleReaction(sender, conversation, message, "👍");
        assertThat(added.forViewer(peer)).containsExactly(new MessageReactionDto("👍", 1, false));
        assertThat(removed.reactions()).isEmpty();
        var order = inOrder(transactions, dispatcher);
        for (var snapshot : List.of(added, removed)) {
            order.verify(transactions).commit(any());
            order.verify(dispatcher).sendToUser(eq(sender), eq(SocketEventType.MESSAGE_REACTED),
                    isNull(), eq(snapshot), isNull());
            order.verify(dispatcher).sendToUser(eq(peer), eq(SocketEventType.MESSAGE_REACTED),
                    isNull(), eq(snapshot), isNull());
        }
    }

    @EnabledIfSystemProperty(named = "chatsystem.dbTests", matches = "true")
    @Test
    void persistsMonotonicReceiptsAndViewerSpecificReactions() {
        var source = new DriverManagerDataSource(System.getProperty("chatsystem.test.db-url"),
                System.getProperty("chatsystem.test.db-user", "chatsystem_test"),
                System.getProperty("chatsystem.test.db-password", ""));
        var jdbc = new JdbcTemplate(source);
        var repository = new ConversationRepository(jdbc);
        var service = new ConversationService(repository, new DataSourceTransactionManager(source),
                mock(SocketEventDispatcher.class), mock(PresenceService.class));
        UUID a = createUser(jdbc), b = createUser(jdbc);
        UUID chat = service.openDirect(a, b, null);
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        service.send(a, new SendMessageRequest(first, chat, "first", null, null), UUID.randomUUID());
        service.send(a, new SendMessageRequest(second, chat, "second", null, null), UUID.randomUUID());
        assertThat(service.list(b, 50, null).items().getFirst().unreadCount()).isEqualTo(2);
        assertThat(service.list(a, 50, null).items().getFirst().unreadCount()).isZero();
        assertThat(repository.findMessage(first, a).state()).isEqualTo(STORED);
        repository.markDelivered(chat, a, List.of(first));
        assertThat(repository.findMessage(first, a).state()).isEqualTo(STORED);
        repository.markDelivered(chat, b, List.of(second, first));
        assertThat(repository.findMessage(first, a).state()).isEqualTo(DELIVERED);
        repository.markRead(chat, b, first);
        assertThat(service.list(b, 50, null).items().getFirst().unreadCount()).isOne();
        assertThat(repository.findMessage(second, a).state()).isEqualTo(DELIVERED);
        repository.markRead(chat, b, second);
        repository.markRead(chat, b, first);
        repository.markDelivered(chat, b, List.of(first));
        assertThat(service.list(b, 50, null).items().getFirst().unreadCount()).isZero();
        assertThat(service.history(a, chat, 50, null).items()).allMatch(message -> message.state() == READ);

        service.toggleReaction(a, chat, first, "👍");
        service.toggleReaction(b, chat, first, "❤️");
        service.toggleReaction(b, chat, first, "👍");
        var anchor = service.history(b, chat, 50, null, null, first).items().getFirst();
        assertThat(anchor.reactions()).containsExactly(new MessageReactionDto("👍", 2, true));
        service.toggleReaction(b, chat, first, "👍");
        assertThat(service.history(b, chat, 50, null).items().getFirst().reactions())
                .containsExactly(new MessageReactionDto("👍", 1, false));
        assertThat(service.toggleReaction(a, chat, first, " ").reactions()).isEmpty();
        service.toggleReaction(a, chat, first, "😂");
        service.deleteForSelf(b, chat, List.of(second));
        assertThatThrownBy(() -> service.toggleReaction(b, chat, second, "😂")).isInstanceOf(ApiException.class);
        jdbc.update("UPDATE messages SET recalled_at=now(), content_plain=NULL WHERE id=?", first);
        assertThatThrownBy(() -> service.toggleReaction(a, chat, first, "😂")).isInstanceOf(ApiException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM message_reactions WHERE message_id=?",
                Integer.class, first)).isZero();
        jdbc.update("INSERT INTO blocks(blocker_id,blocked_id) VALUES (?,?)", b, a);
        assertThatThrownBy(() -> service.toggleReaction(a, chat, second, "👍"))
                .isInstanceOfSatisfying(ApiException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.BLOCKED_BY_RELATIONSHIP));
    }

    private UUID createUser(JdbcTemplate jdbc) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users(id,username,email,full_name,password_hash,email_verified_at)
                VALUES (?,?,?,?,?,CURRENT_TIMESTAMP)
                """, id, "test_" + id.toString().substring(0, 20), id + "@example.test", "Chat test", "unused-test-hash");
        return id;
    }
}
