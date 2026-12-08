package com.chatsystem.server.profile;

import static org.assertj.core.api.Assertions.*;

import com.chatsystem.common.api.ApiError;
import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.dto.auth.*;
import com.chatsystem.server.auth.PasswordHasher;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.ObjectMapper;

/** Real PostgreSQL and HTTP coverage; no email credentials or production database needed. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"chatsystem.socket.port=0", "spring.datasource.username=pr90test", "spring.datasource.password="})
@EnabledIfEnvironmentVariable(named = "CHATSYSTEM_TEST_JDBC_URL", matches = ".+")
class ProfileSecurityPostgresTest {
    @DynamicPropertySource static void datasource(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> System.getenv("CHATSYSTEM_TEST_JDBC_URL"));
    }
    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PasswordHasher hasher;
    @Autowired private ObjectMapper json;
    private final HttpClient http = HttpClient.newHttpClient();
    private UUID userId;
    private String username;

    @BeforeEach void setup() {
        userId = UUID.randomUUID();
        username = "profile_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        jdbc.update("INSERT INTO users(id,username,email,full_name,password_hash,email_verified_at,role) VALUES (?,?,?,?,?,CURRENT_TIMESTAMP,'ADMIN')",
                userId, username, username + "@example.test", "Profile Test", hasher.hash("Current@123"));
    }

    @AfterEach void cleanup() {
        jdbc.update("DELETE FROM users WHERE id=?", userId);
    }

    @Test void passwordChangeKeepsCurrentAndRevokesOtherUserAdminAndResetTokens() throws Exception {
        var current = login("Current@123", SessionScope.USER_CLIENT);
        var other = login("Current@123", SessionScope.USER_CLIENT);
        var admin = login("Current@123", SessionScope.ADMIN_APP);
        jdbc.update("INSERT INTO password_reset_tokens(user_id,purpose,temporary_password_hash) VALUES (?,'USER_RESET',?)",
                userId, hasher.hash("Temporary@123"));
        var saved = send("POST", "/profile/password", "{\"currentPassword\":\"Current@123\",\"newPassword\":\"Changed@123\"}", current.sessionToken());
        assertThat(saved.statusCode()).isEqualTo(204);
        assertThat(saved.body()).isEmpty();
        assertThat(send("GET", "/auth/me", null, current.sessionToken()).statusCode()).isEqualTo(200);
        for (var revoked : List.of(other, admin)) {
            assertThat(send("GET", "/auth/me", null, revoked.sessionToken()).statusCode()).isEqualTo(401);
        }
        assertThat(jdbc.queryForObject("SELECT revoked_at IS NOT NULL FROM password_reset_tokens WHERE user_id=?", Boolean.class, userId)).isTrue();
        assertThat(send("POST", "/auth/login", json.writeValueAsString(new LoginRequest(username, "Current@123", SessionScope.USER_CLIENT, UUID.randomUUID())), null).statusCode()).isEqualTo(401);
        assertThat(login("Changed@123", SessionScope.USER_CLIENT).sessionToken()).isNotBlank();
    }

    @Test void incorrectCurrentPasswordAndWeakNewPasswordPreserveSessionAndCredentials() throws Exception {
        var current = login("Current@123", SessionScope.USER_CLIENT);
        assertField(send("POST", "/profile/password", "{\"currentPassword\":\"Wrong@123\",\"newPassword\":\"Changed@123\"}", current.sessionToken()), "currentPassword");
        assertField(send("POST", "/profile/password", "{\"currentPassword\":\"Current@123\",\"newPassword\":\"weak\"}", current.sessionToken()), "newPassword");
        assertThat(send("GET", "/auth/me", null, current.sessionToken()).statusCode()).isEqualTo(200);
        assertThat(login("Current@123", SessionScope.USER_CLIENT).sessionToken()).isNotBlank();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_sessions WHERE user_id=? AND revoked_at IS NOT NULL", Integer.class, userId)).isZero();
    }

    @Test void passwordEndpointRejectsMissingAndAdminScopeSessions() throws Exception {
        String body = "{\"currentPassword\":\"Current@123\",\"newPassword\":\"Changed@123\"}";
        assertThat(send("POST", "/profile/password", body, null).statusCode()).isEqualTo(401);
        assertThat(send("POST", "/profile/password", body, login("Current@123", SessionScope.ADMIN_APP).sessionToken()).statusCode()).isEqualTo(403);
    }

    private LoginResponse login(String password, SessionScope scope) throws Exception {
        var response = send("POST", "/auth/login", json.writeValueAsString(new LoginRequest(username, password, scope,
                scope == SessionScope.USER_CLIENT ? UUID.randomUUID() : null)), null);
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readValue(response.body(), LoginResponse.class);
    }
    private HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path)).timeout(Duration.ofSeconds(10));
        if (token != null) request.header("Authorization", "Bearer " + token);
        request.header("Content-Type", "application/json");
        return http.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
    private void assertField(HttpResponse<String> response, String field) {
        assertThat(response.statusCode()).isEqualTo(400);
        ApiError error = json.readValue(response.body(), ApiError.class);
        assertThat(error.code()).isEqualTo(ErrorCode.VALIDATION_ERROR);
        assertThat(error.details()).anySatisfy(detail -> assertThat(detail.field()).isEqualTo(field));
    }
}
