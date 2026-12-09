package com.chatsystem.server.retention;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

class RetentionRepositoryTest {
    final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    final RetentionRepository repository = new RetentionRepository(jdbc);
    final Instant now = Instant.parse("2026-12-09T00:00:00Z");

    @Test void backupCleanupUsesReplacementTimeAndNeverDeletesCurrentBackupOrEpochs() {
        repository.deleteReplacedBackups(now);
        var sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(sql.capture(), eq(Timestamp.from(now)));
        assertTrue(sql.getValue().contains("replaced_at IS NOT NULL"));
        assertTrue(sql.getValue().contains("replaced_at <= ?"));
        assertFalse(sql.getValue().contains("created_at"));
        assertFalse(sql.getValue().contains("e2ee_group_key_"));
    }

    @Test void emailCleanupRequiresExpiryAndPreservesTheHourlyRateLimitHistory() {
        Instant hour = now.minusSeconds(3600);
        repository.deleteExpiredEmailCodes(now, hour);
        var sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(sql.capture(), eq(Timestamp.from(now)), eq(Timestamp.from(hour)));
        assertTrue(sql.getValue().contains("expires_at <= ?"));
        assertTrue(sql.getValue().contains("issued_at <= ?"));
    }

    @Test void expiredPendingDoesNotCascadeAwayCodesStillNeededForValidityOrThrottling() {
        repository.deleteExpiredRegistrations(now);
        var sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(sql.capture(), eq(Timestamp.from(now)));
        assertTrue(sql.getValue().contains("expires_at <= ?"));
        assertTrue(sql.getValue().contains("NOT EXISTS"));
        assertTrue(sql.getValue().contains("pending_registration_id = p.id"));
    }

    @Test void passwordCleanupUsesOriginalExpiryNotConsumedOrRevokedFlags() {
        repository.deleteExpiredPasswordTokens(now);
        verify(jdbc).update("DELETE FROM password_reset_tokens WHERE expires_at <= ?", Timestamp.from(now));
    }
    @Test void candidateSelectionIncludesTheThirtyDayBoundaryAndOnlyDeletedAccounts() {
        repository.findDeletedAccounts(now);
        var sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForList(sql.capture(), eq(UUID.class), eq(Timestamp.from(now)));
        assertTrue(sql.getValue().contains("status = 'DELETED'"));
        assertTrue(sql.getValue().contains("deleted_at <= ?"));
    }

    @Test void purgeRechecksEligibilityAndDelegatesToFksWithoutDeletingChatOrAnalytics() {
        UUID id = UUID.randomUUID();
        repository.deleteAccount(id, now);
        verify(jdbc).update("DELETE FROM users WHERE id = ? AND status = 'DELETED' AND deleted_at <= ?",
                id, Timestamp.from(now));
        verifyNoMoreInteractions(jdbc);
    }

}
