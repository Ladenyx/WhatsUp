package com.chatsystem.server.relationship;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class RelationshipPairLockTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final RelationshipPairLock lock = new RelationshipPairLock(jdbc);
    // Cross the signed UUID comparison boundary: normalization must happen in PostgreSQL.
    private final UUID low = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private final UUID high = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff");

    @AfterEach
    void clearTransactionState() {
        TransactionSynchronizationManager.clear();
    }

    @Test
    void refusesAutocommitAndReadOnlyTransactions() {
        assertThatThrownBy(() -> lock.lock(low, high)).isInstanceOf(IllegalStateException.class);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);
        assertThatThrownBy(() -> lock.lock(low, high)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(jdbc);
    }

    @Test
    void normalizesBothOrdersInPostgresUsingTheExactDec03Namespace() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        lock.lock(low, high);
        lock.lock(high, low);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowCallbackHandler.class), eq(low), eq(high), eq(low), eq(high));
        verify(jdbc).query(anyString(), any(RowCallbackHandler.class), eq(high), eq(low), eq(high), eq(low));
        assertThat(sql.getValue()).contains("pg_advisory_xact_lock", "hashtextextended('rel:'",
                "LEAST(?::uuid, ?::uuid)::text", "GREATEST(?::uuid, ?::uuid)::text", ", 0)");
        assertThat(sql.getValue()).doesNotContain("pg_advisory_lock(");
    }

    @Test
    void rejectsNullAndSelfPairsBeforeQuerying() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        assertThatThrownBy(() -> lock.lock(null, high)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> lock.lock(low, null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> lock.lock(low, low)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(jdbc);
    }
}
