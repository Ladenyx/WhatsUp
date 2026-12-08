package com.chatsystem.server.auth;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class LoginChallengeRepository {
    public record Temporary(UUID id, String hash, Instant expiresAt, Instant completedAt, Instant revokedAt) {
        @Override public String toString() { return "Temporary[redacted]"; }
    }
    private final JdbcTemplate jdbc;
    public LoginChallengeRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public List<Temporary> temporaryCredentials(UUID userId) {
        return jdbc.query("SELECT id,temporary_password_hash,expires_at,completed_at,revoked_at FROM password_reset_tokens WHERE user_id=? ORDER BY issued_at DESC, id DESC LIMIT 1",
                (rs, n) -> new Temporary(rs.getObject("id", UUID.class), rs.getString("temporary_password_hash"),
                        rs.getTimestamp("expires_at").toInstant(), rs.getTimestamp("completed_at") == null ? null : rs.getTimestamp("completed_at").toInstant(),
                        rs.getTimestamp("revoked_at") == null ? null : rs.getTimestamp("revoked_at").toInstant()), userId);
    }

    public boolean accountPasswordWasTemporary(UUID userId, String hash) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM password_reset_tokens WHERE user_id=? AND temporary_password_hash=?)", Boolean.class, userId, hash));
    }

    public Optional<UUID> temporaryUser(UUID id) {
        return jdbc.queryForList("SELECT user_id FROM password_reset_tokens WHERE id=?", UUID.class, id).stream().findFirst();
    }

    public Optional<Temporary> liveTemporary(UUID id, UUID userId) {
        return jdbc.query("""
                SELECT id,temporary_password_hash,expires_at FROM password_reset_tokens
                WHERE id=? AND user_id=? AND completed_at IS NULL AND revoked_at IS NULL
                  AND id=(SELECT id FROM password_reset_tokens WHERE user_id=? ORDER BY issued_at DESC, id DESC LIMIT 1)
                FOR UPDATE
                """, (rs, n) -> new Temporary(rs.getObject("id", UUID.class), rs.getString("temporary_password_hash"),
                rs.getTimestamp("expires_at").toInstant(), null, null), id, userId, userId).stream().findFirst();
    }

    public void completePasswordChange(UUID userId, UUID temporaryId, String hash, Instant now) {
        jdbc.update("UPDATE users SET password_hash=?, email_verified_at=COALESCE(email_verified_at,?) WHERE id=?", hash, Timestamp.from(now), userId);
        jdbc.update("UPDATE password_reset_tokens SET completed_at=? WHERE id=?", Timestamp.from(now), temporaryId);
        jdbc.update("UPDATE password_reset_tokens SET revoked_at=? WHERE user_id=? AND id<>? AND revoked_at IS NULL AND completed_at IS NULL", Timestamp.from(now), userId, temporaryId);
    }

    public Optional<Instant> oldestEmailIssue(UUID userId, Instant since) {
        return jdbc.query("SELECT min(issued_at) FROM email_verification_codes WHERE purpose='ACCOUNT_EMAIL' AND user_id=? AND issued_at>?",
                (rs, n) -> rs.getTimestamp(1) == null ? null : rs.getTimestamp(1).toInstant(), userId, Timestamp.from(since))
                .stream().filter(java.util.Objects::nonNull).findFirst();
    }

    public void markTemporaryAuthenticated(UUID id, Instant now) {
        jdbc.update("UPDATE password_reset_tokens SET authenticated_at=COALESCE(authenticated_at,?) WHERE id=?", Timestamp.from(now), id);
    }

    public Optional<RegistrationRepository.Code> emailCode(UUID userId, String email) {
        return jdbc.query("SELECT * FROM email_verification_codes WHERE purpose='ACCOUNT_EMAIL' AND user_id=? AND lower(target_email)=lower(?) ORDER BY issued_at DESC LIMIT 1 FOR UPDATE",
                (rs, n) -> new RegistrationRepository.Code(rs.getObject("id", UUID.class), rs.getString("code_verifier"),
                        rs.getTimestamp("issued_at").toInstant(), rs.getTimestamp("expires_at").toInstant(), rs.getInt("failed_attempts"),
                        rs.getTimestamp("consumed_at") == null ? null : rs.getTimestamp("consumed_at").toInstant(),
                        rs.getTimestamp("invalidated_at") == null ? null : rs.getTimestamp("invalidated_at").toInstant()), userId, email)
                .stream().findFirst();
    }

    public void issueEmailCode(UUID userId, String email, String verifier, Instant now) {
        jdbc.update("UPDATE email_verification_codes SET invalidated_at=? WHERE user_id=? AND purpose='ACCOUNT_EMAIL' AND consumed_at IS NULL AND invalidated_at IS NULL", Timestamp.from(now), userId);
        jdbc.update("INSERT INTO email_verification_codes (purpose,user_id,target_email,code_verifier,issued_at,expires_at) VALUES ('ACCOUNT_EMAIL',?,?,?,?,?)",
                userId, email, verifier, Timestamp.from(now), Timestamp.from(now.plusSeconds(600)));
    }

    public int issuedSince(UUID userId, Instant since) {
        return jdbc.queryForObject("SELECT count(*) FROM email_verification_codes WHERE purpose='ACCOUNT_EMAIL' AND user_id=? AND issued_at>?", Integer.class,
                userId, Timestamp.from(since));
    }

    public Optional<AuthAccountRecord> account(UUID id) {
        return jdbc.query("SELECT * FROM users WHERE id=? FOR UPDATE", (rs, n) -> new AuthAccountRecord(id,
                rs.getString("username"), rs.getString("full_name"), rs.getString("email"),
                com.chatsystem.common.domain.UserRole.valueOf(rs.getString("role")),
                com.chatsystem.common.domain.AccountStatus.valueOf(rs.getString("status")), rs.getString("password_hash"),
                rs.getTimestamp("email_verified_at") != null), id).stream().findFirst();
    }

    public void markEmailVerified(UUID userId, UUID codeId, Instant now) {
        jdbc.update("UPDATE email_verification_codes SET consumed_at=? WHERE id=?", Timestamp.from(now), codeId);
        jdbc.update("UPDATE users SET email_verified_at=? WHERE id=?", Timestamp.from(now), userId);
    }
}
