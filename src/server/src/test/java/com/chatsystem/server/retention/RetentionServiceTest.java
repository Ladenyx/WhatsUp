package com.chatsystem.server.retention;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.*;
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
}
