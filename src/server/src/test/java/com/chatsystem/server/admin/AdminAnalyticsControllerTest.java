package com.chatsystem.server.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.chatsystem.common.api.ApiError;
import com.chatsystem.common.api.ApiHeaders;
import com.chatsystem.common.api.ComparisonOperator;
import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.api.SortDirection;
import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.domain.SpamReviewStatus;
import com.chatsystem.common.domain.UserRole;
import com.chatsystem.common.dto.admin.ActivityMetric;
import com.chatsystem.common.dto.admin.AdminActivityRowDto;
import com.chatsystem.common.dto.admin.AdminFriendNetworkResponse;
import com.chatsystem.common.dto.admin.AdminFriendNetworkRowDto;
import com.chatsystem.common.dto.admin.AdminLoginHistoryItemDto;
import com.chatsystem.common.dto.admin.AdminMonthlySeriesDto;
import com.chatsystem.common.dto.admin.AdminOverviewDto;
import com.chatsystem.common.dto.admin.AdminRecentSpamReportDto;
import com.chatsystem.common.dto.admin.AdminRegistrationRowDto;
import com.chatsystem.common.dto.admin.MonthlyCountPointDto;
import com.chatsystem.server.auth.AuthenticatedSession;
import com.chatsystem.server.auth.SessionRepository;
import com.chatsystem.server.auth.SessionTokenHasher;
import com.chatsystem.server.socket.PresenceRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"chatsystem.socket.port=0"}
)
class AdminAnalyticsControllerTest {
    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private DataSource dataSource;

    @MockitoBean
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private SessionRepository sessionRepository;

    @MockitoBean
    private PresenceRepository presenceRepository;

    @MockitoBean
    private AdminAnalyticsRepository analyticsRepository;

    @MockitoBean
    private AdminLoginLogRepository loginLogRepository;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void overviewAndRegistrationEndpointsReturnContractsAndValidateInputs() throws Exception {
        String adminToken = stubAdminSession();
        int year = 2026;
        List<MonthlyCountPointDto> regSeries = twelveMonths(year, 2);
        List<MonthlyCountPointDto> activeSeries = twelveMonths(year, 1);
        Instant now = Instant.parse("2026-12-03T08:00:00Z");

        when(analyticsRepository.countUsers()).thenReturn(6L);
        when(analyticsRepository.countGroups()).thenReturn(2L);
        when(analyticsRepository.countPendingSpamReports()).thenReturn(1L);
        when(analyticsRepository.findMonthlyRegistrations(year)).thenReturn(regSeries);
        when(analyticsRepository.findMonthlyActiveUsers(year)).thenReturn(activeSeries);
        when(analyticsRepository.findAvailableRegistrationYears(any(Integer.class))).thenReturn(List.of(2025, 2026));
        when(analyticsRepository.findRecentSpamReports(3)).thenReturn(List.of(
                new AdminRecentSpamReportDto(
                        UUID.randomUUID(), UUID.randomUUID(), "user02",
                        UUID.randomUUID(), "user01", now, SpamReviewStatus.PENDING
                )
        ));
        when(loginLogRepository.findAll(3, null)).thenReturn(new CursorPage<>(
                List.of(new AdminLoginHistoryItemDto(
                        UUID.randomUUID(), UUID.randomUUID(), "sysadmin", "Quản Trị", now, SessionScope.ADMIN_APP
                )),
                null,
                false
        ));

        HttpResponse<String> overviewRes = get("/api/v1/admin/overview?year=2026", adminToken);
        assertThat(overviewRes.statusCode()).isEqualTo(200);
        AdminOverviewDto overview = objectMapper.readValue(overviewRes.body(), AdminOverviewDto.class);
        assertThat(overview.totalUsers()).isEqualTo(6L);
        assertThat(overview.totalGroups()).isEqualTo(2L);
        assertThat(overview.pendingSpamReports()).isEqualTo(1L);
        assertThat(overview.monthlyRegistrations()).hasSize(12);
        assertThat(overview.recentSpamReports()).hasSize(1);
        assertThat(overview.recentLogins()).hasSize(1);

        UUID accountKey = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        OffsetPage<AdminRegistrationRowDto> expectedPage = OffsetPage.of(
                List.of(new AdminRegistrationRowDto(
                        accountKey, userId, "user01", "Nguyễn Minh An",
                        "minhan@whatsup.local", AccountStatus.ACTIVE, now
                )),
                0,
                25,
                1
        );
        when(analyticsRepository.findRegistrations(
                eq(LocalDate.of(2026, 11, 1)),
                eq(LocalDate.of(2026, 12, 3)),
                eq("An"),
                eq(AdminUserSortField.FULL_NAME),
                eq(SortDirection.ASC),
                eq(0),
                eq(25)
        )).thenReturn(expectedPage);

        HttpResponse<String> regRes = get(
                "/api/v1/admin/analytics/registrations?from=2026-11-01&to=2026-12-03&name=An&sortBy=fullName&sortDir=ASC&page=0&size=25",
                adminToken
        );
        assertThat(regRes.statusCode()).isEqualTo(200);
        OffsetPage<AdminRegistrationRowDto> actualPage = objectMapper.readValue(
                regRes.body(),
                new TypeReference<OffsetPage<AdminRegistrationRowDto>>() {}
        );
        assertThat(actualPage).isEqualTo(expectedPage);

        HttpResponse<String> badRange = get(
                "/api/v1/admin/analytics/registrations?from=2026-12-10&to=2026-12-01",
                adminToken
        );
        assertThat(badRange.statusCode()).isEqualTo(400);
        assertThat(objectMapper.readValue(badRange.body(), ApiError.class).code())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);

        HttpResponse<String> monthlyRes = get("/api/v1/admin/analytics/registrations/monthly?year=2026", adminToken);
        assertThat(monthlyRes.statusCode()).isEqualTo(200);
        AdminMonthlySeriesDto monthly = objectMapper.readValue(monthlyRes.body(), AdminMonthlySeriesDto.class);
        assertThat(monthly.year()).isEqualTo(2026);
        assertThat(monthly.points()).hasSize(12);
        assertThat(monthly.availableYears()).containsExactly(2025, 2026);

        // Reject USER_CLIENT scope
        String userToken = "user-scope-analytics";
        when(sessionRepository.findByTokenHash(SessionTokenHasher.sha256Hex(userToken))).thenReturn(Optional.of(
                new AuthenticatedSession(
                        UUID.randomUUID(), UUID.randomUUID(), "user01", "An", "a@b.local",
                        UserRole.USER, AccountStatus.ACTIVE, true, SessionScope.USER_CLIENT, now, null, null
                )
        ));
        HttpResponse<String> forbidden = get("/api/v1/admin/overview", userToken);
        assertThat(forbidden.statusCode()).isEqualTo(403);
    }

    @Test
    void friendNetworkAndActivityEndpointsReturnContractsAndValidateThresholds() throws Exception {
        String adminToken = stubAdminSession();
        Instant now = Instant.parse("2026-12-03T08:00:00Z");
        UUID userId = UUID.randomUUID();

        AdminFriendNetworkResponse expectedNetwork = new AdminFriendNetworkResponse(
                5,
                4,
                OffsetPage.of(
                        List.of(new AdminFriendNetworkRowDto(userId, "user01", "Nguyễn Minh An", now, 2, 3)),
                        0, 25, 1
                )
        );
        when(analyticsRepository.findFriendNetwork(
                eq("An"), eq(ComparisonOperator.GT), eq(0),
                eq(AdminUserSortField.FULL_NAME), eq(SortDirection.ASC), eq(0), eq(25)
        )).thenReturn(expectedNetwork);
        when(analyticsRepository.findAvailableFriendshipYears(any(Integer.class))).thenReturn(List.of(2026));
        when(analyticsRepository.findMonthlyFriendAcceptances(2026)).thenReturn(twelveMonths(2026, 4));

        HttpResponse<String> networkRes = get(
                "/api/v1/admin/analytics/friend-network?name=An&directFriendsOp=GT&directFriendsValue=0&sortBy=fullName&sortDir=ASC&page=0&size=25",
                adminToken
        );
        assertThat(networkRes.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readValue(networkRes.body(), AdminFriendNetworkResponse.class))
                .isEqualTo(expectedNetwork);

        HttpResponse<String> networkMonthly = get("/api/v1/admin/analytics/friend-network/monthly?year=2026", adminToken);
        assertThat(networkMonthly.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readValue(networkMonthly.body(), AdminMonthlySeriesDto.class).points()).hasSize(12);

        OffsetPage<AdminActivityRowDto> expectedActivity = OffsetPage.of(
                List.of(new AdminActivityRowDto(
                        UUID.randomUUID(), userId, "user01", "Nguyễn Minh An", now, 3, 2, 1
                )),
                0, 25, 1
        );
        when(analyticsRepository.findActivity(
                eq(LocalDate.of(2026, 11, 1)),
                eq(LocalDate.of(2026, 12, 3)),
                eq("An"),
                eq(ActivityMetric.GROUPS_CHATTED),
                eq(ComparisonOperator.GT),
                eq(0),
                eq(AdminUserSortField.CREATED_AT),
                eq(SortDirection.DESC),
                eq(0),
                eq(25)
        )).thenReturn(expectedActivity);
        when(analyticsRepository.findAvailableActivityYears(any(Integer.class))).thenReturn(List.of(2026));
        when(analyticsRepository.findMonthlyActiveUsers(2026)).thenReturn(twelveMonths(2026, 3));

        HttpResponse<String> activityRes = get(
                "/api/v1/admin/analytics/activity?from=2026-11-01&to=2026-12-03&name=An&metric=GROUPS_CHATTED&metricOp=GT&metricValue=0",
                adminToken
        );
        assertThat(activityRes.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readValue(
                activityRes.body(),
                new TypeReference<OffsetPage<AdminActivityRowDto>>() {}
        )).isEqualTo(expectedActivity);

        HttpResponse<String> activityMonthly = get("/api/v1/admin/analytics/activity/monthly?year=2026", adminToken);
        assertThat(activityMonthly.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readValue(activityMonthly.body(), AdminMonthlySeriesDto.class).points()).hasSize(12);

        HttpResponse<String> negThreshold = get(
                "/api/v1/admin/analytics/friend-network?directFriendsOp=GT&directFriendsValue=-1",
                adminToken
        );
        assertThat(negThreshold.statusCode()).isEqualTo(400);
        assertThat(objectMapper.readValue(negThreshold.body(), ApiError.class).code())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    private String stubAdminSession() {
        String token = "admin-analytics-token";
        when(sessionRepository.findByTokenHash(SessionTokenHasher.sha256Hex(token))).thenReturn(Optional.of(
                new AuthenticatedSession(
                        UUID.randomUUID(), UUID.randomUUID(), "sysadmin", "Quản Trị", "admin@whatsup.local",
                        UserRole.ADMIN, AccountStatus.ACTIVE, true, SessionScope.ADMIN_APP,
                        Instant.parse("2026-12-03T07:00:00Z"), null, null
                )
        ));
        return token;
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        return http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                        .header(ApiHeaders.AUTHORIZATION, "Bearer " + token)
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
    }

    private static List<MonthlyCountPointDto> twelveMonths(int year, long value) {
        return IntStream.rangeClosed(1, 12)
                .mapToObj(month -> new MonthlyCountPointDto(year, month, month == 12 ? value : 0))
                .toList();
    }
}
