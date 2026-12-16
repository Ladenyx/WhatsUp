package com.chatsystem.server.spam;

import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class SpamRetentionTest {
    @Test void periodicSweepArchivesOnlyRowsStillExpiredAfterLocking() {
        var repo=mock(SpamRepository.class);var tx=mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        var req=SpamSubmissionServiceTest.request("reason");
        when(repo.expiredIds(any())).thenReturn(List.of(req.id()));
        when(repo.findForUpdate(req.id())).thenReturn(Optional.of(SpamSubmissionServiceTest.stored(req,
                SpamSubmissionServiceTest.NOW.minus(Duration.ofDays(180)))));
        new SpamRetentionJob(repo,tx,Clock.fixed(SpamSubmissionServiceTest.NOW,ZoneOffset.UTC)).sweep();
        verify(repo).lockRequest(req.id());verify(repo).archive(req.id(),SpamSubmissionServiceTest.NOW);
    }
}
