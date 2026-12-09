package com.chatsystem.user.service;

import com.chatsystem.common.dto.spam.*;
import com.chatsystem.desktop.client.*;
import com.chatsystem.desktop.mock.model.MockMessage;
import com.chatsystem.user.messaging.ConversationCatalog;
import com.chatsystem.user.service.model.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/** Builds evidence only from the caller's local, decrypted catalog. Never fetches chat history. */
public final class HttpSpamReportService implements SpamReportService {
    private static final DateTimeFormatter TIME=DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm")
            .withZone(ZoneId.of("Asia/Ho_Chi_Minh"));
    private final RestApiClient api;
    private final ClientSessionStore sessions;
    private final ConversationCatalog local;
    private ReportPreparation prepared;
    private SubmitSpamReportRequest submission;
    private String ownerToken;
    private boolean attempted;

    public HttpSpamReportService(RestApiClient api,ClientSessionStore sessions,ConversationCatalog local) {
        this.api=api;this.sessions=sessions;this.local=local;
    }
    private UUID reporter() {
        var user=sessions.sessionInfo().orElseThrow(()->new IllegalArgumentException("Cần đăng nhập lại.")).user();
        if(!user.id().toString().equals(local.currentUserId())) throw new IllegalArgumentException("Tài khoản đang đăng nhập không khớp dữ liệu hội thoại local.");
        return user.id();
    }
    private static UUID uuid(String id) {
        try {return UUID.fromString(id);}
        catch(RuntimeException ex) {throw new IllegalArgumentException("Hội thoại thật chưa được kết nối.");}
    }
    private List<MockMessage> eligible(String conversationId) {
        uuid(conversationId);reporter();
        return local.messagesFor(conversationId).stream().filter(m->conversationId.equals(m.conversationId()))
                .filter(m->m.acceptedByServer() && m.state()!=MockMessage.State.RECALLED && m.text()!=null && !m.text().isEmpty())
                .sorted(Comparator.comparing(MockMessage::sentAt).thenComparing(MockMessage::id)).toList();
    }
    @Override public List<TargetUserOption> getTargetUserOptions(String conversationId) {
        String reporter=reporter().toString();
        return eligible(conversationId).stream().map(MockMessage::senderId).filter(id->!id.equals(reporter)).distinct()
                .map(id->new TargetUserOption(id,local.user(id).fullName())).toList();
    }
    @Override public Optional<String> resolveTargetUserId(String conversationId,List<String> ids) {
        return eligible(conversationId).stream().filter(m->ids.contains(m.id()) && !m.senderId().equals(reporter().toString()))
                .map(MockMessage::senderId).findFirst();
    }
    private ReportMessageItem messageItem(MockMessage m,String target) {
        return new ReportMessageItem(m.id(),m.senderId(),local.user(m.senderId()).fullName(),TIME.format(m.sentAt()),m.text(),m.senderId().equals(target));
    }
    @Override public List<ReportMessageItem> getEligibleMessages(String conversationId,String target) {
        uuid(target);
        return eligible(conversationId).stream().filter(m->m.senderId().equals(target)).map(m->messageItem(m,target)).toList();
    }
    @Override public ReportPreparation prepareReport(String conversationId,String title,String target,String targetName,String reason,Set<String> selectedIds) {
        UUID reporter=reporter();uuid(target);
        if(selectedIds==null || selectedIds.isEmpty() || selectedIds.size()>20) throw new IllegalArgumentException("Chọn từ 1 đến 20 tin.");
        var valid=eligible(conversationId);
        var selected=valid.stream().filter(m->selectedIds.contains(m.id()) && m.senderId().equals(target)).toList();
        if(selected.size()!=selectedIds.size()) throw new IllegalArgumentException("Tin đã thay đổi. Hãy chọn lại bằng chứng.");
        var contextIds=valid.subList(Math.max(0,valid.size()-30),valid.size()).stream().map(MockMessage::id).collect(Collectors.toSet());
        List<SpamEvidenceItemDto> evidence=new ArrayList<>();
        List<ReportEvidenceItem> display=new ArrayList<>();
        int overlap=0;
        for(var m:valid) {
            boolean isSelected=selectedIds.contains(m.id()),isContext=contextIds.contains(m.id());
            if(!isSelected && !isContext) continue;
            if(isSelected && isContext) overlap++;
            String label=isSelected?(isContext?"Báo cáo + Ngữ cảnh":"Tin được báo cáo"):"Ngữ cảnh";
            evidence.add(new SpamEvidenceItemDto(uuid(m.id()),uuid(m.senderId()),m.sentAt(),m.text(),isSelected,isContext,evidence.size()+1));
            display.add(new ReportEvidenceItem(m.id(),local.user(m.senderId()).fullName(),TIME.format(m.sentAt()),label,m.text()));
        }
        var request=new SubmitSpamReportRequest(UUID.randomUUID(),uuid(target),uuid(conversationId),reason,evidence);
        if(!CanonicalSpamReportEncoder.fitsSizeLimit(CanonicalSpamReportEncoder.encodeCanonicalBytes(reporter,request))) {
            throw new IllegalArgumentException("Gói báo cáo vượt 1 MiB. Hãy điều chỉnh rồi xem trước lại.");
        }
        prepared=new ReportPreparation(conversationId,title,target,targetName,reason,selected.stream().map(m->messageItem(m,target)).toList(),
                List.copyOf(display),selected.size(),contextIds.size(),overlap,evidence.size(),
                "Toàn bộ bằng chứng và lý do sẽ gửi dưới dạng bản rõ tới Admin, kể cả từ nhóm E2EE.");
        submission=request;ownerToken=sessions.sessionToken().orElseThrow();attempted=false;
        return prepared;
    }
    SubmitSpamReportRequest submissionFor(ReportPreparation preparation) {
        if(preparation!=prepared || submission==null) throw new IllegalArgumentException("Hãy xem trước lại bằng chứng.");
        return submission;
    }
    @Override public CompletableFuture<ReportReceipt> submitReportAsync(ReportPreparation preparation) {
        var request=submissionFor(preparation);
        if(!Objects.equals(ownerToken,sessions.sessionToken().orElse(null))) return CompletableFuture.failedFuture(new IllegalArgumentException("Phiên đã thay đổi."));
        if(!attempted) {
            var valid=eligible(preparation.conversationId());
            boolean changed=request.evidence().stream().anyMatch(e->valid.stream().noneMatch(m->m.id().equals(e.sourceMessageId().toString())
                    && m.senderId().equals(e.senderUserId().toString()) && m.sentAt().equals(e.messageCreatedAt()) && m.text().equals(e.contentPlain())));
            if(changed) return CompletableFuture.failedFuture(new IllegalArgumentException("Tin đã thay đổi. Hãy xem trước lại."));
        }
        attempted=true;
        return api.postAsync("/api/v1/spam-reports",request,SpamReportReceiptDto.class).thenApply(receipt->
                new ReportReceipt(receipt.reportId().toString(),TIME.format(receipt.receivedAt()),receipt.reviewStatus().name()));
    }
    @Override public ReportReceipt submitReport(ReportPreparation preparation) { return submitReportAsync(preparation).join(); }
}
