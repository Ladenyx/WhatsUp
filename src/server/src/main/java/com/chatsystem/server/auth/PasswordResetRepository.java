package com.chatsystem.server.auth;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class PasswordResetRepository {
    private final JdbcTemplate jdbc;
    public PasswordResetRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void issue(UUID userId, String hash, Instant now) {
        jdbc.update(
                "UPDATE password_reset_tokens SET revoked_at=GREATEST(?, issued_at, COALESCE(authenticated_at, issued_at)) WHERE user_id=? AND completed_at IS NULL AND revoked_at IS NULL",
                Timestamp.from(now), userId);
        jdbc.update("INSERT INTO password_reset_tokens(user_id,purpose,temporary_password_hash,issued_at,expires_at) VALUES (?,'USER_RESET',?,?,?)",
                userId, hash, Timestamp.from(now), Timestamp.from(now.plusSeconds(900)));
    }
}
