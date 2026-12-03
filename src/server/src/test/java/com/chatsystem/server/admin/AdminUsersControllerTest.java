package com.chatsystem.server.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.chatsystem.common.api.ApiError;
import com.chatsystem.common.api.ApiHeaders;
import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.domain.Gender;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.domain.UserRole;
import com.chatsystem.common.dto.admin.AdminCreateUserRequest;
import com.chatsystem.common.dto.admin.AdminCreateUserResponse;
import com.chatsystem.common.dto.admin.AdminLoginHistoryItemDto;
import com.chatsystem.common.dto.admin.AdminResetPasswordRequest;
import com.chatsystem.common.dto.admin.AdminUpdateUserRequest;
import com.chatsystem.common.dto.admin.AdminUserDetailDto;
import com.chatsystem.common.dto.admin.AdminUserFriendDto;
import com.chatsystem.common.dto.admin.AdminUserListItemDto;
import com.chatsystem.common.dto.auth.LoginRequest;
import com.chatsystem.common.dto.auth.LoginResponse;
import com.chatsystem.common.socket.SocketAuthPayload;
import com.chatsystem.common.socket.SocketCloseCode;
import com.chatsystem.common.socket.SocketClosePayload;
import com.chatsystem.common.socket.SocketCommand;
import com.chatsystem.common.socket.SocketEvent;
import com.chatsystem.common.socket.SocketEventType;
import com.chatsystem.common.socket.SocketFrameCodec;
import com.chatsystem.server.auth.AuthAccountRecord;
import com.chatsystem.server.auth.AuthAccountRepository;
import com.chatsystem.server.auth.AuthenticatedSession;
import com.chatsystem.server.auth.PasswordHasher;
import com.chatsystem.server.auth.SessionRepository;
import com.chatsystem.server.auth.SessionTokenHasher;
import com.chatsystem.server.mail.EmailDeliveryResult;
import com.chatsystem.server.mail.EmailSender;
import com.chatsystem.server.socket.ChatSocketServer;
import com.chatsystem.server.socket.PresenceRepository;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"chatsystem.socket.port=0"}
)
class AdminUsersControllerTest {
    private static final TypeReference<SocketEvent<JsonNode>> SOCKET_EVENT_TYPE = new TypeReference<>() {};

    @LocalServerPort
    private int port;

    @Autowired
    private ChatSocketServer chatSocketServer;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PasswordHasher passwordHasher;

    @MockitoBean
    private DataSource dataSource;

    @MockitoBean
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private PlatformTransactionManager transactionManager;

    @MockitoBean
    private SessionRepository sessionRepository;

    @MockitoBean
    private PresenceRepository presenceRepository;

    @MockitoBean
    private AuthAccountRepository authAccountRepository;

    @MockitoBean
    private AdminUserRepository adminUserRepository;

    @MockitoBean
    private AdminLoginLogRepository adminLoginLogRepository;

    @MockitoBean
    private EmailSender emailSender;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void loginAndAdminUsersEndpointEnforceScopeAndReturnOffsetPage() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        when(authAccountRepository.findByUsernameIgnoreCase("sysadmin")).thenReturn(Optional.of(
                new AuthAccountRecord(
                        adminId, "sysadmin", "Quản Trị Hệ Thống", "sysadmin@whatsup.local",
                        UserRole.ADMIN, AccountStatus.ACTIVE, passwordHasher.hash("Admin@123"), true
                )
        ));
        when(authAccountRepository.insertSession(any(), any(), any(), any())).thenReturn(sessionId);

        String loginJson = objectMapper.writeValueAsString(
                new LoginRequest("sysadmin", "Admin@123", SessionScope.ADMIN_APP, null)
        );
        HttpResponse<String> loginRes = http.send(
                HttpRequest.newBuilder(uri("/api/v1/auth/login"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(loginJson))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(loginRes.statusCode()).isEqualTo(200);
        LoginResponse login = objectMapper.readValue(loginRes.body(), LoginResponse.class);
        assertThat(login.sessionToken()).isNotBlank();

        String adminToken = stubAdminSession(adminId, sessionId);
        OffsetPage<AdminUserListItemDto> expectedPage = OffsetPage.of(
                List.of(new AdminUserListItemDto(
                        UUID.randomUUID(), "user01", "Nguyễn Minh An",
                        UserRole.USER, AccountStatus.ACTIVE, Instant.parse("2026-11-20T03:00:00Z")
                )),
                0,
                25,
                1
        );
        when(adminUserRepository.findUsers(any())).thenReturn(expectedPage);

        HttpResponse<String> ok = http.send(
                HttpRequest.newBuilder(uri("/api/v1/admin/users?name=An&status=ACTIVE&sortBy=fullName&sortDir=ASC&page=0&size=25"))
                        .header(ApiHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(ok.statusCode()).isEqualTo(200);
        OffsetPage<AdminUserListItemDto> actual = objectMapper.readValue(
                ok.body(),
                new TypeReference<OffsetPage<AdminUserListItemDto>>() {}
        );
        assertThat(actual).isEqualTo(expectedPage);

        HttpResponse<String> invalid = http.send(
                HttpRequest.newBuilder(uri("/api/v1/admin/users?status=BOGUS"))
                        .header(ApiHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(invalid.statusCode()).isEqualTo(400);
        assertThat(objectMapper.readValue(invalid.body(), ApiError.class).code()).isEqualTo(ErrorCode.VALIDATION_ERROR);

        String userToken = "user-token-a01";
        when(sessionRepository.findByTokenHash(SessionTokenHasher.sha256Hex(userToken))).thenReturn(Optional.of(
                new AuthenticatedSession(
                        UUID.randomUUID(), UUID.randomUUID(), "user01", "Minh An", "a@b.local",
                        UserRole.USER, AccountStatus.ACTIVE, true, SessionScope.USER_CLIENT,
                        Instant.parse("2026-11-28T05:00:00Z"), null, null
                )
        ));
        HttpResponse<String> forbidden = http.send(
                HttpRequest.newBuilder(uri("/api/v1/admin/users"))
                        .header(ApiHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(forbidden.statusCode()).isEqualTo(403);
        assertThat(objectMapper.readValue(forbidden.body(), ApiError.class).code())
                .isEqualTo(ErrorCode.SESSION_SCOPE_MISMATCH);

        HttpResponse<String> emptyLogin = http.send(
                HttpRequest.newBuilder(uri("/api/v1/auth/login"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(emptyLogin.statusCode()).isEqualTo(400);
        assertThat(objectMapper.readValue(emptyLogin.body(), ApiError.class).code())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void lifecycleHistoryFriendsAndGlobalLoginLogsEndpointsWorkWithAdminScope() throws Exception {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        String adminToken = stubAdminSession(UUID.randomUUID(), UUID.randomUUID());

        UUID targetId = UUID.randomUUID();
        Instant createdAt = Instant.parse("2026-11-01T00:00:00Z");
        AdminUserDetailDto activeDetail = new AdminUserDetailDto(
                targetId, "user02_test", "Trần Bảo Châu", "chau@whatsup.local", "Đà Nẵng",
                LocalDate.of(2001, 4, 15), Gender.FEMALE, UserRole.USER, AccountStatus.ACTIVE,
                null, true, createdAt, null, null, 1
        );
        AdminUserDetailDto lockedDetail = new AdminUserDetailDto(
                targetId, "user02_test", "Trần Bảo Châu", "chau@whatsup.local", "Đà Nẵng",
                LocalDate.of(2001, 4, 15), Gender.FEMALE, UserRole.USER, AccountStatus.LOCKED,
                null, true, createdAt, null, null, 1
        );
        Instant deletedAt = Instant.parse("2026-11-28T01:00:00Z");
        AdminUserDetailDto deletedDetail = new AdminUserDetailDto(
                targetId, "user02_test", "Trần Bảo Châu", "chau@whatsup.local", "Đà Nẵng",
                LocalDate.of(2001, 4, 15), Gender.FEMALE, UserRole.USER, AccountStatus.DELETED,
                AccountStatus.ACTIVE, true, createdAt, deletedAt, deletedAt.plus(Duration.ofDays(30)), 1
        );

        when(adminUserRepository.existsById(targetId)).thenReturn(true);
        when(adminUserRepository.findUserDetailById(targetId)).thenReturn(Optional.of(activeDetail));
        when(adminUserRepository.insertUser(any(), eq("user02_test"), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(activeDetail);
        when(adminUserRepository.updateUserProfile(eq(targetId), any(), any(), any(), any(), any()))
                .thenReturn(activeDetail);
        when(adminUserRepository.updateAccountStatus(targetId, AccountStatus.LOCKED, null, null))
                .thenReturn(lockedDetail);
        when(adminUserRepository.updateAccountStatus(eq(targetId), eq(AccountStatus.DELETED), eq(AccountStatus.ACTIVE), any()))
                .thenReturn(deletedDetail);
        when(emailSender.sendPlainText(eq("chau@whatsup.local"), any(), any())).thenReturn(EmailDeliveryResult.ok());
        when(sessionRepository.revokeAllUserSessions(eq(targetId), any(), any())).thenReturn(List.of());

        HttpResponse<String> createdRes = postJson("/api/v1/admin/users", adminToken, new AdminCreateUserRequest(
                "user02_test", "Trần Bảo Châu", "chau@whatsup.local", "Đà Nẵng",
                LocalDate.of(2001, 4, 15), Gender.FEMALE
        ));
        assertThat(createdRes.statusCode()).isEqualTo(201);
        assertThat(objectMapper.readValue(createdRes.body(), AdminCreateUserResponse.class).activationEmailSent())
                .isTrue();

        HttpResponse<String> detailRes = http.send(
                HttpRequest.newBuilder(uri("/api/v1/admin/users/" + targetId))
                        .header(ApiHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(detailRes.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readValue(detailRes.body(), AdminUserDetailDto.class)).isEqualTo(activeDetail);

        HttpResponse<String> patchRes = http.send(
                HttpRequest.newBuilder(uri("/api/v1/admin/users/" + targetId))
                        .header(ApiHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Content-Type", "application/json")
                        .method("PATCH", HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(
                                new AdminUpdateUserRequest("Trần Bảo Châu", "chau@whatsup.local", "Đà Nẵng", null, Gender.FEMALE))))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(patchRes.statusCode()).isEqualTo(200);

        HttpResponse<String> lockRes = postEmpty("/api/v1/admin/users/" + targetId + "/lock", adminToken);
        assertThat(lockRes.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readValue(lockRes.body(), AdminUserDetailDto.class).status())
                .isEqualTo(AccountStatus.LOCKED);

        when(adminUserRepository.findUserDetailById(targetId)).thenReturn(Optional.of(lockedDetail));
        when(adminUserRepository.updateAccountStatus(targetId, AccountStatus.ACTIVE, null, null))
                .thenReturn(activeDetail);
        HttpResponse<String> unlockRes = postEmpty("/api/v1/admin/users/" + targetId + "/unlock", adminToken);
        assertThat(unlockRes.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readValue(unlockRes.body(), AdminUserDetailDto.class).status())
                .isEqualTo(AccountStatus.ACTIVE);

        when(adminUserRepository.findUserDetailById(targetId)).thenReturn(Optional.of(activeDetail));
        HttpResponse<String> deleteRes = postEmpty("/api/v1/admin/users/" + targetId + "/soft-delete", adminToken);
        assertThat(deleteRes.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readValue(deleteRes.body(), AdminUserDetailDto.class).status())
                .isEqualTo(AccountStatus.DELETED);

        when(adminUserRepository.findUserDetailById(targetId)).thenReturn(Optional.of(deletedDetail));
        HttpResponse<String> restoreRes = postEmpty("/api/v1/admin/users/" + targetId + "/restore", adminToken);
        assertThat(restoreRes.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readValue(restoreRes.body(), AdminUserDetailDto.class).status())
                .isEqualTo(AccountStatus.ACTIVE);

        when(adminUserRepository.findUserDetailById(targetId)).thenReturn(Optional.of(activeDetail));
        HttpResponse<String> resetRes = postJson("/api/v1/admin/users/" + targetId + "/reset-password", adminToken,
                new AdminResetPasswordRequest("chau@whatsup.local"));
        assertThat(resetRes.statusCode()).isEqualTo(204);

        CursorPage<AdminLoginHistoryItemDto> expectedHistory = new CursorPage<>(
                List.of(new AdminLoginHistoryItemDto(
                        UUID.randomUUID(), targetId, "user02_test", "Trần Bảo Châu",
                        Instant.parse("2026-11-28T05:00:00Z"), SessionScope.USER_CLIENT
                )),
                null,
                false
        );
        when(adminLoginLogRepository.findByUserId(targetId, 50, null)).thenReturn(expectedHistory);
        when(adminLoginLogRepository.findAll(50, null)).thenReturn(expectedHistory);

        HttpResponse<String> historyRes = http.send(
                HttpRequest.newBuilder(uri("/api/v1/admin/users/" + targetId + "/login-history"))
                        .header(ApiHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(historyRes.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readValue(
                historyRes.body(),
                new TypeReference<CursorPage<AdminLoginHistoryItemDto>>() {}
        )).isEqualTo(expectedHistory);

        HttpResponse<String> globalLogsRes = http.send(
                HttpRequest.newBuilder(uri("/api/v1/admin/login-logs"))
                        .header(ApiHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(globalLogsRes.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readValue(
                globalLogsRes.body(),
                new TypeReference<CursorPage<AdminLoginHistoryItemDto>>() {}
        )).isEqualTo(expectedHistory);

        OffsetPage<AdminUserFriendDto> expectedFriends = OffsetPage.of(
                List.of(new AdminUserFriendDto(
                        UUID.randomUUID(), "user01", "Nguyễn Minh An", AccountStatus.ACTIVE, createdAt
                )),
                0,
                50,
                1
        );
        when(adminUserRepository.findDirectFriends(targetId, 0, 50)).thenReturn(expectedFriends);
        HttpResponse<String> friendsRes = http.send(
                HttpRequest.newBuilder(uri("/api/v1/admin/users/" + targetId + "/friends"))
                        .header(ApiHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(friendsRes.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readValue(
                friendsRes.body(),
                new TypeReference<OffsetPage<AdminUserFriendDto>>() {}
        )).isEqualTo(expectedFriends);
    }

    @Test
    void lockUserEndpointRevokesActiveTcpSocketConnection() throws Exception {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        String adminToken = stubAdminSession(UUID.randomUUID(), UUID.randomUUID());

        UUID userId = UUID.randomUUID();
        UUID userSessionId = UUID.randomUUID();
        String userToken = "user-socket-lock-token";
        Instant now = Instant.now();
        AuthenticatedSession userSession = new AuthenticatedSession(
                userSessionId, userId, "user01", "Nguyễn Minh An", "minhan@whatsup.local",
                UserRole.USER, AccountStatus.ACTIVE, true, SessionScope.USER_CLIENT, now, null, null
        );
        AdminUserDetailDto activeDetail = new AdminUserDetailDto(
                userId, "user01", "Nguyễn Minh An", "minhan@whatsup.local", null, null, null,
                UserRole.USER, AccountStatus.ACTIVE, null, true, now, null, null, 0
        );
        AdminUserDetailDto lockedDetail = new AdminUserDetailDto(
                userId, "user01", "Nguyễn Minh An", "minhan@whatsup.local", null, null, null,
                UserRole.USER, AccountStatus.LOCKED, null, true, now, null, null, 0
        );
        when(sessionRepository.findByTokenHash(SessionTokenHasher.sha256Hex(userToken)))
                .thenReturn(Optional.of(userSession));
        when(presenceRepository.findEligibleContactIds(userId)).thenReturn(List.of());
        when(adminUserRepository.findUserDetailById(userId)).thenReturn(Optional.of(activeDetail));
        when(adminUserRepository.updateAccountStatus(userId, AccountStatus.LOCKED, null, null))
                .thenReturn(lockedDetail);
        when(sessionRepository.revokeAllUserSessions(eq(userId), any(), eq(null)))
                .thenReturn(List.of(userSessionId));

        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", chatSocketServer.boundPort()), 3_000);
            socket.setSoTimeout(5_000);
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));

            SocketFrameCodec.writeFrame(out, objectMapper.writeValueAsString(SocketCommand.of(
                    SocketEventType.SYSTEM_AUTH, UUID.randomUUID(), now, new SocketAuthPayload(userToken, null)
            )));
            assertThat(objectMapper.readValue(SocketFrameCodec.readFrame(in), SOCKET_EVENT_TYPE).eventType())
                    .isEqualTo(SocketEventType.SYSTEM_CONNECTED);
            assertThat(objectMapper.readValue(SocketFrameCodec.readFrame(in), SOCKET_EVENT_TYPE).eventType())
                    .isEqualTo(SocketEventType.PRESENCE_SNAPSHOT);

            HttpResponse<String> lockRes = postEmpty("/api/v1/admin/users/" + userId + "/lock", adminToken);
            assertThat(lockRes.statusCode()).isEqualTo(200);

            SocketEvent<JsonNode> revoked = objectMapper.readValue(SocketFrameCodec.readFrame(in), SOCKET_EVENT_TYPE);
            assertThat(revoked.eventType()).isEqualTo(SocketEventType.SESSION_REVOKED);
            assertThat(revoked.payload().get("reason").asString()).isEqualTo("ACCOUNT_LOCKED");

            SocketEvent<JsonNode> close = objectMapper.readValue(SocketFrameCodec.readFrame(in), SOCKET_EVENT_TYPE);
            assertThat(close.eventType()).isEqualTo(SocketEventType.SYSTEM_CLOSE);
            assertThat(objectMapper.treeToValue(close.payload(), SocketClosePayload.class).code())
                    .isEqualTo(SocketCloseCode.ACCOUNT_RESTRICTED.code());
            assertThat(SocketFrameCodec.readFrame(in)).isNull();
        }
    }

    private String stubAdminSession(UUID adminId, UUID sessionId) {
        String adminToken = "admin-token-" + adminId;
        when(sessionRepository.findByTokenHash(SessionTokenHasher.sha256Hex(adminToken))).thenReturn(Optional.of(
                new AuthenticatedSession(
                        sessionId, adminId, "sysadmin", "Quản Trị Hệ Thống", "sysadmin@whatsup.local",
                        UserRole.ADMIN, AccountStatus.ACTIVE, true, SessionScope.ADMIN_APP,
                        Instant.parse("2026-11-28T05:00:00Z"), null, null
                )
        ));
        return adminToken;
    }

    private HttpResponse<String> postJson(String path, String token, Object payload) throws Exception {
        return http.send(
                HttpRequest.newBuilder(uri(path))
                        .header(ApiHeaders.AUTHORIZATION, "Bearer " + token)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload)))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
    }

    private HttpResponse<String> postEmpty(String path, String token) throws Exception {
        return http.send(
                HttpRequest.newBuilder(uri(path))
                        .header(ApiHeaders.AUTHORIZATION, "Bearer " + token)
                        .POST(HttpRequest.BodyPublishers.noBody())
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }
}
