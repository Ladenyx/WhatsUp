package com.chatsystem.server.messaging;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.MessageDeliveryState;
import com.chatsystem.common.dto.messaging.MessageDto;
import com.chatsystem.common.dto.messaging.SendMessageRequest;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.socket.PresenceService;
import com.chatsystem.server.socket.SocketEventDispatcher;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

class ConversationServiceTest {
    private final ConversationRepository repository = mock(ConversationRepository.class);
    private final SocketEventDispatcher dispatcher = mock(SocketEventDispatcher.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final UUID sender = UUID.randomUUID();
    private final UUID peer = UUID.randomUUID();
    private final UUID conversation = UUID.randomUUID();
    private ConversationService service;

    @BeforeEach
    void setup() {
        when(transactions.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(repository.requireDirectPeer(conversation, sender)).thenReturn(peer);
        service = new ConversationService(repository, transactions, dispatcher, mock(PresenceService.class));
    }

    @Test
    void commitsMessageAndStatisticsBeforePublishingAndDoesNotDuplicateRetries() {
        UUID id = UUID.randomUUID();
        var request = new SendMessageRequest(id, conversation, "hello", null, null);
        var message = new MessageDto(id, conversation, sender, Instant.now(), "hello", null, null,
                null, MessageDeliveryState.STORED);
        when(repository.findMessage(id)).thenReturn(null, message);
        when(repository.insertMessage(sender, request)).thenReturn(message);

        service.send(sender, request, UUID.randomUUID());
        service.send(sender, request, UUID.randomUUID());

        verify(repository, times(1)).insertMessage(sender, request);
        verify(repository, times(1)).recordSend(message, peer);
        var order = inOrder(transactions, dispatcher);
        order.verify(transactions).commit(any());
        order.verify(dispatcher).sendToUser(eq(sender), any(), any(), eq(message), any());
        order.verify(dispatcher).sendToUser(eq(peer), any(), any(), eq(message), any());
    }

    @Test
    void rejectsBlockedSendAndRollsBackWithoutPublishing() {
        when(repository.isBlocked(sender, peer)).thenReturn(true);
        assertThatThrownBy(() -> service.send(sender,
                new SendMessageRequest(UUID.randomUUID(), conversation, "hello", null, null), UUID.randomUUID()))
                .isInstanceOfSatisfying(ApiException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.BLOCKED_BY_RELATIONSHIP));
        verify(transactions).rollback(any());
        verify(repository, never()).insertMessage(any(), any());
        verifyNoInteractions(dispatcher);
    }

    @Test
    void rejectsReusingMessageIdWithDifferentPayload() {
        UUID id = UUID.randomUUID();
        when(repository.findMessage(id)).thenReturn(new MessageDto(id, conversation, sender, Instant.now(),
                "original", null, null, null, MessageDeliveryState.STORED));
        assertThatThrownBy(() -> service.send(sender,
                new SendMessageRequest(id, conversation, "changed", null, null), UUID.randomUUID()))
                .isInstanceOfSatisfying(ApiException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.IDEMPOTENCY_CONFLICT));
        verifyNoInteractions(dispatcher);
    }
}
