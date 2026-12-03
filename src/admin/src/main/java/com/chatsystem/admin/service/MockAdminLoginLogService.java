package com.chatsystem.admin.service;

import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.dto.admin.AdminLoginHistoryItemDto;
import com.chatsystem.desktop.mock.MockData;
import com.chatsystem.desktop.mock.model.MockLoginLog;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Deterministic offline mock implementation backed by {@link MockData}. */
public final class MockAdminLoginLogService implements AdminLoginLogService {
    private final List<AdminLoginHistoryItemDto> events;

    public MockAdminLoginLogService() {
        MockData data = MockData.create();
        this.events = data.loginLogs().stream()
                .sorted(Comparator.comparing(MockLoginLog::loggedInAt).reversed())
                .map(log -> MockAdminUserManagementService.toLoginHistoryDto(log, data.user(log.userId())))
                .toList();
    }

    @Override
    public CompletableFuture<CursorPage<AdminLoginHistoryItemDto>> listGlobalLogs(int limit, String cursor) {
        return CompletableFuture.completedFuture(new CursorPage<>(events, null, false));
    }

    @Override
    public boolean isLiveBackend() {
        return false;
    }
}
