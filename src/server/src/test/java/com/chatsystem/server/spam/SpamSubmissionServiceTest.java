package com.chatsystem.server.spam;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.AdditionalMatchers.aryEq;

import com.chatsystem.common.domain.*;
import com.chatsystem.common.dto.spam.*;
import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.auth.AuthenticatedSession;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.transaction.*;
import org.springframework.transaction.support.SimpleTransactionStatus;

class SpamSubmissionServiceTest {
    static final Instant NOW = Instant.parse("2026-12-09T00:00:00Z");
    static final UUID REPORTER=UUID.randomUUID(), TARGET=UUID.randomUUID(), CONV=UUID.randomUUID();
    SpamRepository repo;
    SpamSubmissionService service;
    @BeforeEach void setup() {
        repo=mock(SpamRepository.class);
        var manager=mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service=new SpamSubmissionService(repo,manager,Clock.fixed(NOW,ZoneOffset.UTC));
        when(repo.findForUpdate(any())).thenReturn(Optional.empty());
    }
    static AuthenticatedSession session(SessionScope scope, UserRole role) {
        return new AuthenticatedSession(UUID.randomUUID(),REPORTER,"reporter","Reporter","r@demo.local",role,
                AccountStatus.ACTIVE,true,scope,NOW,null,null);
    }
    static SubmitSpamReportRequest request(String reason) {
        return new SubmitSpamReportRequest(UUID.randomUUID(),TARGET,CONV,reason,List.of(
                new SpamEvidenceItemDto(UUID.randomUUID(),TARGET,NOW.minusSeconds(1),"nội dung",true,true,1)));
    }
    @Test void insertsCanonicalFingerprintAndUsesSessionReporter() {
        var req=request("reason");
        var result=service.submit(session(SessionScope.USER_CLIENT,UserRole.USER),req);
        assertTrue(result.created());
        verify(repo).insert(eq(REPORTER),eq(req),aryEq(CanonicalSpamReportEncoder.sha256Fingerprint(
                CanonicalSpamReportEncoder.encodeCanonicalBytes(REPORTER,req))),eq(NOW));
    }
    @Test void rejectsTombstoneBeforeAcceptingPayload() {
        when(repo.isTombstoned(any())).thenReturn(true);
        var ex=assertThrows(ApiException.class,()->service.submit(session(SessionScope.USER_CLIENT,UserRole.USER),request("reason")));
        assertEquals(ErrorCode.RESOURCE_EXPIRED,ex.getErrorCode());
        verify(repo,never()).insert(any(),any(),any(),any());
    }
    @Test void sameIdAndPayloadReturnsOriginalReceiptWithoutRevalidatingSource() {
        var req=request("reason");
        when(repo.findForUpdate(req.id())).thenReturn(Optional.of(stored(req,NOW.minusSeconds(10))));
        var result=service.submit(session(SessionScope.USER_CLIENT,UserRole.USER),req);
        assertFalse(result.created());
        assertEquals(NOW.minusSeconds(10),result.receipt().receivedAt());
        verify(repo,never()).validateSource(any(),any());
    }
    @Test void differentPayloadCannotReuseId() {
        var req=request("reason");var stored=stored(req,NOW);
        when(repo.findForUpdate(req.id())).thenReturn(Optional.of(stored));
        var changed=new SubmitSpamReportRequest(req.id(),TARGET,CONV,"changed",req.evidence());
        assertEquals(ErrorCode.IDEMPOTENCY_CONFLICT,assertThrows(ApiException.class,()->service.submit(
                session(SessionScope.USER_CLIENT,UserRole.USER),changed)).getErrorCode());
    }
    @Test void expiredAtExactly4320HoursArchivesAndNeverRecreates() {
        var req=request("reason");
        when(repo.findForUpdate(req.id())).thenReturn(Optional.of(stored(req,NOW.minus(Duration.ofDays(180)))));
        assertThrows(ApiException.class,()->service.submit(session(SessionScope.USER_CLIENT,UserRole.USER),req));
        verify(repo).archive(eq(req.id()),eq(NOW));
        verify(repo,never()).insert(any(),any(),any(),any());
    }
    @Test void rejectsOversizeAndWrongSelectedSenderAndAdminScope() {
        assertEquals(ErrorCode.PAYLOAD_TOO_LARGE,assertThrows(ApiException.class,()->service.submit(
                session(SessionScope.USER_CLIENT,UserRole.USER),request("x".repeat(1048576)))).getErrorCode());
        var bad=new SubmitSpamReportRequest(UUID.randomUUID(),TARGET,CONV,"reason",List.of(
                new SpamEvidenceItemDto(UUID.randomUUID(),REPORTER,NOW,"bad",true,false,1)));
        assertThrows(ApiException.class,()->service.submit(session(SessionScope.USER_CLIENT,UserRole.USER),bad));
        assertThrows(ApiException.class,()->service.submit(session(SessionScope.ADMIN_APP,UserRole.ADMIN),request("reason")));
    }
    static SpamRepository.Stored stored(SubmitSpamReportRequest req,Instant at) {
        return new SpamRepository.Stored(REPORTER,TARGET,CONV,req.reason(),
                CanonicalSpamReportEncoder.sha256Fingerprint(CanonicalSpamReportEncoder.encodeCanonicalBytes(REPORTER,req)),
                new SpamReportReceiptDto(req.id(),at,SpamReviewStatus.PENDING,null,null,null));
    }
}
