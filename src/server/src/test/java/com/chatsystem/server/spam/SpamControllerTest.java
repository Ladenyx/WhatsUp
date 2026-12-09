package com.chatsystem.server.spam;

import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.chatsystem.common.domain.*;
import com.chatsystem.common.dto.admin.AdminUserDetailDto;
import com.chatsystem.common.dto.spam.*;
import com.chatsystem.server.admin.*;
import com.chatsystem.server.auth.AuthenticatedSession;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

class SpamControllerTest {
    @Test void submissionReturns201Then200ForSameConfirmedRequest() throws Exception {
        var service=mock(SpamSubmissionService.class);
        var req=SpamSubmissionServiceTest.request("reason");
        var receipt=new SpamReportReceiptDto(req.id(),SpamSubmissionServiceTest.NOW,SpamReviewStatus.PENDING,null,null,null);
        when(service.submit(any(),any())).thenReturn(new SpamSubmissionService.Submission(receipt,true),new SpamSubmissionService.Submission(receipt,false));
        var mvc=MockMvcBuilders.standaloneSetup(new SpamSubmissionController(service)).build();
        String body=JsonMapper.builder().build().writeValueAsString(req);
        for(int status:new int[]{201,200}) mvc.perform(post("/api/v1/spam-reports")
                .requestAttr(AuthenticatedSession.REQUEST_ATTRIBUTE,SpamSubmissionServiceTest.session(SessionScope.USER_CLIENT,UserRole.USER))
                .contentType("application/json").content(body)).andExpect(status().is(status))
                .andExpect(jsonPath("$.reportId").value(req.id().toString()));
    }
    @Test void contextualLockUsesSpamGuardWhileBareA03StillUsesExistingService() throws Exception {
        var spam=mock(SpamModerationService.class);var users=mock(AdminUserService.class);
        UUID target=UUID.randomUUID(),report=UUID.randomUUID();
        var detail=new AdminUserDetailDto(target,"target","Target","t@example.test","",null,null,UserRole.USER,
                AccountStatus.LOCKED,null,true,SpamSubmissionServiceTest.NOW,null,null,0);
        when(spam.lockReportedUser(any(),eq(report),eq(target))).thenReturn(detail);
        when(users.lockUser(target)).thenReturn(detail);
        var mvc=MockMvcBuilders.standaloneSetup(new SpamModerationController(spam),
                new AdminUsersController(mock(AdminUserRepository.class),users)).build();
        mvc.perform(post("/api/v1/admin/users/"+target+"/lock").param("spamReportId",report.toString())
                .requestAttr(AuthenticatedSession.REQUEST_ATTRIBUTE,SpamSubmissionServiceTest.session(SessionScope.ADMIN_APP,UserRole.ADMIN)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("LOCKED"));
        verify(spam).lockReportedUser(any(),eq(report),eq(target));verifyNoInteractions(users);
        mvc.perform(post("/api/v1/admin/users/"+target+"/lock")).andExpect(status().isOk());
        verify(users).lockUser(target);
    }
}
