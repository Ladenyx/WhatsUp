package com.chatsystem.admin.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chatsystem.common.api.ComparisonOperator;
import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.api.SortDirection;
import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.domain.Gender;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.domain.UserRole;
import com.chatsystem.common.dto.admin.ActivityMetric;
import com.chatsystem.common.dto.admin.AdminActivityRowDto;
import com.chatsystem.common.dto.admin.AdminCreateUserRequest;
import com.chatsystem.common.dto.admin.AdminCreateUserResponse;
import com.chatsystem.common.dto.admin.AdminFriendNetworkResponse;
import com.chatsystem.common.dto.admin.AdminFriendNetworkRowDto;
import com.chatsystem.common.dto.admin.AdminLoginHistoryItemDto;
import com.chatsystem.common.dto.admin.AdminMonthlySeriesDto;
import com.chatsystem.common.dto.admin.AdminOverviewDto;
import com.chatsystem.common.dto.admin.AdminRegistrationRowDto;
import com.chatsystem.common.dto.admin.AdminResetPasswordRequest;
import com.chatsystem.common.dto.admin.AdminUpdateUserRequest;
import com.chatsystem.common.dto.admin.AdminUserDetailDto;
import com.chatsystem.common.dto.admin.AdminUserFriendDto;
import com.chatsystem.common.dto.admin.MonthlyCountPointDto;
import com.chatsystem.desktop.client.ClientConfig;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class HttpAdminServicesTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void httpUserManagementAndLoginLogServicesRoundTripContracts() throws IOException {
        UUID userId = UUID.randomUUID();
        AdminUserDetailDto activeDetail = new AdminUserDetailDto(
                userId, "minhan_01", "Nguyễn Minh An", "minhan@example.test", "TP.HCM",
                LocalDate.of(2002, 5, 10), Gender.MALE, UserRole.USER, AccountStatus.ACTIVE,
                null, true, Instant.parse("2026-11-01T01:00:00Z"), null, null, 1
        );
        AdminCreateUserResponse createResponse = new AdminCreateUserResponse(
                activeDetail, false, "Chưa cấu hình tài khoản SMTP trên máy chủ."
        );
        CursorPage<AdminLoginHistoryItemDto> historyPage = new CursorPage<>(
                List.of(new AdminLoginHistoryItemDto(
                        UUID.randomUUID(), userId, "minhan_01", "Nguyễn Minh An",
                        Instant.parse("2026-11-28T03:00:00Z"), SessionScope.USER_CLIENT
                )),
                "next-cur+1",
                true
        );
        OffsetPage<AdminUserFriendDto> friendPage = OffsetPage.of(
                List.of(new AdminUserFriendDto(
                        UUID.randomUUID(), "baochau_02", "Trần Bảo Châu",
                        AccountStatus.ACTIVE, Instant.parse("2026-11-05T02:00:00Z")
                )),
                0,
                50,
                1
        );

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/admin/users", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            String rawQuery = exchange.getRequestURI().getRawQuery();
            if ("POST".equals(method) && path.equals("/api/v1/admin/users")) {
                writeJson(exchange, 201, createResponse);
            } else if ("GET".equals(method) && path.equals("/api/v1/admin/users/" + userId)) {
                writeJson(exchange, 200, activeDetail);
            } else if ("PATCH".equals(method) && path.equals("/api/v1/admin/users/" + userId)) {
                writeJson(exchange, 200, activeDetail);
            } else if ("POST".equals(method) && path.equals("/api/v1/admin/users/" + userId + "/lock")) {
                writeJson(exchange, 200, activeDetail);
            } else if ("POST".equals(method) && path.equals("/api/v1/admin/users/" + userId + "/unlock")) {
                writeJson(exchange, 200, activeDetail);
            } else if ("POST".equals(method) && path.equals("/api/v1/admin/users/" + userId + "/soft-delete")) {
                Instant deletedAt = Instant.parse("2026-11-28T05:00:00Z");
                writeJson(exchange, 200, new AdminUserDetailDto(
                        userId, "minhan_01", "Nguyễn Minh An", "minhan@example.test", "TP.HCM",
                        LocalDate.of(2002, 5, 10), Gender.MALE, UserRole.USER, AccountStatus.DELETED,
                        AccountStatus.ACTIVE, true, activeDetail.createdAt(), deletedAt,
                        deletedAt.plus(Duration.ofDays(30)), 1
                ));
            } else if ("POST".equals(method) && path.equals("/api/v1/admin/users/" + userId + "/restore")) {
                writeJson(exchange, 200, activeDetail);
            } else if ("POST".equals(method) && path.equals("/api/v1/admin/users/" + userId + "/reset-password")) {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                assertTrue(body.contains("minhan@example.test"));
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
            } else if ("GET".equals(method) && path.equals("/api/v1/admin/users/" + userId + "/login-history")) {
                assertTrue(rawQuery.contains("limit=20"));
                assertTrue(rawQuery.contains("cursor=c%2B1"));
                writeJson(exchange, 200, historyPage);
            } else if ("GET".equals(method) && path.equals("/api/v1/admin/users/" + userId + "/friends")) {
                assertEquals("page=0&size=50", rawQuery);
                writeJson(exchange, 200, friendPage);
            } else {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
            }
        });
        server.createContext("/api/v1/admin/login-logs", exchange -> {
            assertEquals("limit=50&cursor=cur%3D2", exchange.getRequestURI().getRawQuery());
            writeJson(exchange, 200, new CursorPage<>(
                    List.of(new AdminLoginHistoryItemDto(
                            UUID.randomUUID(), null, null, null,
                            Instant.parse("2026-11-28T02:00:00Z"), SessionScope.USER_CLIENT
                    )),
                    null,
                    false
            ));
        });
        server.start();
        try {
            ClientConfig config = new ClientConfig(
                    URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                    Duration.ofSeconds(3),
                    Duration.ofSeconds(5),
                    null,
                    null
            );
            AdminServiceRegistry registry = AdminServiceRegistry.live(config);
            AdminUserManagementService users = registry.adminUserManagementService();
            AdminLoginLogService logs = registry.adminLoginLogService();
            assertTrue(users.isLiveBackend());
            assertTrue(logs.isLiveBackend());

            assertEquals(createResponse, users.createUser(new AdminCreateUserRequest(
                    "minhan_01", "Nguyễn Minh An", "minhan@example.test", "TP.HCM",
                    LocalDate.of(2002, 5, 10), Gender.MALE
            )).join());
            assertEquals(activeDetail, users.getUserDetail(userId).join());
            assertEquals(activeDetail, users.updateUser(userId, new AdminUpdateUserRequest(
                    "Nguyễn Minh An", "minhan@example.test", "TP.HCM",
                    LocalDate.of(2002, 5, 10), Gender.MALE
            )).join());
            assertEquals(activeDetail, users.lockUser(userId).join());
            assertEquals(activeDetail, users.unlockUser(userId).join());
            assertEquals(AccountStatus.DELETED, users.softDeleteUser(userId).join().status());
            assertEquals(AccountStatus.ACTIVE, users.restoreUser(userId).join().status());
            assertNull(users.resetPassword(userId, new AdminResetPasswordRequest("minhan@example.test")).join());
            assertEquals(historyPage, users.getUserLoginHistory(userId, 20, "c+1").join());
            assertEquals(friendPage, users.getUserFriends(userId, 0, 50).join());

            CursorPage<AdminLoginHistoryItemDto> global = logs.listGlobalLogs(50, "cur=2").join();
            assertFalse(global.hasMore());
            assertNull(global.items().getFirst().username());
        } finally {
            server.stop(0);
        }
    }

    private static void writeJson(HttpExchange exchange, int status, Object payload) throws IOException {
        byte[] bytes = JSON.writeValueAsBytes(payload);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    @Test
    void httpAnalyticsServiceRoundTripsOverviewAndRegistrations() throws IOException {
        LocalDate asOf = LocalDate.of(2026, 12, 3);
        List<MonthlyCountPointDto> twelve = java.util.stream.IntStream.rangeClosed(1, 12)
                .mapToObj(m -> new MonthlyCountPointDto(2026, m, m == 12 ? 3 : 0))
                .toList();
        AdminOverviewDto expectedOverview = new AdminOverviewDto(
                6, 1, 2, 0, 2026, asOf, twelve, twelve, List.of(), List.of()
        );
        OffsetPage<AdminRegistrationRowDto> expectedRegs = OffsetPage.of(
                List.of(new AdminRegistrationRowDto(
                        UUID.randomUUID(), UUID.randomUUID(), "user01", "Nguyễn Minh An",
                        "minhan@whatsup.local", AccountStatus.ACTIVE, Instant.parse("2026-12-01T00:00:00Z")
                )),
                0, 25, 1
        );
        AdminMonthlySeriesDto expectedMonthly = new AdminMonthlySeriesDto(2026, asOf, List.of(2026), twelve);
        AdminFriendNetworkResponse expectedNetwork = new AdminFriendNetworkResponse(
                5, 4, OffsetPage.of(List.of(new AdminFriendNetworkRowDto(
                        UUID.randomUUID(), "user01", "Nguyễn Minh An", Instant.parse("2026-11-01T00:00:00Z"), 2, 3
                )), 0, 25, 1)
        );
        OffsetPage<AdminActivityRowDto> expectedActivity = OffsetPage.of(
                List.of(new AdminActivityRowDto(
                        UUID.randomUUID(), UUID.randomUUID(), "user01", "Nguyễn Minh An",
                        Instant.parse("2026-11-01T00:00:00Z"), 3, 2, 1
                )),
                0, 25, 1
        );

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/admin/overview", exchange -> writeJson(exchange, 200, expectedOverview));
        server.createContext("/api/v1/admin/analytics/registrations/monthly",
                exchange -> writeJson(exchange, 200, expectedMonthly));
        server.createContext("/api/v1/admin/analytics/registrations", exchange -> {
            assertTrue(exchange.getRequestURI().getRawQuery().contains("from=2026-11-01"));
            assertTrue(exchange.getRequestURI().getRawQuery().contains("name=An"));
            writeJson(exchange, 200, expectedRegs);
        });
        server.createContext("/api/v1/admin/analytics/friend-network/monthly",
                exchange -> writeJson(exchange, 200, expectedMonthly));
        server.createContext("/api/v1/admin/analytics/friend-network", exchange -> {
            assertTrue(exchange.getRequestURI().getRawQuery().contains("directFriendsOp=GT"));
            assertTrue(exchange.getRequestURI().getRawQuery().contains("directFriendsValue=0"));
            writeJson(exchange, 200, expectedNetwork);
        });
        server.createContext("/api/v1/admin/analytics/activity/monthly",
                exchange -> writeJson(exchange, 200, expectedMonthly));
        server.createContext("/api/v1/admin/analytics/activity", exchange -> {
            assertTrue(exchange.getRequestURI().getRawQuery().contains("metric=GROUPS_CHATTED"));
            assertTrue(exchange.getRequestURI().getRawQuery().contains("metricOp=GT"));
            assertTrue(exchange.getRequestURI().getRawQuery().contains("metricValue=0"));
            writeJson(exchange, 200, expectedActivity);
        });
        server.start();
        try {
            ClientConfig config = new ClientConfig(
                    URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                    Duration.ofSeconds(3), Duration.ofSeconds(5), null, null
            );
            AdminAnalyticsService analytics = AdminServiceRegistry.live(config).adminAnalyticsService();
            assertTrue(analytics.isLiveBackend());
            assertEquals(expectedOverview, analytics.getOverview(2026).join());
            assertEquals(expectedRegs, analytics.listRegistrations(
                    LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 3), "An", "createdAt", SortDirection.DESC, 0, 25
            ).join());
            assertEquals(expectedMonthly, analytics.getMonthlyRegistrations(2026).join());
            assertEquals(expectedNetwork, analytics.listFriendNetwork(
                    "An", ComparisonOperator.GT, 0, "fullName", SortDirection.ASC, 0, 25
            ).join());
            assertEquals(expectedMonthly, analytics.getMonthlyFriendAcceptances(2026).join());
            assertEquals(expectedActivity, analytics.listActivity(
                    LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 3), "An",
                    ActivityMetric.GROUPS_CHATTED, ComparisonOperator.GT, 0, "createdAt", SortDirection.DESC, 0, 25
            ).join());
            assertEquals(expectedMonthly, analytics.getMonthlyActiveUsers(2026).join());
        } finally {
            server.stop(0);
        }
    }
}
