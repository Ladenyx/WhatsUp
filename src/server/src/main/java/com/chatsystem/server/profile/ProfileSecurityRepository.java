package com.chatsystem.server.profile;

import com.chatsystem.common.domain.*;
import com.chatsystem.server.auth.AuthAccountRecord;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Profile security writes always serialize on the account before credentials/sessions. */
@Repository
public class ProfileSecurityRepository {
    private final JdbcTemplate jdbc;

    public ProfileSecurityRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Optional<AuthAccountRecord> lockedAccount(UUID userId) {
        return jdbc.query("SELECT * FROM users WHERE id=? FOR UPDATE", (rs, row) -> new AuthAccountRecord(
                userId, rs.getString("username"), rs.getString("full_name"), rs.getString("email"),
                UserRole.valueOf(rs.getString("role")), AccountStatus.valueOf(rs.getString("status")),
                rs.getString("password_hash"), rs.getTimestamp("email_verified_at") != null), userId).stream().findFirst();
    }

    public void updatePassword(UUID userId, String hash, Instant now) {
        jdbc.update("UPDATE users SET password_hash=? WHERE id=?", hash, userId);
        revokeResets(userId, now);
    }

    public void revokeResets(UUID userId, Instant now) {
        jdbc.update("""
                UPDATE password_reset_tokens
                SET revoked_at = GREATEST(?, issued_at, COALESCE(authenticated_at, issued_at))
                WHERE user_id = ? AND completed_at IS NULL AND revoked_at IS NULL
                """,
                Timestamp.from(now), userId);
    }
}
