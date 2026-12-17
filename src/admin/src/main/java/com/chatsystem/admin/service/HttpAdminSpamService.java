package com.chatsystem.admin.service;

import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.dto.spam.*;
import com.chatsystem.common.dto.admin.AdminUserDetailDto;
import com.chatsystem.desktop.client.RestApiClient;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import tools.jackson.core.type.TypeReference;

/** Independent Admin spam client; shares authentication, not registry wiring. */
public final class HttpAdminSpamService {
    private static final String PATH="/api/v1/admin/spam-reports";
    private final RestApiClient api;
    public HttpAdminSpamService(RestApiClient api) { this.api=api; }
    public CompletableFuture<OffsetPage<AdminSpamReportListItemDto>> list(LocalDate from,LocalDate to,String username,String email,
            String status,String sortBy,String sortDir,int page) {
        return api.getAsync(listPath(from,to,username,email,status,sortBy,sortDir,page),new TypeReference<>(){});
    }
    static String listPath(LocalDate from,LocalDate to,String username,String email,String status,String sortBy,String sortDir,int page) {
        String path=PATH+"?page="+page+"&size=100&sortBy="+sortBy+"&sortDir="+sortDir;
        if(from!=null) path+="&fromDate="+from;
        if(to!=null) path+="&toDate="+to;
        if(username!=null && !username.isBlank()) path+="&username="+URLEncoder.encode(username,StandardCharsets.UTF_8);
        if(email!=null && !email.isBlank()) path+="&email="+URLEncoder.encode(email.strip(),StandardCharsets.UTF_8);
        if(status!=null && !status.isBlank()) path+="&status="+status;
        return path;
    }
    public CompletableFuture<AdminSpamReportDetailDto> detail(UUID id) { return api.getAsync(PATH+"/"+id,AdminSpamReportDetailDto.class); }
    public CompletableFuture<SpamReportReceiptDto> review(UUID id,String note) {
        return api.postAsync(PATH+"/"+id+"/review",new MarkSpamReportReviewedRequest(note),SpamReportReceiptDto.class);
    }
    public CompletableFuture<AdminUserDetailDto> userDetail(UUID id) { return api.getAsync("/api/v1/admin/users/"+id,AdminUserDetailDto.class); }
    public CompletableFuture<AdminUserDetailDto> lock(UUID reportId,UUID userId) {
        // Always reconcile after a missing response before offering another lock attempt.
        return detail(reportId).thenCompose(report -> {
            if(!report.summary().reportedUser().id().equals(userId)) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("Tài khoản không khớp báo cáo."));
            }
            if(report.summary().reportedUser().status()==com.chatsystem.common.domain.AccountStatus.LOCKED) {
                return userDetail(userId);
            }
            return api.postAsync("/api/v1/admin/users/"+userId+"/lock?spamReportId="+reportId,null,AdminUserDetailDto.class);
        });
    }
}
