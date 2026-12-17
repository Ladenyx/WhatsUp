package com.chatsystem.server.spam;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.*;
import com.chatsystem.common.dto.spam.*;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.admin.AdminUserService;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.*;
import org.springframework.transaction.support.SimpleTransactionStatus;

class SpamModerationServiceTest {
    SpamRepository repo; SpamModerationService service; AdminUserService users;
    @BeforeEach void setup() {
        repo=mock(SpamRepository.class);users=mock(AdminUserService.class);
        var manager=mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service=new SpamModerationService(repo,users,manager,Clock.fixed(SpamSubmissionServiceTest.NOW,ZoneOffset.UTC));
    }
    @Test void dateRangeUsesVietnamMidnightAndRejectsInvalidSort() {
        var query=new SpamReportQuery(LocalDate.of(2026,12,9),LocalDate.of(2026,12,9),"@User02","   ",null,"username","ASC",0,50);
        assertEquals(Instant.parse("2026-12-08T17:00:00Z"),query.fromInstant());
        assertEquals(Instant.parse("2026-12-09T17:00:00Z"),query.untilInstant());
        assertEquals("user02",query.username());
        assertNull(query.email());
        assertThrows(ApiException.class,()->new SpamReportQuery(LocalDate.now(),LocalDate.now().minusDays(1),null,null,null,null,null,0,50));
        assertThrows(ApiException.class,()->new SpamReportQuery(null,null,null,null,null,"DROP TABLE",null,0,50));
        assertThrows(ApiException.class,()->new SpamReportQuery(null,null,null,null,null,null,null,0,101));
    }
    @Test void reportedEmailFiltersBothTheCountAndThePage() {
        var jdbc = mock(JdbcTemplate.class);
        var query = new SpamReportQuery(null, null, "@User02", " @EXAMPLE. ", SpamReviewStatus.PENDING,
                null, null, 0, 50);
        new SpamRepository(jdbc).list(query, SpamSubmissionServiceTest.NOW);
        verify(jdbc).queryForObject(contains("lower(target.email)"), eq(Long.class),
                any(java.sql.Timestamp.class), eq("user02"), eq("@example."), eq("PENDING"));
        verify(jdbc).query(contains("lower(target.email)"), org.mockito.ArgumentMatchers.<RowMapper<AdminSpamReportListItemDto>>any(),
                any(java.sql.Timestamp.class), eq("user02"), eq("@example."), eq("PENDING"), eq(50), eq(0L));
    }
    @Test void browseRequiresSystemAdminNotUserOrGroupAdmin() {
        var query=new SpamReportQuery(null,null,null,null,null,null,null,0,50);
        assertThrows(ApiException.class,()->service.list(SpamSubmissionServiceTest.session(SessionScope.USER_CLIENT,UserRole.USER),query));
        verify(repo,never()).list(any(),any());
    }
    @Test void expiredDetailArchivesBeforeDenying() {
        var req=SpamSubmissionServiceTest.request("reason");
        when(repo.findForUpdate(req.id())).thenReturn(Optional.of(SpamSubmissionServiceTest.stored(req,
                SpamSubmissionServiceTest.NOW.minus(Duration.ofDays(180)))));
        assertEquals(ErrorCode.RESOURCE_EXPIRED,assertThrows(ApiException.class,()->service.detail(
                SpamSubmissionServiceTest.session(SessionScope.ADMIN_APP,UserRole.ADMIN),req.id())).getErrorCode());
        verify(repo).archive(req.id(),SpamSubmissionServiceTest.NOW);
        verify(repo,never()).detail(any());
    }
}
