package com.chatsystem.server.profile;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.chatsystem.common.api.*;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.dto.auth.*;
import com.chatsystem.common.dto.profile.*;
import com.chatsystem.server.auth.PasswordHasher;
import com.chatsystem.server.mail.*;
import java.net.URI;
import java.net.http.*;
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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"chatsystem.socket.port=0", "spring.datasource.username=pr90test", "spring.datasource.password="})
@EnabledIfEnvironmentVariable(named = "CHATSYSTEM_TEST_JDBC_URL", matches = ".+")
class ProfileEmailChangePostgresTest {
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
    private String target;
    private String token;
    private String delivered;

    @BeforeEach void setup() throws Exception {
        id = UUID.randomUUID();
        username = "email_" + id.toString().replace("-", "").substring(0, 12);
        target = "new_" + username + "@example.test";
        jdbc.update("INSERT INTO users(id,username,email,full_name,password_hash,email_verified_at) VALUES (?,?,?,?,?,CURRENT_TIMESTAMP)",
                id, username, username + "@example.test", "Email Test", hasher.hash("Current@123"));
        token = json.readValue(send("POST", "/auth/login", new LoginRequest(username, "Current@123", SessionScope.USER_CLIENT, UUID.randomUUID()), null).body(), LoginResponse.class).sessionToken();
        when(mail.sendPlainText(any(), any(), any())).thenAnswer(call -> { delivered = call.getArgument(2); return EmailDeliveryResult.ok(); });
    }
    @AfterEach void cleanup() { jdbc.update("DELETE FROM users WHERE id=?", id); }

    @Test void verifyUpdatesOnlyAfterProofAndRevokesOldEmailResetTokens() throws Exception {
        jdbc.update("INSERT INTO password_reset_tokens(user_id,purpose,temporary_password_hash) VALUES (?,'USER_RESET',?)", id, hasher.hash("Temporary@123"));
        var challenge = begin();
        assertThat(challenge.maskedEmail()).startsWith("n***@");
        assertThat(challenge.codeExpiresAt()).isAfter(challenge.resendAvailableAt());
        verify(mail).sendPlainText(eq(target), any(), any());
        assertThat(email()).isEqualTo(username + "@example.test");
        var response = send("POST", "/profile/email-change/verify", new VerifyEmailCodeRequest(code()), token);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json.readValue(response.body(), ProfileData.class).email()).isEqualTo(target);
        assertThat(email()).isEqualTo(target);
        assertThat(jdbc.queryForObject("SELECT revoked_at IS NOT NULL FROM password_reset_tokens WHERE user_id=?", Boolean.class, id)).isTrue();
        assertThat(send("POST", "/profile/email-change/verify", new VerifyEmailCodeRequest(code()), token).statusCode()).isEqualTo(410);
    }

    @Test void resendEnforcesCooldownInvalidatesOldCodeAndSmtpFailureRollsBack() throws Exception {
        begin();
        var blocked = send("POST", "/profile/email-change/resend", null, token);
        assertThat(blocked.statusCode()).isEqualTo(429);
        assertThat(blocked.headers().firstValue("Retry-After")).isPresent();
        ageCode(61);
        when(mail.sendPlainText(any(), any(), any())).thenReturn(EmailDeliveryResult.failed("SMTP unavailable"));
        assertThat(send("POST", "/profile/email-change/resend", null, token).statusCode()).isEqualTo(502);
        assertThat(jdbc.queryForObject("SELECT invalidated_at FROM email_verification_codes WHERE user_id=?", java.sql.Timestamp.class, id)).isNull();
        when(mail.sendPlainText(any(), any(), any())).thenAnswer(call -> { delivered = call.getArgument(2); return EmailDeliveryResult.ok(); });
        assertThat(send("POST", "/profile/email-change/resend", null, token).statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_verification_codes WHERE user_id=? AND invalidated_at IS NOT NULL", Integer.class, id)).isEqualTo(1);
        assertThat(send("POST", "/profile/email-change/verify", new VerifyEmailCodeRequest(code()), token).statusCode()).isEqualTo(200);
    }

    @Test void fifthWrongOtpPersistsInvalidationAndExpiryCancelLeaveEmailUntouched() throws Exception {
        begin();
        String wrong = code().equals("000000") ? "000001" : "000000";
        for (int i = 0; i < 5; i++) {
            var response = send("POST", "/profile/email-change/verify", new VerifyEmailCodeRequest(wrong), token);
            assertThat(response.statusCode()).isEqualTo(400);
            if (i == 4) assertThat(response.body()).contains("Mã không còn hiệu lực");
        }
        assertThat(jdbc.queryForObject("SELECT failed_attempts FROM email_verification_codes WHERE user_id=?", Integer.class, id)).isEqualTo(5);
        assertThat(send("POST", "/profile/email-change/verify", new VerifyEmailCodeRequest(code()), token).statusCode()).isEqualTo(410);
        assertThat(send("DELETE", "/profile/email-change", null, token).statusCode()).isEqualTo(204);
        assertThat(send("POST", "/profile/email-change/resend", null, token).statusCode()).isEqualTo(410);
        ageCode(601);
        assertThat(send("POST", "/profile/email-change/verify", new VerifyEmailCodeRequest(code()), token).statusCode()).isEqualTo(410);
        assertThat(email()).isEqualTo(username + "@example.test");
    }

    @Test void passwordValidationConflictAndInitialSmtpFailureDoNotChangeEmail() throws Exception {
        var wrong = send("POST", "/profile/email-change", new ChangeEmailRequest(target, "Wrong@123"), token);
        assertThat(wrong.statusCode()).isEqualTo(400);
        assertThat(json.readValue(wrong.body(), ApiError.class).details()).anySatisfy(field -> assertThat(field.field()).isEqualTo("currentPassword"));
        assertThat(send("POST", "/profile/email-change", new ChangeEmailRequest("bad", "Current@123"), token).statusCode()).isEqualTo(400);
        assertThat(send("POST", "/profile/email-change", new ChangeEmailRequest(email().toUpperCase(Locale.ROOT), "Current@123"), token).statusCode()).isEqualTo(400);
        when(mail.sendPlainText(any(), any(), any())).thenReturn(EmailDeliveryResult.failed("Unavailable"));
        assertThat(send("POST", "/profile/email-change", new ChangeEmailRequest(target, "Current@123"), token).statusCode()).isEqualTo(502);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_verification_codes WHERE user_id=?", Integer.class, id)).isZero();
        assertThat(email()).isEqualTo(username + "@example.test");
    }

    @Test void concurrentClaimOfTargetEmailIsRecheckedAtVerification() throws Exception {
        begin();
        UUID other = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,username,email,full_name) VALUES (?,?,?,?)", other, "other_" + username, target.toUpperCase(Locale.ROOT), "Other");
        try {
            assertThat(send("POST", "/profile/email-change/verify", new VerifyEmailCodeRequest(code()), token).statusCode()).isEqualTo(409);
            assertThat(send("POST", "/profile/email-change", new ChangeEmailRequest(target, "Current@123"), token).statusCode()).isEqualTo(409);
            assertThat(email()).isEqualTo(username + "@example.test");
        } finally { jdbc.update("DELETE FROM users WHERE id=?", other); }
    }

    @Test void hourlyLimitCountsInvalidatedAndCancelledChallenges() throws Exception {
        for (int i = 0; i < 5; i++) {
            assertThat(send("POST", "/profile/email-change", new ChangeEmailRequest(target, "Current@123"), token).statusCode()).isEqualTo(200);
            ageCode(61);
        }
        var limited = send("POST", "/profile/email-change", new ChangeEmailRequest(target, "Current@123"), token);
        assertThat(limited.statusCode()).isEqualTo(429);
        assertThat(limited.headers().firstValue("Retry-After")).isPresent();
    }

    private EmailChangeChallengeResponse begin() throws Exception {
        var response = send("POST", "/profile/email-change", new ChangeEmailRequest(" " + target.toUpperCase(Locale.ROOT) + " ", "Current@123"), token);
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readValue(response.body(), EmailChangeChallengeResponse.class);
    }
    private String email() { return jdbc.queryForObject("SELECT email FROM users WHERE id=?", String.class, id); }
    private void ageCode(int seconds) {
        jdbc.update("UPDATE email_verification_codes SET issued_at=CURRENT_TIMESTAMP-(? * INTERVAL '1 second'), expires_at=CURRENT_TIMESTAMP+((600-?) * INTERVAL '1 second') WHERE user_id=? AND consumed_at IS NULL AND invalidated_at IS NULL", seconds, seconds, id);
    }
    private String code() { var matcher = Pattern.compile("[0-9]{6}").matcher(delivered); assertThat(matcher.find()).isTrue(); return matcher.group(); }
    private HttpResponse<String> send(String method, String path, Object body, String bearer) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path)).header("Content-Type", "application/json");
        if (bearer != null) request.header("Authorization", "Bearer " + bearer);
        return http.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(), HttpResponse.BodyHandlers.ofString());
    }
}
