package com.chatsystem.server.auth;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.chatsystem.common.api.*;
import com.chatsystem.common.domain.*;
import com.chatsystem.common.dto.auth.*;
import com.chatsystem.server.mail.*;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"chatsystem.socket.port=0", "spring.datasource.username=pr90test", "spring.datasource.password="})
@EnabledIfEnvironmentVariable(named = "CHATSYSTEM_TEST_JDBC_URL", matches = ".+")
class PasswordResetPostgresTest {
    @DynamicPropertySource static void datasource(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> System.getenv("CHATSYSTEM_TEST_JDBC_URL"));
    }
    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PasswordHasher hasher;
    @Autowired private ObjectMapper json;
    @MockitoBean private EmailSender mail;
    private final HttpClient http = HttpClient.newHttpClient();
    private UUID id;
    private String username;
    private String email;
    private String delivered;

    @BeforeEach void setup() {
        id = UUID.randomUUID();
        username = "reset_" + id.toString().replace("-", "").substring(0, 12);
        email = username + "@example.test";
        jdbc.update("INSERT INTO users(id,username,email,full_name,password_hash,email_verified_at,role) VALUES (?,?,?,?,?,CURRENT_TIMESTAMP,'ADMIN')",
                id, username, email, "Reset Test", hasher.hash("Current@123"));
        when(mail.sendPlainText(any(), any(), any())).thenAnswer(call -> { delivered = call.getArgument(2); return EmailDeliveryResult.ok(); });
    }
    @AfterEach void cleanup() { jdbc.update("DELETE FROM users WHERE id=?", id); }

    @Test void unknownMismatchLockedDeletedHaveIdenticalAcceptedBodiesAndNoWritesOrEmail() throws Exception {
        String expected = accepted(send("POST", "/auth/password-resets", new PasswordResetRequest("missing_" + username, email), null));
        assertThat(accepted(send("POST", "/auth/password-resets", new PasswordResetRequest(username, "wrong@example.test"), null))).isEqualTo(expected);
        for (String state : List.of("LOCKED", "DELETED")) {
            // Independent keys avoid intentional account-independent throttling between scenarios.
            username = "r_" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
            UUID other = UUID.randomUUID();
            jdbc.update("INSERT INTO users(id,username,email,full_name,status,status_before_delete,deleted_at) VALUES (?,?,?,'Unavailable',?,?,CASE WHEN ?='DELETED' THEN CURRENT_TIMESTAMP ELSE NULL END)",
                    other, username, username + "@example.test", state, state.equals("DELETED") ? "ACTIVE" : null,
                    state);
            try {
                assertThat(accepted(send("POST", "/auth/password-resets", new PasswordResetRequest(username, username + "@example.test"), null))).isEqualTo(expected);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM password_reset_tokens WHERE user_id=?", Integer.class, other)).isZero();
            } finally { jdbc.update("DELETE FROM users WHERE id=?", other); }
        }
        verifyNoInteractions(mail);
        assertThat(resetCount()).isZero();
    }

    @Test void forgotPasswordVerifyAndSaveKeepsOldPasswordUntilCompletionThenRevokesEveryScope() throws Exception {
        var current = login("Current@123", SessionScope.USER_CLIENT);
        var other = login("Current@123", SessionScope.USER_CLIENT);
        var admin = login("Current@123", SessionScope.ADMIN_APP);
        requestReset();
        String temporary = temporary();
        assertThat(AccountInputErrors.password(temporary)).isEmpty();
        assertThat(hasher.matches("Current@123", jdbc.queryForObject("SELECT password_hash FROM users WHERE id=?", String.class, id))).isTrue();
        assertThat(login("Current@123", SessionScope.USER_CLIENT).nextAction()).isEqualTo(AuthNextAction.SESSION_GRANTED);
        jdbc.update("UPDATE users SET email_verified_at=NULL WHERE id=?", id);
        var verified = send("POST", "/auth/password-resets/verify", new VerifyTemporaryPasswordRequest(username, temporary), null);
        assertThat(verified.statusCode()).isEqualTo(200);
        var grant = json.readValue(verified.body(), LoginResponse.class);
        assertThat(grant.nextAction()).isEqualTo(AuthNextAction.FORCE_PASSWORD_CHANGE_REQUIRED);
        assertThat(grant.sessionToken()).isNull();
        Instant expires = jdbc.queryForObject("SELECT expires_at FROM password_reset_tokens WHERE user_id=?", java.sql.Timestamp.class, id).toInstant();
        assertThat(grant.transitionExpiresAt()).isEqualTo(expires);
        assertThat(send("GET", "/auth/me", null, grant.transitionToken()).statusCode()).isEqualTo(401);
        assertThat(send("POST", "/auth/force-password-change", new ForcePasswordChangeRequest("Changed@123"), grant.transitionToken()).statusCode()).isEqualTo(204);
        assertThat(jdbc.queryForObject("SELECT email_verified_at IS NOT NULL FROM users WHERE id=?", Boolean.class, id)).isTrue();
        for (var session : List.of(current, other, admin)) assertThat(send("GET", "/auth/me", null, session.sessionToken()).statusCode()).isEqualTo(401);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_sessions WHERE user_id=? AND revoked_at IS NULL", Integer.class, id)).isZero();
        assertThat(send("POST", "/auth/force-password-change", new ForcePasswordChangeRequest("Changed@456"), grant.transitionToken()).statusCode()).isEqualTo(401);
        assertThat(send("POST", "/auth/password-resets/verify", new VerifyTemporaryPasswordRequest(username, temporary), null).statusCode()).isEqualTo(400);
        assertThat(login("Changed@123", SessionScope.USER_CLIENT).sessionToken()).isNotBlank();
    }

    @Test void temporaryPasswordDirectLoginAlsoRequiresForcedChangeWithoutGrantingSession() throws Exception {
        requestReset();
        var grant = login(temporary(), SessionScope.USER_CLIENT);
        assertThat(grant.nextAction()).isEqualTo(AuthNextAction.FORCE_PASSWORD_CHANGE_REQUIRED);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_sessions WHERE user_id=?", Integer.class, id)).isZero();
        assertThat(send("POST", "/auth/force-password-change", new ForcePasswordChangeRequest("Changed@123"), grant.transitionToken()).statusCode()).isEqualTo(204);
        assertThat(login("Changed@123", SessionScope.USER_CLIENT).sessionToken()).isNotBlank();
    }

    @Test void verifyNeverAcceptsNormalPasswordAndLimitsWrongTemporaryAttempts() throws Exception {
        requestReset();
        for (int i = 0; i < 5; i++) {
            var failed = send("POST", "/auth/password-resets/verify", new VerifyTemporaryPasswordRequest(username, "Current@123"), null);
            assertThat(failed.statusCode()).isEqualTo(i < 4 ? 400 : 429);
            if (i < 4) assertThat(failed.body()).contains("Mật khẩu tạm không hợp lệ");
        }
        var limited = send("POST", "/auth/password-resets/verify", new VerifyTemporaryPasswordRequest(username, temporary()), null);
        assertThat(limited.statusCode()).isEqualTo(429);
        assertThat(limited.headers().firstValue("Retry-After")).isPresent();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_sessions WHERE user_id=?", Integer.class, id)).isZero();
    }

    @Test void temporaryExpiryIsOriginalAndRepeatedVerificationDoesNotExtendIt() throws Exception {
        requestReset();
        var request = new VerifyTemporaryPasswordRequest(username, temporary());
        var first = json.readValue(send("POST", "/auth/password-resets/verify", request, null).body(), LoginResponse.class);
        var second = json.readValue(send("POST", "/auth/password-resets/verify", request, null).body(), LoginResponse.class);
        assertThat(second.transitionExpiresAt()).isEqualTo(first.transitionExpiresAt());
        jdbc.update("UPDATE password_reset_tokens SET authenticated_at=NULL,issued_at=CURRENT_TIMESTAMP-INTERVAL '901 seconds',expires_at=CURRENT_TIMESTAMP-INTERVAL '1 second' WHERE user_id=?", id);
        var expired = send("POST", "/auth/password-resets/verify", request, null);
        assertThat(expired.statusCode()).isEqualTo(410);
        assertThat(expired.body()).contains("Mật khẩu tạm đã hết hạn");
        assertThat(send("POST", "/auth/force-password-change", new ForcePasswordChangeRequest("Changed@123"), first.transitionToken()).statusCode()).isEqualTo(410);
    }

    @Test void resetCooldownIsSameForKnownAndUnknownEvenWhenEmailChanges() throws Exception {
        requestReset();
        var known = send("POST", "/auth/password-resets", new PasswordResetRequest(username.toUpperCase(Locale.ROOT), "wrong@example.test"), null);
        String missing = "missing_" + username;
        assertThat(send("POST", "/auth/password-resets", new PasswordResetRequest(missing, email), null).statusCode()).isEqualTo(202);
        var unknown = send("POST", "/auth/password-resets", new PasswordResetRequest(missing.toUpperCase(Locale.ROOT), "another@example.test"), null);
        assertThat(known.statusCode()).isEqualTo(429);
        assertThat(unknown.statusCode()).isEqualTo(429);
        assertThat(known.headers().firstValue("Retry-After")).isPresent();
        assertThat(unknown.headers().firstValue("Retry-After")).isPresent();
    }

    @Test void failedEmailDeliveryPreservesOldPasswordSessionsAndResetToken() throws Exception {
        var current = login("Current@123", SessionScope.USER_CLIENT);
        jdbc.update("INSERT INTO password_reset_tokens(user_id,purpose,temporary_password_hash) VALUES (?,'USER_RESET',?)", id, hasher.hash("Previous@123"));
        when(mail.sendPlainText(any(), any(), any())).thenReturn(EmailDeliveryResult.failed("SMTP down"));
        assertThat(send("POST", "/auth/password-resets", new PasswordResetRequest(username, email), null).statusCode()).isEqualTo(502);
        assertThat(resetCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT revoked_at FROM password_reset_tokens WHERE user_id=?", java.sql.Timestamp.class, id)).isNull();
        assertThat(send("GET", "/auth/me", null, current.sessionToken()).statusCode()).isEqualTo(200);
        assertThat(login("Current@123", SessionScope.USER_CLIENT).sessionToken()).isNotBlank();
    }

    @Test void validationIncludesUsernameEmailAndTemporaryPasswordFields() throws Exception {
        assertField(send("POST", "/auth/password-resets", new PasswordResetRequest("bad", email), null), "username");
        assertField(send("POST", "/auth/password-resets", new PasswordResetRequest(username, "bad"), null), "email");
        assertField(send("POST", "/auth/password-resets/verify", new VerifyTemporaryPasswordRequest(username, ""), null), "temporaryPassword");
    }
    private void assertField(HttpResponse<String> response, String field) {
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(json.readValue(response.body(), ApiError.class).details()).anySatisfy(detail -> assertThat(detail.field()).isEqualTo(field));
    }
    private int resetCount() { return jdbc.queryForObject("SELECT count(*) FROM password_reset_tokens WHERE user_id=?", Integer.class, id); }
    private String temporary() { return delivered.lines().filter(line -> line.startsWith("Mật khẩu tạm: ")).findFirst().orElseThrow().substring("Mật khẩu tạm: ".length()); }
    private void requestReset() throws Exception { accepted(send("POST", "/auth/password-resets", new PasswordResetRequest(username, email), null)); }
    private String accepted(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(202);
        var accepted = json.readValue(response.body(), PasswordResetAcceptedResponse.class);
        assertThat(accepted).isEqualTo(new PasswordResetAcceptedResponse("ACCEPTED", "Nếu thông tin khớp, bạn sẽ nhận được email hướng dẫn."));
        assertThat(response.body()).doesNotContain("maskedEmail");
        return response.body();
    }
    private LoginResponse login(String password, SessionScope scope) throws Exception {
        var response = send("POST", "/auth/login", new LoginRequest(username, password, scope, scope == SessionScope.USER_CLIENT ? UUID.randomUUID() : null), null);
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readValue(response.body(), LoginResponse.class);
    }
    private HttpResponse<String> send(String method, String path, Object body, String bearer) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path)).header("Content-Type", "application/json");
        if (bearer != null) request.header("Authorization", "Bearer " + bearer);
        return http.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(), HttpResponse.BodyHandlers.ofString());
    }
}
