package com.chatsystem.server.auth;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

import com.chatsystem.common.domain.*;
import com.chatsystem.common.dto.auth.*;
import com.chatsystem.server.mail.*;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;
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

/** Repeatable HTTP acceptance with real PostgreSQL and captured (not delivered) SMTP. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"chatsystem.socket.port=0", "spring.datasource.username=pr90test", "spring.datasource.password="})
@EnabledIfEnvironmentVariable(named = "CHATSYSTEM_TEST_JDBC_URL", matches = ".+")
class AuthApiPostgresTest {
    @DynamicPropertySource static void datasource(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> System.getenv("CHATSYSTEM_TEST_JDBC_URL"));
    }
    @LocalServerPort private int port;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PasswordHasher hasher;
    @MockitoBean private EmailSender mail;
    private String delivered;
    private String username;
    private String email;
    private final HttpClient client = HttpClient.newHttpClient();

    @BeforeEach void setup() {
        username = "http_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        email = username + "@example.test";
        when(mail.sendPlainText(any(), any(), any())).thenAnswer(call -> {
            delivered = call.getArgument(2); return EmailDeliveryResult.ok();
        });
    }

    @Test void registrationOtpLoginAndSingleSessionLogout() throws Exception {
        var challenge = begin();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE username=?", Integer.class, username)).isZero();
        var verified = verify(challenge);
        assertThat(send("GET", "/auth/me", null, verified.completionToken()).statusCode()).isEqualTo(401);
        var complete = send("POST", "/auth/registrations/" + challenge.registrationId() + "/complete",
                new CompleteRegistrationRequest(verified.completionToken(), "HTTP Test", null, null, null), null);
        assertThat(complete.statusCode()).isEqualTo(201);
        assertThat(json.readValue(complete.body(), AuthenticatedUserSummary.class).emailVerified()).isTrue();
        var first = login("Signup@123");
        var second = login("Signup@123");
        assertThat(first.nextAction()).isEqualTo(AuthNextAction.SESSION_GRANTED);
        assertThat(send("GET", "/auth/me", null, first.sessionToken()).statusCode()).isEqualTo(200);
        assertThat(send("POST", "/auth/logout", null, first.sessionToken()).statusCode()).isEqualTo(204);
        assertThat(send("GET", "/auth/me", null, first.sessionToken()).statusCode()).isEqualTo(401);
        assertThat(send("GET", "/auth/me", null, second.sessionToken()).statusCode()).isEqualTo(200);
    }

    @Test void normalUnverifiedAccountGetsOnlyEmailProofRights() throws Exception {
        UUID userId = createUser();
        jdbc.update("UPDATE users SET email_verified_at=NULL WHERE id=?", userId);
        var response = login("Signup@123");
        assertThat(response.nextAction()).isEqualTo(AuthNextAction.EMAIL_VERIFICATION_REQUIRED);
        assertThat(response.sessionToken()).isNull();
        assertThat(send("GET", "/auth/me", null, response.transitionToken()).statusCode()).isEqualTo(401);
        String validCode = code();
        String wrongCode = validCode.equals("000000") ? "000001" : "000000";
        assertThat(send("POST", "/auth/verify-account-email", new VerifyEmailCodeRequest(wrongCode), response.transitionToken()).statusCode()).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT failed_attempts FROM email_verification_codes WHERE user_id=? AND purpose='ACCOUNT_EMAIL' ORDER BY issued_at DESC LIMIT 1", Integer.class, userId)).isEqualTo(1);
        var result = send("POST", "/auth/verify-account-email", new VerifyEmailCodeRequest(code()), response.transitionToken());
        assertThat(result.statusCode()).isEqualTo(204);
        assertThat(send("POST", "/auth/verify-account-email", new VerifyEmailCodeRequest(code()), response.transitionToken()).statusCode()).isEqualTo(401);
        assertThat(login("Signup@123").nextAction()).isEqualTo(AuthNextAction.SESSION_GRANTED);
    }

    @Test void temporaryPasswordNeverGrantsChatAndItsOriginalExpiryIsEnforced() throws Exception {
        UUID userId = createUser();
        String hash = hasher.hash("Temporary@123");
        // PostgreSQL timestamps retain microseconds; keep the exact original-expiry assertion meaningful.
        Instant issued = Instant.now().minusSeconds(10).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        jdbc.update("INSERT INTO password_reset_tokens (user_id,purpose,temporary_password_hash,issued_at,expires_at) VALUES (?,'ADMIN_RESET',?,?,?)",
                userId, hash, java.sql.Timestamp.from(issued), java.sql.Timestamp.from(issued.plusSeconds(900)));
        // Reproduce the inherited Admin reset behavior without changing Admin-owned code.
        jdbc.update("UPDATE users SET password_hash=? WHERE id=?", hash, userId);
        var response = login("Temporary@123");
        assertThat(response.nextAction()).isEqualTo(AuthNextAction.FORCE_PASSWORD_CHANGE_REQUIRED);
        assertThat(response.transitionExpiresAt()).isEqualTo(issued.plusSeconds(900));
        assertThat(send("GET", "/auth/me", null, response.transitionToken()).statusCode()).isEqualTo(401);
        Instant expiredIssued = Instant.now().minusSeconds(901);
        jdbc.update("UPDATE password_reset_tokens SET authenticated_at=NULL,issued_at=?,expires_at=? WHERE user_id=?",
                java.sql.Timestamp.from(expiredIssued), java.sql.Timestamp.from(expiredIssued.plusSeconds(900)), userId);
        assertThat(send("POST", "/auth/login", new LoginRequest(username, "Temporary@123", SessionScope.USER_CLIENT, UUID.randomUUID()), null).statusCode()).isEqualTo(410);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_sessions WHERE user_id=?", Integer.class, userId)).isZero();
    }

    @Test void wrongLoginIsThrottledAcrossClientLaunchIds() throws Exception {
        createUser();
        for (int attempt=0; attempt<5; attempt++) {
            var response = send("POST", "/auth/login", new LoginRequest(username, "Wrong@123", SessionScope.USER_CLIENT, UUID.randomUUID()), null);
            assertThat(response.statusCode()).isEqualTo(attempt < 4 ? 401 : 429);
        }
        var blocked = send("POST", "/auth/login", new LoginRequest(username.toUpperCase(java.util.Locale.ROOT), "Signup@123", SessionScope.USER_CLIENT, UUID.randomUUID()), null);
        assertThat(blocked.statusCode()).isEqualTo(429);
        assertThat(blocked.headers().firstValue("Retry-After")).isPresent();
    }

    @Test void forcedPasswordSaveIsAtomicOneUseAndRevokesUserAndAdminSessions() throws Exception {
        UUID userId = createUser();
        var first = login("Signup@123");
        var second = login("Signup@123");
        jdbc.update("UPDATE users SET role='ADMIN' WHERE id=?", userId);
        var adminResponse = send("POST", "/auth/login", new LoginRequest(username, "Signup@123", SessionScope.ADMIN_APP, null), null);
        assertThat(adminResponse.statusCode()).isEqualTo(200);
        var admin = json.readValue(adminResponse.body(), LoginResponse.class);
        jdbc.update("UPDATE users SET email_verified_at=NULL WHERE id=?", userId);
        jdbc.update("INSERT INTO password_reset_tokens (user_id,purpose,temporary_password_hash) VALUES (?,'INITIAL_SETUP',?)", userId, hasher.hash("Temporary@123"));
        var grant = login("Temporary@123");
        var otherGrant = login("Temporary@123");
        assertThat(grant.nextAction()).isEqualTo(AuthNextAction.FORCE_PASSWORD_CHANGE_REQUIRED);
        assertThat(send("POST", "/auth/force-password-change", new ForcePasswordChangeRequest("weak"), grant.transitionToken()).statusCode()).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_sessions WHERE user_id=? AND revoked_at IS NULL", Integer.class, userId)).isEqualTo(3);
        assertThat(send("POST", "/auth/force-password-change", new ForcePasswordChangeRequest("Changed@123"), grant.transitionToken()).statusCode()).isEqualTo(204);
        assertThat(jdbc.queryForObject("SELECT email_verified_at IS NOT NULL FROM users WHERE id=?", Boolean.class, userId)).isTrue();
        assertThat(jdbc.queryForObject("SELECT completed_at IS NOT NULL FROM password_reset_tokens WHERE user_id=?", Boolean.class, userId)).isTrue();
        for (var session : List.of(first, second, admin)) { assertThat(send("GET", "/auth/me", null, session.sessionToken()).statusCode()).isEqualTo(401); }
        assertThat(send("POST", "/auth/force-password-change", new ForcePasswordChangeRequest("Changed@456"), otherGrant.transitionToken()).statusCode()).isEqualTo(401);
        assertThat(send("POST", "/auth/login", new LoginRequest(username, "Signup@123", SessionScope.USER_CLIENT, UUID.randomUUID()), null).statusCode()).isEqualTo(401);
        assertThat(send("POST", "/auth/login", new LoginRequest(username, "Temporary@123", SessionScope.USER_CLIENT, UUID.randomUUID()), null).statusCode()).isEqualTo(401);
        assertThat(login("Changed@123").nextAction()).isEqualTo(AuthNextAction.SESSION_GRANTED);
    }

    @Test void lockedAccountRejectsTemporaryGrantAndCommitsAllSessionRevocations() throws Exception {
        UUID userId = createUser();
        login("Signup@123");
        jdbc.update("INSERT INTO password_reset_tokens (user_id,purpose,temporary_password_hash) VALUES (?,'ADMIN_RESET',?)", userId, hasher.hash("Temporary@123"));
        jdbc.update("UPDATE users SET status='LOCKED' WHERE id=?", userId);
        assertThat(send("POST", "/auth/login", new LoginRequest(username, "Temporary@123", SessionScope.USER_CLIENT, UUID.randomUUID()), null).statusCode()).isEqualTo(403);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_sessions WHERE user_id=? AND revoked_at IS NULL", Integer.class, userId)).isZero();
        assertThat(jdbc.queryForObject("SELECT authenticated_at FROM password_reset_tokens WHERE user_id=?", java.sql.Timestamp.class, userId)).isNull();
    }

    @Test void accountEmailResendRequiresItsGrantAndPreservesTheOriginalExpiry() throws Exception {
        UUID userId = createUser();
        jdbc.update("UPDATE users SET email_verified_at=NULL WHERE id=?", userId);
        var grant = login("Signup@123");
        assertThat(grant.maskedEmail()).isNotBlank();
        assertThat(grant.resendAvailableAt()).isAfter(Instant.now());
        assertThat(send("POST", "/auth/resend-account-email", null, null).statusCode()).isEqualTo(401);
        var waiting = send("POST", "/auth/resend-account-email", null, grant.transitionToken());
        assertThat(waiting.statusCode()).isEqualTo(429);
        assertThat(waiting.headers().firstValue("Retry-After")).isPresent();
        jdbc.update("UPDATE email_verification_codes SET issued_at=CURRENT_TIMESTAMP - INTERVAL '61 seconds', expires_at=CURRENT_TIMESTAMP + INTERVAL '539 seconds' WHERE user_id=?", userId);
        var resent = send("POST", "/auth/resend-account-email", null, grant.transitionToken());
        assertThat(resent.statusCode()).isEqualTo(200);
        var response = json.readValue(resent.body(), LoginResponse.class);
        assertThat(response.transitionToken()).isEqualTo(grant.transitionToken());
        assertThat(response.transitionExpiresAt()).isEqualTo(grant.transitionExpiresAt());
        assertThat(send("POST", "/auth/verify-account-email", new VerifyEmailCodeRequest(code()), grant.transitionToken()).statusCode()).isEqualTo(204);
    }

    @Test void jsonValidationAndConflictsKeepVietnameseFieldDetails() throws Exception {
        var invalid = send("POST", "/auth/registrations", new CreateRegistrationRequest("short", email, "Signup@123"), null);
        assertField(invalid, 400, "username");
        assertField(send("POST", "/auth/registrations", new CreateRegistrationRequest(username, email, "weak"), null), 400, "password");
        assertField(send("POST", "/auth/registrations", new CreateRegistrationRequest(username, "bad", "Signup@123"), null), 400, "email");
        var challenge = begin();
        var availability = send("GET", "/auth/registrations/username-availability?username=" + username, null, null);
        assertThat(availability.statusCode()).isEqualTo(200);
        assertThat(json.readValue(availability.body(), UsernameAvailabilityResponse.class).available()).isTrue();
        assertField(send("POST", "/auth/registrations/" + challenge.registrationId() + "/verify", new VerifyEmailCodeRequest("12345"), null), 400, "code");
        var proof = verify(challenge);
        assertField(send("POST", "/auth/registrations/" + challenge.registrationId() + "/complete",
                new CompleteRegistrationRequest(proof.completionToken(), "", null, null, null), null), 400, "fullName");
        assertThat(send("POST", "/auth/registrations/" + challenge.registrationId() + "/complete",
                new CompleteRegistrationRequest(proof.completionToken(), "Test", null, null, null), null).statusCode()).isEqualTo(201);
        assertField(send("POST", "/auth/registrations", new CreateRegistrationRequest(username, "other_" + email, "Signup@123"), null), 409, "username");
        assertField(send("POST", "/auth/registrations", new CreateRegistrationRequest("other_" + username, email, "Signup@123"), null), 409, "email");
        var used = send("GET", "/auth/registrations/username-availability?username=" + username, null, null);
        assertThat(json.readValue(used.body(), UsernameAvailabilityResponse.class).available()).isFalse();
    }

    private void assertField(HttpResponse<String> response, int status, String field) {
        assertThat(response.statusCode()).isEqualTo(status);
        var error = json.readValue(response.body(), com.chatsystem.common.api.ApiError.class);
        assertThat(error.details()).anySatisfy(detail -> assertThat(detail.field()).isEqualTo(field));
        assertThat(error.message()).doesNotContain("Yêu cầu không đúng định dạng.", "Signup@123");
    }

    private UUID createUser() throws Exception {
        var challenge = begin();
        var verified = verify(challenge);
        var result = send("POST", "/auth/registrations/" + challenge.registrationId() + "/complete",
                new CompleteRegistrationRequest(verified.completionToken(), "HTTP Test", null, null, null), null);
        assertThat(result.statusCode()).isEqualTo(201);
        return json.readValue(result.body(), AuthenticatedUserSummary.class).id();
    }
    private RegistrationChallengeResponse begin() throws Exception {
        var response = send("POST", "/auth/registrations", new CreateRegistrationRequest(username, email, "Signup@123"), null);
        assertThat(response.statusCode()).isEqualTo(201);
        return json.readValue(response.body(), RegistrationChallengeResponse.class);
    }
    private VerifyRegistrationResponse verify(RegistrationChallengeResponse challenge) throws Exception {
        var response = send("POST", "/auth/registrations/" + challenge.registrationId() + "/verify", new VerifyEmailCodeRequest(code()), null);
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readValue(response.body(), VerifyRegistrationResponse.class);
    }
    private LoginResponse login(String password) throws Exception {
        var response = send("POST", "/auth/login", new LoginRequest(username, password, SessionScope.USER_CLIENT, UUID.randomUUID()), null);
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readValue(response.body(), LoginResponse.class);
    }
    private HttpResponse<String> send(String method, String path, Object body, String token) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path)).timeout(Duration.ofSeconds(5));
        if (token != null) { request.header("Authorization", "Bearer " + token); }
        request.header("Content-Type", "application/json");
        return client.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(), HttpResponse.BodyHandlers.ofString());
    }
    private String code() { var match = Pattern.compile("[0-9]{6}").matcher(delivered); assertThat(match.find()).isTrue(); return match.group(); }
}
