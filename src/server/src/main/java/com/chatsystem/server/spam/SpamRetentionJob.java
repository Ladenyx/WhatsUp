package com.chatsystem.server.spam;

import java.time.Clock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Small bounded sweep; API guards remain authoritative even between sweeps. */
@Component
public class SpamRetentionJob {
    private final SpamRepository repo;
    private final TransactionTemplate tx;
    private final Clock clock;
    public SpamRetentionJob(SpamRepository repo,PlatformTransactionManager manager,Clock clock) {
        this.repo=repo;this.tx=new TransactionTemplate(manager);this.clock=clock;
    }
    @Scheduled(fixedDelay=60_000L,initialDelay=60_000L)
    public void sweep() {
        for(var id:repo.expiredIds(clock.instant())) {
            tx.executeWithoutResult(status->{
                repo.lockRequest(id);
                repo.findForUpdate(id).filter(report->SpamSubmissionService.expired(report.receipt().receivedAt(),clock.instant()))
                        .ifPresent(report->repo.archive(id,clock.instant()));
            });
        }
    }
}
