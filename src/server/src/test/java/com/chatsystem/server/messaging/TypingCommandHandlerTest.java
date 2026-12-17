package com.chatsystem.server.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.socket.*;
import com.chatsystem.server.auth.AuthenticatedSession;
import com.chatsystem.server.socket.SocketConnection;
import com.chatsystem.server.socket.SocketEventDispatcher;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

class TypingCommandHandlerTest {
    private final UUID conversation = UUID.randomUUID();
    private final UUID sender = UUID.randomUUID();
    private final UUID peer = UUID.randomUUID();
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-16T10:00:00Z"), ZoneOffset.UTC);
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final ConversationRepository repository = mock(ConversationRepository.class);
    private final SocketEventDispatcher dispatcher = mock(SocketEventDispatcher.class);
    private final TypingCommandHandler handler = new TypingCommandHandler(repository, mapper, clock);

    private void send(Object payload) {
        var session = mock(AuthenticatedSession.class);
        when(session.userId()).thenReturn(sender);
        when(session.fullName()).thenReturn("Minh Anh");
        var connection = mock(SocketConnection.class);
        when(connection.session()).thenReturn(session);
        handler.handle(connection, SocketCommand.of(SocketEventType.TYPING_UPDATE, UUID.randomUUID(),
                clock.instant(), mapper.valueToTree(payload)), dispatcher);
    }

    @Test void directOnlyRelaysToPeerWithServerIdentityAndExpiry() {
        assertThat(handler.commandType()).isEqualTo(SocketEventType.TYPING_UPDATE);
        assertThat(handler.supportsScope(SessionScope.USER_CLIENT)).isTrue();
        assertThat(handler.supportsScope(SessionScope.ADMIN_APP)).isFalse();
        when(repository.findDirectPeer(conversation, sender)).thenReturn(Optional.of(peer));
        for (boolean typing : List.of(true, false)) {
            send(new SocketTypingUpdatePayload(conversation, typing));
            var expected = new SocketTypingChangedPayload(conversation, sender, "Minh Anh", typing,
                    clock.instant().plusSeconds(typing ? 5 : 0));
            verify(dispatcher).sendToUser(peer, SocketEventType.TYPING_CHANGED, null, expected, null);
        }
        verifyNoMoreInteractions(dispatcher);
    }

    @Test void missingConversationIsSilent() {
        send(Map.of("typing", true));
        send(mapper.createObjectNode().putNull("conversationId").put("typing", true));
        verifyNoInteractions(repository, dispatcher);
    }

    @Test void notAMemberOrBlockedIsSilent() {
        var update = new SocketTypingUpdatePayload(conversation, true);
        send(update);
        when(repository.findDirectPeer(conversation, sender)).thenReturn(Optional.of(peer));
        when(repository.isBlocked(sender, peer)).thenReturn(true);
        send(update);
        when(repository.isGroup(conversation)).thenReturn(true);
        send(update);
        verify(repository, never()).groupMembers(any());
        verifyNoInteractions(dispatcher);
    }

    @Test void groupSkipsSenderAndRechecksEachRecipient() {
        UUID third = UUID.randomUUID();
        when(repository.isGroup(conversation)).thenReturn(true);
        when(repository.isCurrentGroupMember(conversation, sender)).thenReturn(true);
        when(repository.groupMembers(conversation)).thenReturn(List.of(sender, peer, third));
        send(new SocketTypingUpdatePayload(conversation, true));
        var expected = new SocketTypingChangedPayload(conversation, sender, "Minh Anh", true, clock.instant().plusSeconds(5));
        when(repository.isCurrentGroupMember(conversation, peer)).thenReturn(true);
        for (var member : List.of(peer, third)) {
            var check = ArgumentCaptor.forClass(BooleanSupplier.class);
            verify(dispatcher).sendToUser(eq(member), eq(SocketEventType.TYPING_CHANGED), isNull(), eq(expected), check.capture());
            assertThat(check.getValue().getAsBoolean()).isEqualTo(member.equals(peer));
        }
        verifyNoMoreInteractions(dispatcher);
    }
}
