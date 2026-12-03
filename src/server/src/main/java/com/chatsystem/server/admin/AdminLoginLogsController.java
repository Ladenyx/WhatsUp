package com.chatsystem.server.admin;

import com.chatsystem.common.api.ApiHeaders;
import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.dto.admin.AdminLoginHistoryItemDto;
import java.util.Objects;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Exposes system-wide chronological login logs for Admin App ({@code A-07}). */
@RestController
@RequestMapping(ApiHeaders.API_V1_PREFIX + "/admin/login-logs")
public class AdminLoginLogsController {
    private final AdminUserService adminUserService;

    public AdminLoginLogsController(AdminUserService adminUserService) {
        this.adminUserService = Objects.requireNonNull(adminUserService, "adminUserService");
    }

    @GetMapping
    public CursorPage<AdminLoginHistoryItemDto> listGlobalLogs(
            @RequestParam(required = false, defaultValue = "50") int limit,
            @RequestParam(required = false) String cursor
    ) {
        return adminUserService.listGlobalLoginLogs(limit, cursor);
    }
}
