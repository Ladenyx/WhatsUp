package com.chatsystem.admin.controller.spam;

import com.chatsystem.admin.mock.SpamModerationPreview;
import com.chatsystem.common.dto.spam.*;
import com.chatsystem.desktop.mock.model.*;
import java.util.*;

/** Adapts live DTOs into the existing V1 display records; no mock fallback in live mode. */
final class SpamReportViewData {
    private final SpamModerationPreview offline=new SpamModerationPreview();
    private final Map<String,MockUser> users=new HashMap<>();
    private final Map<String,SpamModerationPreview.Review> reviews=new HashMap<>();
    private boolean live;
    void setLive(boolean live) { this.live=live;clear(); }
    void clearReviews() { reviews.clear(); }
    void clear() { users.clear();reviews.clear(); }
    List<MockSpamReport> reports() { return live?List.of():offline.reports(); }
    MockUser user(String id) {
        if(!live) return offline.user(id);
        return Objects.requireNonNull(users.get(id),"Missing snapshot user");
    }
    Optional<MockConversation> conversation(String id) {return live?Optional.empty():offline.conversation(id);}
    SpamModerationPreview.Review review(MockSpamReport report) {return live?reviews.get(report.id()):offline.review(report);}
    MockSpamReport.Status status(MockSpamReport report) {return live?report.status():offline.status(report);}
    void markReviewed(MockSpamReport report,String note) {if(!live) offline.markReviewed(report,note);}
    MockUser.Status accountStatus(MockUser user) {return live?user.status():offline.accountStatus(user);}
    boolean canLockReportedAccount(MockSpamReport report) {
        if(!live) return offline.canLockReportedAccount(report);
        var user=user(report.reportedUserId());
        return user.role()==MockUser.Role.USER && user.status()==MockUser.Status.ACTIVE;
    }
    boolean lockReportedAccount(MockSpamReport report) {return !live && offline.lockReportedAccount(report);}
    private void put(SpamReportUserDto user) {
        users.put(user.id().toString(),new MockUser(user.id().toString(),user.username(),user.fullName(),"","",Optional.empty(),
                MockUser.Gender.UNSPECIFIED,MockUser.Role.valueOf(user.role().name()),MockUser.Status.valueOf(user.status().name()),
                MockUser.Presence.OFFLINE,java.time.Instant.EPOCH,Optional.empty()));
    }
    MockSpamReport summary(AdminSpamReportListItemDto dto) {
        put(dto.reporter());put(dto.reportedUser());
        return new MockSpamReport(dto.reportId().toString(),dto.reporter().id().toString(),dto.reportedUser().id().toString(),
                "","",dto.receivedAt(),MockSpamReport.Status.valueOf(dto.reviewStatus().name()),List.of());
    }
    MockSpamReport detail(AdminSpamReportDetailDto dto) {
        var summary=summary(dto.summary());dto.senders().forEach(this::put);
        if(dto.receipt().reviewedAt()!=null) reviews.put(summary.id(),new SpamModerationPreview.Review(
                dto.receipt().reviewedAt(),dto.receipt().reviewNote()));
        var evidence=dto.evidence().stream().map(item->new MockSpamReport.Evidence(new MockMessage(item.sourceMessageId().toString(),
                dto.conversationId().toString(),item.senderUserId().toString(),item.contentPlain(),item.messageCreatedAt(),
                MockMessage.State.STORED),item.selected(),item.context())).toList();
        return new MockSpamReport(summary.id(),summary.reporterId(),summary.reportedUserId(),dto.conversationId().toString(),
                dto.reason(),summary.createdAt(),summary.status(),evidence);
    }
}
