package com.chatsystem.server.socket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.domain.UserRole;
import com.chatsystem.common.socket.SocketCloseCode;
import com.chatsystem.common.socket.SocketEventType;
import com.chatsystem.server.auth.AuthenticatedSession;
import com.chatsystem.server.auth.SessionAuthenticator;
import com.chatsystem.server.config.ChatServerProperties;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class SocketEventDispatcherTest {
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-28T07:00:00Z"), ZoneOffset.UTC);
    private final ObjectMapper objectMapper = JsonMapper.builder().build();

    @Test
    void doesNotLogOrSendSequencedEventWhenPermissionCheckFails() throws Exception {
        UUID userId = UUID.randomUUID();
        SessionAuthenticator authenticator = mock(SessionAuthenticator.class);
        SocketSessionRegistry registry = new SocketSessionRegistry(objectMapper, clock);
        UserEventLog eventLog = new UserEventLog(defaultProps(), clock);
        SocketEventDispatcher dispatcher = new SocketEventDispatcher(registry, authenticator, eventLog, objectMapper, clock);

        SocketTransport socket = mock(SocketTransport.class);
        when(socket.id()).thenReturn("sock-denied");
        when(socket.isOpen()).thenReturn(true);
        AuthenticatedSession session = session(userId);
        when(authenticator.isSessionStillActive(session.sessionId())).thenReturn(true);
        registry.register(socket, session);

        Optional<?> sent = dispatcher.sendToUser(
                userId,
                SocketEventType.MESSAGE_CREATED,
                null,
                Map.of("body", "secret"),
                () -> false
        );

        assertThat(sent).isEmpty();
        assertThat(eventLog.latestSeq(userId)).isZero();
        verify(socket, never()).sendFrame(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void revokesAndClosesInactiveSessionDuringUserFanOut() throws Exception {
        UUID userId = UUID.randomUUID();
        SessionAuthenticator authenticator = mock(SessionAuthenticator.class);
        SocketSessionRegistry registry = new SocketSessionRegistry(objectMapper, clock);
        UserEventLog eventLog = new UserEventLog(defaultProps(), clock);
        SocketEventDispatcher dispatcher = new SocketEventDispatcher(registry, authenticator, eventLog, objectMapper, clock);

        SocketTransport socket = mock(SocketTransport.class);
        when(socket.id()).thenReturn("sock-stale");
        when(socket.isOpen()).thenReturn(true);
        AuthenticatedSession session = session(userId);
        when(authenticator.isSessionStillActive(session.sessionId())).thenReturn(false);
        registry.register(socket, session);

        dispatcher.sendToUser(
                userId,
                SocketEventType.MESSAGE_CREATED,
                null,
                Map.of("body", "hello"),
                () -> true
        );

        verify(socket).sendFrame(argThat((String msg) -> msg.contains("session.revoked")));
        verify(socket).sendFrame(argThat((String msg) ->
                msg.contains("system.close") && msg.contains(String.valueOf(SocketCloseCode.SESSION_REVOKED.code()))
        ));
        verify(socket, never()).sendFrame(argThat((String msg) -> msg.contains("message.created")));
        verify(socket).close();
    }

    private static ChatServerProperties defaultProps() {
        return new ChatServerProperties(
                new ChatServerProperties.SocketProperties("127.0.0.1", 0, 10, 25, 60, 10, 50),
                null,
                null
        );
    }

    private static AuthenticatedSession session(UUID userId) {
        return new AuthenticatedSession(
                UUID.randomUUID(),
                userId,
                "alice",
                "Alice",
                "alice@example.test",
                UserRole.USER,
                AccountStatus.ACTIVE,
                true,
                SessionScope.USER_CLIENT,
                Instant.parse("2026-11-28T06:00:00Z"),
                null,
                null
        );
    }
}
