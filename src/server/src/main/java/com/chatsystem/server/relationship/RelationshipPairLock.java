package com.chatsystem.server.relationship;

import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** DEC-03 transaction-scoped lock, shared by both directions of the same user pair. */
@Component
public class RelationshipPairLock {
    private final JdbcTemplate jdbc;

    public RelationshipPairLock(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void lock(UUID first, UUID second) {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        if (first.equals(second)) {
            throw new IllegalArgumentException("A relationship requires two different users");
        }
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Relationship changes require a writable service transaction");
        }
        // PostgreSQL UUID ordering is unsigned; do not normalize with Java UUID.compareTo().
        jdbc.query("""
                SELECT pg_advisory_xact_lock(
                    hashtextextended('rel:' || LEAST(?::uuid, ?::uuid)::text || ':'
                        || GREATEST(?::uuid, ?::uuid)::text, 0)
                )
                """, rs -> {}, first, second, first, second);
    }
}
