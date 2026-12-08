package com.chatsystem.server.socket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.chatsystem.common.api.ApiError;
import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.domain.UserRole;
import com.chatsystem.common.socket.SessionRevocationReason;
import com.chatsystem.common.socket.SocketAuthPayload;
import com.chatsystem.common.socket.SocketCloseCode;
import com.chatsystem.common.socket.SocketClosePayload;
import com.chatsystem.common.socket.SocketCommand;
import com.chatsystem.common.socket.SocketEvent;
import com.chatsystem.common.socket.SocketEventType;
import com.chatsystem.common.socket.SocketFrameCodec;
import com.chatsystem.common.socket.SocketSyncResumePayload;
import com.chatsystem.server.auth.AuthenticatedSession;
import com.chatsystem.server.auth.SessionRepository;
import com.chatsystem.server.auth.SessionRevocationService;
import com.chatsystem.server.auth.SessionTokenHasher;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"chatsystem.socket.port=0", "chatsystem.socket.presence-offline-grace-sec=0"}
)
class SocketFoundationTest {
    private static final TypeReference<SocketEvent<JsonNode>> EVENT_TYPE = new TypeReference<>() {
    };

    @Autowired
    private ChatSocketServer chatSocketServer;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserEventLog userEventLog;

    @Autowired
    private SessionRevocationService revocationService;

    @MockitoBean
    private DataSource dataSource;

    @MockitoBean
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private SessionRepository sessionRepository;

    @MockitoBean
    private PresenceRepository presenceRepository;

    @Test
    void rejectsInvalidTokenAndNonAuthInitialFrame() throws Exception {
        try (TestClient client = TestClient.connect(chatSocketServer.boundPort(), objectMapper)) {
            client.send(SocketCommand.of(
                    SocketEventType.SYSTEM_AUTH,
                    UUID.randomUUID(),
                    Instant.now(),
                    new SocketAuthPayload("invalid-token", null)
            ));
            SocketEvent<JsonNode> errorEvent = client.readEvent();
            assertThat(errorEvent.eventType()).isEqualTo(SocketEventType.SYSTEM_ERROR);
            ApiError apiError = objectMapper.treeToValue(errorEvent.payload(), ApiError.class);
            assertThat(apiError.code()).isEqualTo(ErrorCode.UNAUTHORIZED);

            SocketEvent<JsonNode> closeEvent = client.readEvent();
            assertThat(closeEvent.eventType()).isEqualTo(SocketEventType.SYSTEM_CLOSE);
            SocketClosePayload closePayload = objectMapper.treeToValue(closeEvent.payload(), SocketClosePayload.class);
            assertThat(closePayload.code()).isEqualTo(SocketCloseCode.UNAUTHORIZED.code());
            assertThat(client.readRaw()).isNull();
        }

        try (TestClient client = TestClient.connect(chatSocketServer.boundPort(), objectMapper)) {
            client.send(SocketCommand.of(SocketEventType.SYSTEM_PING, UUID.randomUUID(), Instant.now(), Map.of()));
            SocketEvent<JsonNode> errorEvent = client.readEvent();
            assertThat(errorEvent.eventType()).isEqualTo(SocketEventType.SYSTEM_ERROR);
            SocketEvent<JsonNode> closeEvent = client.readEvent();
            assertThat(closeEvent.eventType()).isEqualTo(SocketEventType.SYSTEM_CLOSE);
            assertThat(objectMapper.treeToValue(closeEvent.payload(), SocketClosePayload.class).code())
                    .isEqualTo(SocketCloseCode.UNAUTHORIZED.code());
            assertThat(client.readRaw()).isNull();
        }
    }

    @Test
    void rejectsAnUnverifiedAccountBeforeOpeningTheSocketSession() throws Exception {
        String token = "unverified-socket-token";
        var session = new AuthenticatedSession(UUID.randomUUID(), UUID.randomUUID(), "unverified", "Test User",
                "test@example.test", UserRole.USER, AccountStatus.ACTIVE, false,
                SessionScope.USER_CLIENT, Instant.now(), null, null);
        when(sessionRepository.findByTokenHash(SessionTokenHasher.sha256Hex(token))).thenReturn(Optional.of(session));
        try (TestClient client = TestClient.connect(chatSocketServer.boundPort(), objectMapper)) {
            client.send(SocketCommand.of(SocketEventType.SYSTEM_AUTH, UUID.randomUUID(), Instant.now(),
                    new SocketAuthPayload(token, null)));
            SocketEvent<JsonNode> event = client.readEvent();
            assertThat(event.eventType()).isEqualTo(SocketEventType.SYSTEM_ERROR);
            assertThat(objectMapper.treeToValue(event.payload(), ApiError.class).code())
                    .isEqualTo(ErrorCode.EMAIL_NOT_VERIFIED);
            assertThat(client.readEvent().eventType()).isEqualTo(SocketEventType.SYSTEM_CLOSE);
            assertThat(client.readRaw()).isNull();
        }
    }

    @Test
    void connectsHandlesPingSyncErrorAndSessionRevocation() throws Exception {
        String userToken = "socket-user-token";
        AuthenticatedSession userSession = new AuthenticatedSession(
                UUID.randomUUID(), UUID.randomUUID(), "alice", "Alice",
                "alice@example.test", UserRole.USER, AccountStatus.ACTIVE,
                true, SessionScope.USER_CLIENT, Instant.now(), null, null
        );
        when(sessionRepository.findByTokenHash(SessionTokenHasher.sha256Hex(userToken)))
                .thenReturn(Optional.of(userSession));
        when(sessionRepository.findBySessionId(userSession.sessionId()))
                .thenReturn(Optional.of(userSession));
        when(presenceRepository.findEligibleContactIds(userSession.userId())).thenReturn(List.of());
        userEventLog.append(userSession.userId(), SocketEventType.MESSAGE_CREATED, null, Map.of("hello", "world"));

        try (TestClient userClient = TestClient.connect(chatSocketServer.boundPort(), objectMapper)) {
            UUID authReq = UUID.randomUUID();
            userClient.send(SocketCommand.of(
                    SocketEventType.SYSTEM_AUTH,
                    authReq,
                    Instant.now(),
                    new SocketAuthPayload(userToken, null)
            ));

            SocketEvent<JsonNode> connected = userClient.readEvent();
            assertThat(connected.eventType()).isEqualTo(SocketEventType.SYSTEM_CONNECTED);
            assertThat(connected.requestId()).isEqualTo(authReq);
            assertThat(connected.payload().get("latestSeq").asLong()).isEqualTo(1L);
            assertThat(connected.payload().get("heartbeatIntervalSec").asInt()).isEqualTo(25);

            SocketEvent<JsonNode> snapshot = userClient.readEvent();
            assertThat(snapshot.eventType()).isEqualTo(SocketEventType.PRESENCE_SNAPSHOT);
            assertThat(snapshot.payload().get("onlineUserIds")).isEmpty();

            UUID pingReq = UUID.randomUUID();
            userClient.send(SocketCommand.of(SocketEventType.SYSTEM_PING, pingReq, Instant.now(), Map.of()));
            SocketEvent<JsonNode> pong = userClient.readEvent();
            assertThat(pong.eventType()).isEqualTo(SocketEventType.SYSTEM_PONG);
            assertThat(pong.requestId()).isEqualTo(pingReq);

            UUID syncReq = UUID.randomUUID();
            userClient.send(SocketCommand.of(
                    SocketEventType.SYNC_RESUME,
                    syncReq,
                    Instant.now(),
                    new SocketSyncResumePayload(0L, 50)
            ));
            SocketEvent<JsonNode> batch = userClient.readEvent();
            assertThat(batch.eventType()).isEqualTo(SocketEventType.SYNC_BATCH);
            assertThat(batch.requestId()).isEqualTo(syncReq);
            assertThat(batch.payload().get("events")).hasSize(1);

            UUID invalidReq = UUID.randomUUID();
            userClient.send(SocketCommand.of(SocketEventType.MESSAGE_SEND, invalidReq, Instant.now(), Map.of("msg", "hi")));
            SocketEvent<JsonNode> sysErr = userClient.readEvent();
            assertThat(sysErr.eventType()).isEqualTo(SocketEventType.SYSTEM_ERROR);
            assertThat(sysErr.requestId()).isEqualTo(invalidReq);
            ApiError apiError = objectMapper.treeToValue(sysErr.payload(), ApiError.class);
            assertThat(apiError.code()).isEqualTo(ErrorCode.VALIDATION_ERROR);
        }

        // Verify live Admin session revocation pushes session.revoked + system.close (4004)
        String adminToken = "socket-admin-token";
        AuthenticatedSession adminSession = new AuthenticatedSession(
                UUID.randomUUID(), UUID.randomUUID(), "sysadmin", "Admin",
                "admin@example.test", UserRole.ADMIN, AccountStatus.ACTIVE,
                true, SessionScope.ADMIN_APP, Instant.now(), null, null
        );
        when(sessionRepository.findByTokenHash(SessionTokenHasher.sha256Hex(adminToken)))
                .thenReturn(Optional.of(adminSession));
        when(sessionRepository.findBySessionId(adminSession.sessionId()))
                .thenReturn(Optional.of(adminSession));
        when(sessionRepository.revokeActiveAdminSessions(eq(adminSession.userId()), any(), eq(null)))
                .thenReturn(List.of(adminSession.sessionId()));

        try (TestClient adminClient = TestClient.connect(chatSocketServer.boundPort(), objectMapper)) {
            adminClient.send(SocketCommand.of(
                    SocketEventType.SYSTEM_AUTH,
                    UUID.randomUUID(),
                    Instant.now(),
                    new SocketAuthPayload(adminToken, null)
            ));
            assertThat(adminClient.readEvent().eventType()).isEqualTo(SocketEventType.SYSTEM_CONNECTED);

            revocationService.revokeActiveAdminSessions(
                    adminSession.userId(),
                    SessionRevocationReason.ADMIN_NEW_LOGIN,
                    "Phiên Admin đã đăng nhập ở thiết bị khác.",
                    null
            );

            SocketEvent<JsonNode> revoked = adminClient.readEvent();
            assertThat(revoked.eventType()).isEqualTo(SocketEventType.SESSION_REVOKED);
            assertThat(revoked.payload().get("reason").asString()).isEqualTo("ADMIN_NEW_LOGIN");

            SocketEvent<JsonNode> close = adminClient.readEvent();
            assertThat(close.eventType()).isEqualTo(SocketEventType.SYSTEM_CLOSE);
            assertThat(objectMapper.treeToValue(close.payload(), SocketClosePayload.class).code())
                    .isEqualTo(SocketCloseCode.ADMIN_SESSION_REPLACED.code());
            assertThat(adminClient.readRaw()).isNull();
        }
    }

    private static final class TestClient implements AutoCloseable {
        private final Socket socket;
        private final DataInputStream in;
        private final DataOutputStream out;
        private final ObjectMapper objectMapper;

        private TestClient(Socket socket, ObjectMapper objectMapper) throws Exception {
            this.socket = socket;
            this.in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            this.out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            this.objectMapper = objectMapper;
        }

        private static TestClient connect(int port, ObjectMapper objectMapper) throws Exception {
            Socket socket = new Socket();
            socket.connect(new InetSocketAddress("127.0.0.1", port), 3_000);
            socket.setSoTimeout(5_000);
            return new TestClient(socket, objectMapper);
        }

        private void send(SocketCommand<?> command) throws Exception {
            SocketFrameCodec.writeFrame(out, objectMapper.writeValueAsString(command));
        }

        private String readRaw() throws Exception {
            return SocketFrameCodec.readFrame(in);
        }

        private SocketEvent<JsonNode> readEvent() throws Exception {
            String frame = readRaw();
            assertThat(frame).isNotNull();
            return objectMapper.readValue(frame, EVENT_TYPE);
        }

        @Override
        public void close() throws Exception {
            socket.close();
        }
    }
}
