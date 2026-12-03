package com.chatsystem.admin.service;

import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.dto.admin.AdminLoginHistoryItemDto;
import java.util.concurrent.CompletableFuture;

/** Admin App boundary for system-wide chronological login logs ({@code A-07}). */
public interface AdminLoginLogService {
    CompletableFuture<CursorPage<AdminLoginHistoryItemDto>> listGlobalLogs(int limit, String cursor);

    boolean isLiveBackend();
}
