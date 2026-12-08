package com.chatsystem.server.profile;

import com.chatsystem.common.domain.Gender;
import com.chatsystem.common.dto.profile.ProfileData;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ProfileEmailChangeRepository {
    public record Code(UUID id, String targetEmail, String hash, Instant issuedAt, Instant expiresAt,
                       int failedAttempts, Instant consumedAt, Instant invalidatedAt) {
        @Override public String toString() { return "[redacted]"; }
    }
    private final JdbcTemplate jdbc;
    public ProfileEmailChangeRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Optional<Code> latest(UUID userId) {
        return jdbc.query("SELECT * FROM email_verification_codes WHERE user_id=? AND purpose='EMAIL_CHANGE' ORDER BY issued_at DESC, id DESC LIMIT 1 FOR UPDATE",
                (rs, row) -> new Code(rs.getObject("id", UUID.class), rs.getString("target_email"), rs.getString("code_verifier"),
                        rs.getTimestamp("issued_at").toInstant(), rs.getTimestamp("expires_at").toInstant(), rs.getInt("failed_attempts"),
                        rs.getTimestamp("consumed_at") == null ? null : rs.getTimestamp("consumed_at").toInstant(),
                        rs.getTimestamp("invalidated_at") == null ? null : rs.getTimestamp("invalidated_at").toInstant()), userId).stream().findFirst();
    }

    public List<Instant> issuesSince(UUID userId, Instant since) {
        return jdbc.query("SELECT issued_at FROM email_verification_codes WHERE user_id=? AND purpose='EMAIL_CHANGE' AND issued_at>? ORDER BY issued_at",
                (rs, row) -> rs.getTimestamp(1).toInstant(), userId, Timestamp.from(since));
    }

    public boolean emailExists(String email, UUID userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM users WHERE lower(email)=lower(?) AND id<>?)", Boolean.class, email, userId));
    }

    public void cancel(UUID userId, Instant now) {
        jdbc.update("UPDATE email_verification_codes SET invalidated_at=GREATEST(?, issued_at) WHERE user_id=? AND purpose='EMAIL_CHANGE' AND consumed_at IS NULL AND invalidated_at IS NULL", Timestamp.from(now), userId);
    }

    public void issue(UUID userId, String email, String hash, Instant now) {
        cancel(userId, now);
        jdbc.update("INSERT INTO email_verification_codes(purpose,user_id,target_email,code_verifier,issued_at,expires_at) VALUES ('EMAIL_CHANGE',?,?,?,?,?)",
                userId, email, hash, Timestamp.from(now), Timestamp.from(now.plusSeconds(600)));
    }

    public void fail(Code code, Instant now) {
        jdbc.update("UPDATE email_verification_codes SET failed_attempts=failed_attempts+1, invalidated_at=CASE WHEN failed_attempts>=4 THEN GREATEST(CAST(? AS TIMESTAMPTZ), issued_at) ELSE invalidated_at END WHERE id=? AND failed_attempts<5", Timestamp.from(now), code.id());
    }

    public ProfileData complete(UUID userId, Code code, Instant now) {
        jdbc.update("UPDATE users SET email=?,email_verified_at=COALESCE(email_verified_at,?) WHERE id=?", code.targetEmail(), Timestamp.from(now), userId);
        jdbc.update("UPDATE email_verification_codes SET consumed_at=GREATEST(?, issued_at) WHERE id=?", Timestamp.from(now), code.id());
        jdbc.update("UPDATE password_reset_tokens SET revoked_at=GREATEST(?, issued_at, COALESCE(authenticated_at, issued_at)) WHERE user_id=? AND completed_at IS NULL AND revoked_at IS NULL", Timestamp.from(now), userId);
        return jdbc.queryForObject("SELECT * FROM users WHERE id=?", (rs, row) -> new ProfileData(rs.getString("username"), rs.getString("email"),
                rs.getString("full_name"), rs.getString("address"), rs.getObject("date_of_birth", LocalDate.class),
                rs.getString("gender") == null ? null : Gender.fromDatabaseValue(rs.getString("gender"))), userId);
    }
}
