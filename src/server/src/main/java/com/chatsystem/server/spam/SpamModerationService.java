package com.chatsystem.server.spam;

import com.chatsystem.common.api.*;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.dto.spam.*;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.auth.AuthenticatedSession;
import com.chatsystem.server.admin.AdminUserService;
import java.time.*;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class SpamModerationService {
    private final SpamRepository repo;
    private final AdminUserService users;
    private final TransactionTemplate tx;
    private final Clock clock;
    public SpamModerationService(SpamRepository repo,AdminUserService users,PlatformTransactionManager manager,Clock clock) {
        this.repo=repo;this.users=users;this.tx=new TransactionTemplate(manager);this.clock=clock;
    }
    public OffsetPage<AdminSpamReportListItemDto> list(AuthenticatedSession session,SpamReportQuery query) {
        SpamAccess.require(session,SessionScope.ADMIN_APP);
        return repo.list(query,clock.instant());
    }
    public AdminSpamReportDetailDto detail(AuthenticatedSession session,UUID id) {
        SpamAccess.require(session,SessionScope.ADMIN_APP);
        var detail=tx.execute(status->{
            var stored=available(id);
            return stored==null?null:repo.detail(stored);
        });
        if(detail==null) throw expired();
        return detail;
    }
    private SpamRepository.Stored available(UUID id) {
        repo.lockRequest(id);
        var stored=repo.findForUpdate(id);
        if(stored.isEmpty()) {
            if(repo.isTombstoned(id)) return null;
            throw new ApiException(ErrorCode.NOT_FOUND,"Không tìm thấy báo cáo.");
        }
        if(SpamSubmissionService.expired(stored.get().receipt().receivedAt(),clock.instant())) {
            repo.archive(id,clock.instant());return null;
        }
        return stored.get();
    }
    private static ApiException expired() { return new ApiException(ErrorCode.RESOURCE_EXPIRED,"Báo cáo không còn khả dụng."); }
}
