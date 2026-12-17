package com.chatsystem.server.spam;

import com.chatsystem.common.api.*;
import com.chatsystem.common.domain.SpamReviewStatus;
import com.chatsystem.common.dto.spam.*;
import com.chatsystem.server.auth.AuthenticatedSession;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
public class SpamModerationController {
    private final SpamModerationService service;
    public SpamModerationController(SpamModerationService service) { this.service=service; }
    @GetMapping("/api/v1/admin/spam-reports")
    public OffsetPage<AdminSpamReportListItemDto> list(
            @RequestAttribute("com.chatsystem.server.auth.AuthenticatedSession.CURRENT") AuthenticatedSession session,
            @RequestParam(required=false) LocalDate fromDate,@RequestParam(required=false) LocalDate toDate,
            @RequestParam(required=false) String username,@RequestParam(required=false) String email,
            @RequestParam(required=false) SpamReviewStatus status,
            @RequestParam(defaultValue="receivedAt") String sortBy,@RequestParam(defaultValue="DESC") String sortDir,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size) {
        return service.list(session,new SpamReportQuery(fromDate,toDate,username,email,status,sortBy,sortDir,page,size));
    }
    @GetMapping("/api/v1/admin/spam-reports/{reportId}")
    public AdminSpamReportDetailDto detail(
            @RequestAttribute("com.chatsystem.server.auth.AuthenticatedSession.CURRENT") AuthenticatedSession session,
            @PathVariable UUID reportId) { return service.detail(session,reportId); }

    @PostMapping("/api/v1/admin/spam-reports/{reportId}/review")
    public SpamReportReceiptDto review(
            @RequestAttribute("com.chatsystem.server.auth.AuthenticatedSession.CURRENT") AuthenticatedSession session,
            @PathVariable UUID reportId,@RequestBody MarkSpamReportReviewedRequest request) {
        return service.review(session,reportId,request);
    }
    @PostMapping(value="/api/v1/admin/users/{userId}/lock",params="spamReportId")
    public com.chatsystem.common.dto.admin.AdminUserDetailDto lockReportedUser(
            @RequestAttribute("com.chatsystem.server.auth.AuthenticatedSession.CURRENT") AuthenticatedSession session,
            @PathVariable UUID userId,@RequestParam UUID spamReportId) {
        return service.lockReportedUser(session,spamReportId,userId);
    }
}
