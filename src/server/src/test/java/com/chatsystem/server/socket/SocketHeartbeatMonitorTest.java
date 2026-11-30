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
import com.chatsystem.server.auth.AuthenticatedSession;
import com.chatsystem.server.config.ChatServerProperties;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class SocketHeartbeatMonitorTest {
    @Test
    void closesOnlyConnectionsIdleBeyondHeartbeatTimeout() throws Exception {
        Instant now = Instant.parse("2026-11-28T08:00:00Z");
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        SocketSessionRegistry registry = new SocketSessionRegistry(JsonMapper.builder().build(), clock);
        ChatServerProperties props = new ChatServerProperties(
                new ChatServerProperties.SocketProperties("127.0.0.1", 0, 10, 25, 60, 10, 50),
                null,
                null
        );
        SocketHeartbeatMonitor monitor = new SocketHeartbeatMonitor(registry, props, clock);

        SocketTransport staleSocket = mockSocket("sock-stale");
        SocketConnection stale = registry.register(staleSocket, session());
        stale.touch(now.minusSeconds(61));

        SocketTransport freshSocket = mockSocket("sock-fresh");
        SocketConnection fresh = registry.register(freshSocket, session());
        fresh.touch(now.minusSeconds(10));

        monitor.sweepIdleConnections();

        verify(staleSocket).sendFrame(argThat((String msg) ->
                msg.contains("system.close") && msg.contains(String.valueOf(SocketCloseCode.HEARTBEAT_TIMEOUT.code()))
        ));
        verify(staleSocket).close();
        verify(freshSocket, never()).close();
        assertThat(stale.lastActivityAt()).isBefore(fresh.lastActivityAt());
    }

    private static SocketTransport mockSocket(String id) {
        SocketTransport socket = mock(SocketTransport.class);
        when(socket.id()).thenReturn(id);
        when(socket.isOpen()).thenReturn(true);
        return socket;
    }

    private static AuthenticatedSession session() {
        return new AuthenticatedSession(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "tester",
                "Tester",
                "tester@example.test",
                UserRole.USER,
                AccountStatus.ACTIVE,
                true,
                SessionScope.USER_CLIENT,
                Instant.parse("2026-11-28T07:00:00Z"),
                null,
                null
        );
    }
}
