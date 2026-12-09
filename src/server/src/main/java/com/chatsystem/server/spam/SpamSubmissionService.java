package com.chatsystem.server.spam;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.*;
import com.chatsystem.common.dto.spam.*;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.auth.AuthenticatedSession;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class SpamSubmissionService {
    private final SpamRepository repo;
    private final TransactionTemplate tx;
    private final Clock clock;
    public SpamSubmissionService(SpamRepository repo, PlatformTransactionManager manager, Clock clock) {
        this.repo=repo; this.tx=new TransactionTemplate(manager); this.clock=clock;
    }
    public record Submission(SpamReportReceiptDto receipt, boolean created) {}
    public Submission submit(AuthenticatedSession session, SubmitSpamReportRequest req) {
        SpamAccess.require(session,SessionScope.USER_CLIENT);
        byte[] canonical;
        try { canonical=CanonicalSpamReportEncoder.encodeCanonicalBytes(session.userId(),req); }
        catch (IllegalArgumentException ex) { throw new ApiException(ErrorCode.VALIDATION_ERROR,"Gói báo cáo không hợp lệ."); }
        if (!CanonicalSpamReportEncoder.fitsSizeLimit(canonical)) {
            throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE,"Gói báo cáo vượt 1 MiB.");
        }
        byte[] fingerprint=CanonicalSpamReportEncoder.sha256Fingerprint(canonical);
        Submission result=tx.execute(status->{
            repo.lockRequest(req.id());
            var existing=repo.findForUpdate(req.id());
            if (repo.isTombstoned(req.id())) return null;
            Instant now=clock.instant();
            if (existing.isPresent()) {
                var old=existing.get();
                if (expired(old.receipt().receivedAt(),now)) { repo.archive(req.id(),now); return null; }
                if (!old.reporterId().equals(session.userId()) || !MessageDigest.isEqual(old.fingerprint(),fingerprint)) {
                    throw new ApiException(ErrorCode.IDEMPOTENCY_CONFLICT,"Mã báo cáo đã dùng cho gói khác.");
                }
                return new Submission(submissionReceipt(req.id(),old.receipt().receivedAt()),false);
            }
            validateMetadata(req,now);
            repo.validateSource(session.userId(),req);
            repo.insert(session.userId(),req,fingerprint,now);
            return new Submission(submissionReceipt(req.id(),now),true);
        });
        // Throw outside the transaction so expiry archival/tombstone are committed.
        if (result == null) throw new ApiException(ErrorCode.RESOURCE_EXPIRED,"Báo cáo không còn khả dụng.");
        return result;
    }
    static boolean expired(Instant received,Instant now) { return !now.isBefore(received.plus(Duration.ofDays(180))); }
    static SpamReportReceiptDto submissionReceipt(UUID id,Instant received) {
        return new SpamReportReceiptDto(id,received,SpamReviewStatus.PENDING,null,null,null);
    }
    private static void validateMetadata(SubmitSpamReportRequest req,Instant now) {
        int[] orders=req.evidence().stream().mapToInt(SpamEvidenceItemDto::displayOrder).sorted().toArray();
        for(int i=0;i<orders.length;i++) {
            var item=req.evidence().get(i);
            if (orders[i]!=i+1 || (item.selected() && !item.senderUserId().equals(req.reportedUserId()))
                    || item.messageCreatedAt().isAfter(now) || item.messageCreatedAt().getNano()%1000!=0
                    || item.contentPlain().indexOf('\0')>=0 || req.reason().indexOf('\0')>=0) {
                throw new ApiException(ErrorCode.VALIDATION_ERROR,"Metadata bằng chứng không hợp lệ.");
            }
        }
    }
}
