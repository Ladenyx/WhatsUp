package com.chatsystem.server.admin;

import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.dto.admin.AdminLoginHistoryItemDto;
import java.util.UUID;

/** Persistence port for per-user ({@code A-05}) and system-wide ({@code A-07}) login history queries. */
public interface AdminLoginLogRepository {
    CursorPage<AdminLoginHistoryItemDto> findByUserId(UUID userId, int limit, LoginLogCursor cursor);

    CursorPage<AdminLoginHistoryItemDto> findAll(int limit, LoginLogCursor cursor);
}
