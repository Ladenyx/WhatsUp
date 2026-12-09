package com.chatsystem.server.retention;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import org.springframework.dao.DataIntegrityViolationException;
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

    public record PurgeCounts(int purgedAccounts, int deferredAccounts) {}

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
    public PurgeCounts purgeDeletedAccounts() {
        var cutoff = clock.instant().minus(RETENTION);
        int purged = 0;
        int deferred = 0;
        // Enumerate all eligible IDs so a set of FK-blocked accounts cannot starve
        // later users. This course-scale sweep needs no queue or distributed lock.
        for (var id : repository.findDeletedAccounts(cutoff)) {
            try {
                purged += transactions.execute(status -> repository.deleteAccount(id, cutoff));
            } catch (DataIntegrityViolationException failure) {
                if (!(failure.getMostSpecificCause() instanceof SQLException sql)
                        || !"23503".equals(sql.getSQLState())) {
                    throw failure;
                }
                // Without PR #109's archive trigger, keep a spam-referenced user.
                // That user's transaction rolled back; continue with other accounts.
                deferred++;
            }
        }
        return new PurgeCounts(purged, deferred);
    }

}
