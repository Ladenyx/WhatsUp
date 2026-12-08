package com.chatsystem.server.auth;

import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.domain.UserRole;
import com.chatsystem.common.dto.auth.AuthenticatedUserSummary;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Existing pending-registration/OTP tables. All writes run inside the service transaction. */
@Repository
public class RegistrationRepository {
    public record Pending(UUID id, String username, String email, String passwordHash, Instant createdAt,
                          Instant expiresAt, Instant verifiedAt, Instant cancelledAt, Instant completedAt) {
        @Override public String toString() { return "Pending[redacted]"; }
    }
    public record Code(UUID id, String verifier, Instant issuedAt, Instant expiresAt, int failedAttempts,
                       Instant consumedAt, Instant invalidatedAt) {
        @Override public String toString() { return "Code[redacted]"; }
    }
    private final JdbcTemplate jdbc;

    public RegistrationRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void lockEmail(String email) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> {}, "registration:" + email.toLowerCase(java.util.Locale.ROOT));
    }

    public void lockRegistration(UUID id) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> {}, "registration-id:" + id);
    }

    public boolean usernameExists(String username) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM users WHERE lower(username)=lower(?))", Boolean.class, username));
    }

    public boolean emailExists(String email) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM users WHERE lower(email)=lower(?))", Boolean.class, email));
    }

    public void updateEmail(UUID id, String email) {
        jdbc.update("UPDATE pending_registrations SET email=? WHERE id=?", email, id);
    }

    public Optional<Instant> nextEmailHour(String email, Instant since) {
        return firstInstant("SELECT min(issued_at) FROM email_verification_codes WHERE purpose='REGISTRATION' AND lower(target_email)=lower(?) AND issued_at>?", email, Timestamp.from(since));
    }

    public int issuedForRegistration(UUID id, Instant since) {
        return jdbc.queryForObject("SELECT count(*) FROM email_verification_codes WHERE pending_registration_id=? AND issued_at>?", Integer.class, id, Timestamp.from(since));
    }

    public Optional<Instant> nextRegistrationHour(UUID id, Instant since) {
        return firstInstant("SELECT min(issued_at) FROM email_verification_codes WHERE pending_registration_id=? AND issued_at>?", id, Timestamp.from(since));
    }

    private Optional<Instant> firstInstant(String sql, Object... args) {
        return jdbc.query(sql, (rs, n) -> rs.getTimestamp(1) == null ? null : rs.getTimestamp(1).toInstant(), args)
                .stream().filter(java.util.Objects::nonNull).findFirst();
    }

    public void insertPending(UUID id, String username, String email, String passwordHash, Instant created, Instant expires) {
        jdbc.update("INSERT INTO pending_registrations (id,username,email,password_hash,created_at,expires_at) VALUES (?,?,?,?,?,?)",
                id, username, email, passwordHash, Timestamp.from(created), Timestamp.from(expires));
    }

    public Optional<Pending> find(UUID id, boolean forUpdate) {
        return jdbc.query("SELECT * FROM pending_registrations WHERE id=?" + (forUpdate ? " FOR UPDATE" : ""),
                (rs, n) -> new Pending(rs.getObject("id", UUID.class), rs.getString("username"), rs.getString("email"),
                        rs.getString("password_hash"), instant(rs,"created_at"), instant(rs,"expires_at"),
                        instant(rs,"email_verified_at"), instant(rs,"cancelled_at"), instant(rs,"completed_at")), id)
                .stream().findFirst();
    }

    public Optional<Instant> lastIssuedAt(String email) {
        return jdbc.query("SELECT max(issued_at) FROM email_verification_codes WHERE purpose='REGISTRATION' AND lower(target_email)=lower(?)",
                (rs, n) -> { Timestamp value = rs.getTimestamp(1); return value == null ? null : value.toInstant(); }, email)
                .stream().filter(java.util.Objects::nonNull).findFirst();
    }

    public int issuedSince(String email, Instant since) {
        return jdbc.queryForObject("SELECT count(*) FROM email_verification_codes WHERE purpose='REGISTRATION' AND lower(target_email)=lower(?) AND issued_at>?",
                Integer.class, email, Timestamp.from(since));
    }

    public Optional<Code> latestCode(UUID registrationId) {
        return jdbc.query("SELECT * FROM email_verification_codes WHERE pending_registration_id=? ORDER BY issued_at DESC LIMIT 1 FOR UPDATE",
                (rs, n) -> new Code(rs.getObject("id", UUID.class), rs.getString("code_verifier"), instant(rs,"issued_at"),
                        instant(rs,"expires_at"), rs.getInt("failed_attempts"), instant(rs,"consumed_at"), instant(rs,"invalidated_at")),
                registrationId).stream().findFirst();
    }

    public void replaceCode(UUID registrationId, String email, String verifier, Instant now) {
        invalidateCodes(registrationId, now);
        jdbc.update("INSERT INTO email_verification_codes (purpose,pending_registration_id,target_email,code_verifier,issued_at,expires_at) VALUES ('REGISTRATION',?,?,?,?,?)",
                registrationId, email, verifier, Timestamp.from(now), Timestamp.from(now.plusSeconds(600)));
    }

    public void failCode(UUID codeId, Instant now) {
        jdbc.update("UPDATE email_verification_codes SET failed_attempts=failed_attempts+1, invalidated_at=CASE WHEN failed_attempts>=4 THEN ? ELSE invalidated_at END WHERE id=? AND failed_attempts<5",
                Timestamp.from(now), codeId);
    }

    public void markVerified(UUID registrationId, UUID codeId, Instant now) {
        jdbc.update("UPDATE email_verification_codes SET consumed_at=? WHERE id=?", Timestamp.from(now), codeId);
        jdbc.update("UPDATE pending_registrations SET email_verified_at=? WHERE id=?", Timestamp.from(now), registrationId);
    }

    public Optional<AuthenticatedUserSummary> insertVerifiedUser(Pending pending, RegistrationProfile profile, Instant now) {
        List<UUID> inserted = jdbc.queryForList("""
                INSERT INTO users (username,email,full_name,address,date_of_birth,gender,role,status,password_hash,email_verified_at)
                VALUES (?,?,?,?,?,?,'USER','ACTIVE',?,?) ON CONFLICT DO NOTHING RETURNING id
                """, UUID.class, pending.username(), pending.email(), profile.fullName(), profile.address(),
                profile.dateOfBirth(), profile.gender() == null ? null : profile.gender().databaseValue(),
                pending.passwordHash(), Timestamp.from(pending.verifiedAt()));
        return inserted.stream().findFirst().map(id -> new AuthenticatedUserSummary(id, pending.username(), profile.fullName(),
                pending.email(), UserRole.USER, AccountStatus.ACTIVE, true));
    }

    public void markCompletedAndCancelOtherAttempts(UUID id, String email, Instant now) {
        jdbc.update("UPDATE pending_registrations SET completed_at=? WHERE id=?", Timestamp.from(now), id);
        jdbc.update("UPDATE pending_registrations SET cancelled_at=? WHERE lower(email)=lower(?) AND id<>? AND completed_at IS NULL AND cancelled_at IS NULL",
                Timestamp.from(now), email, id);
        jdbc.update("""
                UPDATE email_verification_codes SET invalidated_at=? WHERE pending_registration_id IN
                (SELECT id FROM pending_registrations WHERE lower(email)=lower(?) AND cancelled_at IS NOT NULL)
                AND consumed_at IS NULL AND invalidated_at IS NULL
                """, Timestamp.from(now), email);
    }

    public void cancel(UUID id, Instant now) {
        jdbc.update("UPDATE pending_registrations SET cancelled_at=? WHERE id=? AND completed_at IS NULL AND cancelled_at IS NULL", Timestamp.from(now), id);
        invalidateCodes(id, now);
    }

    private void invalidateCodes(UUID id, Instant now) {
        jdbc.update("UPDATE email_verification_codes SET invalidated_at=? WHERE pending_registration_id=? AND consumed_at IS NULL AND invalidated_at IS NULL",
                Timestamp.from(now), id);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
