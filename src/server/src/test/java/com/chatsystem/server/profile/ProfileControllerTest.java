package com.chatsystem.server.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.chatsystem.common.api.ApiError;
import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.domain.Gender;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.domain.UserRole;
import com.chatsystem.common.dto.profile.ProfileData;
import com.chatsystem.server.auth.AuthenticatedSession;
import com.chatsystem.server.auth.SessionRepository;
import com.chatsystem.server.auth.SessionTokenHasher;
import com.chatsystem.server.socket.PresenceRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.ObjectMapper;

/** Real HTTP/filter/controller checks; JDBC is mocked, not a live-database acceptance test. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"chatsystem.socket.port=0"})
class ProfileControllerTest {
    private static final UUID USER_ID = UUID.fromString("06797031-7bf6-4e98-beb9-e3fb085da078");
    private static final String TOKEN = "profile-test-session";
    private static final String UPDATE = """
            {"fullName":"  Alice Updated  ","address":"  Town  ","dateOfBirth":"2000-02-29","gender":"FEMALE"}
            """;

    @LocalServerPort private int port;
    @Autowired private ObjectMapper mapper;
    @MockitoBean private DataSource dataSource;
    @MockitoBean private JdbcTemplate jdbc;
    @MockitoBean private SessionRepository sessions;
    @MockitoBean private PresenceRepository presence;

    private final HttpClient http = HttpClient.newHttpClient();
    private final AtomicReference<ProfileData> stored = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        stored.set(new ProfileData("alice01", "alice@example.test", "Alice", null, null, Gender.OTHER));
        when(sessions.findByTokenHash(SessionTokenHasher.sha256Hex(TOKEN)))
                .thenReturn(Optional.of(session(SessionScope.USER_CLIENT, AccountStatus.ACTIVE, null)));
        when(jdbc.queryForObject(anyString(), org.mockito.ArgumentMatchers.<RowMapper<ProfileData>>any(), eq(USER_ID)))
                .thenAnswer(call -> stored.get());
        when(jdbc.update(anyString(), any(), any(), any(), any(), eq(USER_ID))).thenAnswer(call -> {
            stored.set(new ProfileData("alice01", "alice@example.test", call.getArgument(1), call.getArgument(2),
                    call.getArgument(3), call.getArgument(4) == null ? null : Gender.fromDatabaseValue(call.getArgument(4))));
            return 1;
        });
        clearInvocations(jdbc);
    }

    @Test
    void updatesOwnProfileAndReadsPersistedValuesWithoutChangingIdentity() throws Exception {
        assertThat(mapper.readValue(send("GET", TOKEN, null).body(), ProfileData.class)).isEqualTo(stored.get());
        var update = send("PATCH", TOKEN, UPDATE);
        assertThat(update.statusCode()).isEqualTo(200);
        var expected = new ProfileData("alice01", "alice@example.test", "Alice Updated", "Town",
                LocalDate.of(2000, 2, 29), Gender.FEMALE);
        assertThat(mapper.readValue(update.body(), ProfileData.class)).isEqualTo(expected);
        assertThat(mapper.readValue(send("GET", TOKEN, null).body(), ProfileData.class)).isEqualTo(expected);
        verify(jdbc).update(anyString(), eq("Alice Updated"), eq("Town"), eq(LocalDate.of(2000, 2, 29)),
                eq(Gender.FEMALE.databaseValue()), eq(USER_ID));
    }

    @Test
    void clearsOptionalFieldsWithoutChangingAccountIdentity() throws Exception {
        var response = send("PATCH", TOKEN, """
                {"fullName":"Alice","address":"  ","dateOfBirth":null,"gender":null}
                """);
        assertThat(response.statusCode()).isEqualTo(200);
        var expected = new ProfileData("alice01", "alice@example.test", "Alice", null, null, null);
        assertThat(mapper.readValue(response.body(), ProfileData.class)).isEqualTo(expected);
        assertThat(mapper.readValue(send("GET", TOKEN, null).body(), ProfileData.class)).isEqualTo(expected);
    }

    @Test
    void rejectsInvalidFieldsWithoutWriting() throws Exception {
        for (String payload : new String[]{
                UPDATE.replace("  Alice Updated  ", " "),
                UPDATE.replace("  Town  ", "x".repeat(256)),
                UPDATE.replace("2000-02-29", "2999-01-01"),
                UPDATE.replace("2000-02-29", "0000-01-01"),
                UPDATE.replace("FEMALE", "INVALID")}) {
            var response = send("PATCH", TOKEN, payload);
            assertThat(response.statusCode()).isEqualTo(400);
            assertThat(mapper.readValue(response.body(), ApiError.class).code()).isEqualTo(ErrorCode.VALIDATION_ERROR);
        }
        verifyNoWrite();
    }

    @Test
    void rejectsMissingOrMalformedBodyWithoutWriting() throws Exception {
        for (String payload : new String[]{"null", "{}", "{", ""}) {
            assertThat(send("PATCH", TOKEN, payload).statusCode()).isEqualTo(400);
        }
        verifyNoWrite();
    }

    @Test
    void rejectsMissingRevokedAndLockedSessionsWithoutReadingOrWritingProfiles() throws Exception {
        assertThat(send("PATCH", null, UPDATE).statusCode()).isEqualTo(401);
        when(sessions.findByTokenHash(SessionTokenHasher.sha256Hex(TOKEN)))
                .thenReturn(Optional.of(session(SessionScope.USER_CLIENT, AccountStatus.ACTIVE, Instant.now())));
        assertThat(send("PATCH", TOKEN, UPDATE).statusCode()).isEqualTo(401);
        when(sessions.findByTokenHash(SessionTokenHasher.sha256Hex(TOKEN)))
                .thenReturn(Optional.of(session(SessionScope.USER_CLIENT, AccountStatus.LOCKED, null)));
        assertThat(send("PATCH", TOKEN, UPDATE).statusCode()).isEqualTo(403);
        verifyNoWrite();
        verify(jdbc, never()).queryForObject(anyString(), org.mockito.ArgumentMatchers.<RowMapper<ProfileData>>any(), any(UUID.class));
    }

    @Test
    void rejectsAdminAppScopeEvenForAnAdminAccount() throws Exception {
        when(sessions.findByTokenHash(SessionTokenHasher.sha256Hex(TOKEN)))
                .thenReturn(Optional.of(session(SessionScope.ADMIN_APP, AccountStatus.ACTIVE, null)));
        for (String method : new String[]{"GET", "PATCH"}) {
            var response = send(method, TOKEN, method.equals("PATCH") ? UPDATE : null);
            assertThat(response.statusCode()).isEqualTo(403);
            assertThat(mapper.readValue(response.body(), ApiError.class).code()).isEqualTo(ErrorCode.SESSION_SCOPE_MISMATCH);
        }
        verifyNoWrite();
    }

    @Test
    void payloadCannotSelectAnotherUserOrChangeUsernameAndEmail() throws Exception {
        String payload = UPDATE.strip().replace("}", ",\"userId\":\"" + UUID.randomUUID()
                + "\",\"username\":\"attacker\",\"email\":\"attacker@example.test\"}");
        var response = send("PATCH", TOKEN, payload);
        assertThat(response.statusCode()).isIn(200, 400);
        if (response.statusCode() == 200) {
            var result = mapper.readValue(response.body(), ProfileData.class);
            assertThat(result.username()).isEqualTo("alice01");
            assertThat(result.email()).isEqualTo("alice@example.test");
            verify(jdbc).update(anyString(), any(), any(), any(), any(), eq(USER_ID));
        } else {
            verifyNoWrite();
        }
    }

    private void verifyNoWrite() {
        verify(jdbc, never()).update(anyString(), any(), any(), any(), any(), any(UUID.class));
    }

    private HttpResponse<String> send(String method, String token, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/profile"));
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (body != null) request.header("Content-Type", "application/json");
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static AuthenticatedSession session(SessionScope scope, AccountStatus status, Instant revokedAt) {
        return new AuthenticatedSession(UUID.randomUUID(), USER_ID, "alice01", "Alice", "alice@example.test",
                scope == SessionScope.ADMIN_APP ? UserRole.ADMIN : UserRole.USER, status, true, scope,
                Instant.now(), revokedAt, null);
    }
}
