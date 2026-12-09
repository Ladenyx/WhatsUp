package com.chatsystem.server.retention;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.*;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class RetentionServiceTest {
    final Instant now = Instant.parse("2026-12-09T00:00:00Z");
    final RetentionRepository repository = mock(RetentionRepository.class);
    final PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
    final RetentionService service = new RetentionService(repository, tx, Clock.fixed(now, ZoneOffset.UTC));

    RetentionServiceTest() {
        when(tx.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
    }

    @Test void cleansExpiredRecordsWithExactThirtyDayAndHourlyCutoffsInOneTransaction() {
        when(repository.deleteReplacedBackups(any())).thenReturn(2);
        when(repository.deleteExpiredEmailCodes(any(), any())).thenReturn(3);
        when(repository.deleteExpiredRegistrations(any())).thenReturn(4);
        when(repository.deleteExpiredPasswordTokens(any())).thenReturn(5);
        var counts = service.cleanupExpiredRecords();
        assertEquals(new RetentionService.RecordCounts(2, 3, 4, 5), counts);
        verify(repository).deleteReplacedBackups(now.minus(Duration.ofDays(30)));
        verify(repository).deleteExpiredEmailCodes(now, now.minus(Duration.ofHours(1)));
        verify(repository).deleteExpiredRegistrations(now);
        verify(repository).deleteExpiredPasswordTokens(now);
        verify(tx).commit(any());
        verify(tx, never()).rollback(any());
    }

    @Test void failureRollsBackTheRecordCleanupRatherThanReportingSuccess() {
        when(repository.deleteExpiredEmailCodes(any(), any())).thenThrow(new IllegalStateException("failure"));
        assertThrows(IllegalStateException.class, service::cleanupExpiredRecords);
        verify(tx).rollback(any());
        verify(tx, never()).commit(any());
        verify(repository, never()).deleteExpiredRegistrations(any());
    }
    @Test void purgesEachAccountInItsOwnTransactionAndContinuesAfterForeignKeyDeferral() {
        UUID blocked = UUID.randomUUID(), eligible = UUID.randomUUID();
        var cutoff = now.minus(Duration.ofDays(30));
        when(repository.findDeletedAccounts(cutoff)).thenReturn(List.of(blocked, eligible));
        when(repository.deleteAccount(blocked, cutoff)).thenThrow(new DataIntegrityViolationException(
                "FK", new SQLException("referenced", "23503")));
        when(repository.deleteAccount(eligible, cutoff)).thenReturn(1);
        assertEquals(new RetentionService.PurgeCounts(1, 1), service.purgeDeletedAccounts());
        verify(tx).rollback(any());
        verify(tx).commit(any());
        verify(repository).deleteAccount(eligible, cutoff);
    }

    @Test void restoredOrAlreadyPurgedAccountIsNotReportedAsDeleted() {
        UUID restored = UUID.randomUUID();
        when(repository.findDeletedAccounts(any())).thenReturn(List.of(restored));
        when(repository.deleteAccount(any(), any())).thenReturn(0);
        assertEquals(new RetentionService.PurgeCounts(0, 0), service.purgeDeletedAccounts());
    }

    @Test void unexpectedConstraintFailureIsNotSilentlyClassifiedAsSpamDeferral() {
        when(repository.findDeletedAccounts(any())).thenReturn(List.of(UUID.randomUUID()));
        when(repository.deleteAccount(any(), any())).thenThrow(new DataIntegrityViolationException(
                "CHECK", new SQLException("invalid", "23514")));
        assertThrows(DataIntegrityViolationException.class, service::purgeDeletedAccounts);
        verify(tx).rollback(any());
        verify(tx, never()).commit(any());
    }

    @Test void noCandidatesMeansNoPurgeTransactions() {
        when(repository.findDeletedAccounts(any())).thenReturn(List.of());
        assertEquals(new RetentionService.PurgeCounts(0, 0), service.purgeDeletedAccounts());
        verifyNoInteractions(tx);
    }

}
