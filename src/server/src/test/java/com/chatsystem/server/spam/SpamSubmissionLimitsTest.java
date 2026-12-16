package com.chatsystem.server.spam;

import static org.junit.jupiter.api.Assertions.*;
import com.chatsystem.common.domain.*;
import com.chatsystem.common.dto.spam.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class SpamSubmissionLimitsTest {
    List<SpamEvidenceItemDto> evidence(int selected,int context) {
        List<SpamEvidenceItemDto> rows=new ArrayList<>();
        for(int i=0;i<selected+context;i++) rows.add(new SpamEvidenceItemDto(UUID.randomUUID(),
                i<selected?SpamSubmissionServiceTest.TARGET:SpamSubmissionServiceTest.REPORTER,
                SpamSubmissionServiceTest.NOW.minusSeconds(selected+context-i),"tin",i<selected,i>=selected,i+1));
        return rows;
    }
    SubmitSpamReportRequest request(List<SpamEvidenceItemDto> rows,String reason) {
        return new SubmitSpamReportRequest(UUID.randomUUID(),SpamSubmissionServiceTest.TARGET,SpamSubmissionServiceTest.CONV,reason,rows);
    }
    @Test void accepts20SelectedPlus30DisjointContextButRejects21Or31() {
        assertEquals(50,request(evidence(20,30),"reason").evidence().size());
        assertThrows(IllegalArgumentException.class,()->request(evidence(21,0),"reason"));
        assertThrows(IllegalArgumentException.class,()->request(evidence(1,31),"reason"));
        assertThrows(IllegalArgumentException.class,()->request(evidence(0,1),"reason"));
    }
    @Test void exactOneMibPassesServerAndOneMoreByteFailsWithoutTruncation() {
        var fixture=new SpamSubmissionServiceTest();fixture.setup();
        var base=request(evidence(1,0),"x");
        int length=CanonicalSpamReportEncoder.encodeCanonicalBytes(SpamSubmissionServiceTest.REPORTER,base).length;
        var exact=new SubmitSpamReportRequest(base.id(),base.reportedUserId(),base.conversationId(),"x".repeat(1048576-length+1),base.evidence());
        assertEquals(1048576,CanonicalSpamReportEncoder.encodeCanonicalBytes(SpamSubmissionServiceTest.REPORTER,exact).length);
        assertTrue(fixture.service.submit(SpamSubmissionServiceTest.session(SessionScope.USER_CLIENT,UserRole.USER),exact).created());
        var over=new SubmitSpamReportRequest(UUID.randomUUID(),base.reportedUserId(),base.conversationId(),exact.reason()+"x",base.evidence());
        assertThrows(com.chatsystem.server.api.ApiException.class,()->fixture.service.submit(
                SpamSubmissionServiceTest.session(SessionScope.USER_CLIENT,UserRole.USER),over));
    }
    @Test void rejectsDuplicateEvidenceAndDuplicateDisplayOrders() {
        var rows=evidence(1,0);var item=rows.getFirst();
        assertThrows(IllegalArgumentException.class,()->request(List.of(item,item),"reason"));
        var duplicateOrder=new SpamEvidenceItemDto(UUID.randomUUID(),item.senderUserId(),item.messageCreatedAt(),"text",true,false,1);
        assertThrows(IllegalArgumentException.class,()->request(List.of(item,duplicateOrder),"reason"));
    }
}
