package com.chatsystem.server.retention;

import java.time.Clock;
import java.time.Duration;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class RetentionService {
    private static final Duration RETENTION = Duration.ofDays(30);
    private final RetentionRepository repository;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public record RecordCounts(int replacedBackups, int emailCodes, int registrations, int passwordTokens) {}

    public RetentionService(RetentionRepository repository, PlatformTransactionManager tx, Clock clock) {
        this.repository = repository;
        this.clock = clock;
        this.transactions = new TransactionTemplate(tx);
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public RecordCounts cleanupExpiredRecords() {
        var now = clock.instant();
        return transactions.execute(status -> new RecordCounts(
                repository.deleteReplacedBackups(now.minus(RETENTION)),
                repository.deleteExpiredEmailCodes(now, now.minus(Duration.ofHours(1))),
                repository.deleteExpiredRegistrations(now),
                repository.deleteExpiredPasswordTokens(now)));
    }
}
