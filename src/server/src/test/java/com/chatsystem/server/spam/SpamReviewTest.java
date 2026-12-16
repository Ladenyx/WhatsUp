package com.chatsystem.server.spam;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.chatsystem.common.domain.*;
import com.chatsystem.common.dto.spam.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.transaction.*;
import org.springframework.transaction.support.SimpleTransactionStatus;
import com.chatsystem.server.admin.AdminUserService;

class SpamReviewTest {
    SpamRepository repo;SpamModerationService service;AdminUserService users;
    @BeforeEach void setup() {
        repo=mock(SpamRepository.class);users=mock(AdminUserService.class);
        var manager=mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service=new SpamModerationService(repo,users,manager,Clock.fixed(SpamSubmissionServiceTest.NOW,ZoneOffset.UTC));
    }
    @Test void reviewWritesOnlyOnceAndReturnsWinningReviewUnchanged() {
        var req=SpamSubmissionServiceTest.request("reason");
        var stored=SpamSubmissionServiceTest.stored(req,SpamSubmissionServiceTest.NOW);
        when(repo.findForUpdate(req.id())).thenReturn(Optional.of(stored));
        var winning=new SpamReportReceiptDto(req.id(),stored.receipt().receivedAt(),SpamReviewStatus.REVIEWED,
                UUID.randomUUID(),SpamSubmissionServiceTest.NOW,"first admin");
        when(repo.review(any(),any(),any(),any())).thenReturn(winning);
        var admin=SpamSubmissionServiceTest.session(SessionScope.ADMIN_APP,UserRole.ADMIN);
        assertEquals(winning,service.review(admin,req.id(),new MarkSpamReportReviewedRequest("first admin")));
        when(repo.findForUpdate(req.id())).thenReturn(Optional.of(new SpamRepository.Stored(stored.reporterId(),stored.targetId(),
                stored.conversationId(),stored.reason(),stored.fingerprint(),winning)));
        assertEquals(winning,service.review(admin,req.id(),new MarkSpamReportReviewedRequest("attempt overwrite")));
        verify(repo,times(1)).review(any(),any(),any(),any());
    }
    @Test void blankNoteRejectedAndExpiredCannotReviewOrLock() {
        assertThrows(IllegalArgumentException.class,()->new MarkSpamReportReviewedRequest(" \n "));
        var req=SpamSubmissionServiceTest.request("reason");
        when(repo.findForUpdate(req.id())).thenReturn(Optional.of(SpamSubmissionServiceTest.stored(req,
                SpamSubmissionServiceTest.NOW.minus(Duration.ofDays(180)))));
        var admin=SpamSubmissionServiceTest.session(SessionScope.ADMIN_APP,UserRole.ADMIN);
        assertThrows(RuntimeException.class,()->service.review(admin,req.id(),new MarkSpamReportReviewedRequest("note")));
        assertThrows(RuntimeException.class,()->service.lockReportedUser(admin,req.id(),req.reportedUserId()));
        verify(repo,never()).review(any(),any(),any(),any());verifyNoInteractions(users);
    }
    @Test void lockChecksImmutableReportedIdAndNeverMarksReviewed() {
        var req=SpamSubmissionServiceTest.request("reason");
        when(repo.findForUpdate(req.id())).thenReturn(Optional.of(SpamSubmissionServiceTest.stored(req,SpamSubmissionServiceTest.NOW)));
        var admin=SpamSubmissionServiceTest.session(SessionScope.ADMIN_APP,UserRole.ADMIN);
        assertThrows(RuntimeException.class,()->service.lockReportedUser(admin,req.id(),SpamSubmissionServiceTest.REPORTER));
        when(users.lockUser(any())).thenReturn(mock(com.chatsystem.common.dto.admin.AdminUserDetailDto.class));
        service.lockReportedUser(admin,req.id(),req.reportedUserId());
        verify(users).lockUser(req.reportedUserId());verify(repo,never()).review(any(),any(),any(),any());
    }
}
