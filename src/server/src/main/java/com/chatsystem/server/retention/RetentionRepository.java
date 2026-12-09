package com.chatsystem.server.retention;

import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Retention writes use existing schema and FK actions; no schema migration is required. */
@Repository
public class RetentionRepository {
    private final JdbcTemplate jdbc;

    public RetentionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public int deleteReplacedBackups(Instant cutoff) {
        return jdbc.update("""
                DELETE FROM e2ee_key_backups
                WHERE replaced_at IS NOT NULL AND replaced_at <= ?
                """, Timestamp.from(cutoff));
    }

    public int deleteExpiredEmailCodes(Instant now, Instant rateLimitCutoff) {
        // Expired OTPs still contribute to the existing five-requests/hour limiter.
        return jdbc.update("""
                DELETE FROM email_verification_codes
                WHERE expires_at <= ? AND issued_at <= ?
                """, Timestamp.from(now), Timestamp.from(rateLimitCutoff));
    }

    public int deleteExpiredRegistrations(Instant now) {
        // Do not let CASCADE bypass the OTP validity/rate-limit retention above.
        return jdbc.update("""
                DELETE FROM pending_registrations p
                WHERE expires_at <= ? AND NOT EXISTS (
                    SELECT 1 FROM email_verification_codes c WHERE c.pending_registration_id = p.id
                )
                """, Timestamp.from(now));
    }

    public int deleteExpiredPasswordTokens(Instant now) {
        return jdbc.update("DELETE FROM password_reset_tokens WHERE expires_at <= ?", Timestamp.from(now));
    }
}
