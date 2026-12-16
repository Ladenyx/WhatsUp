package com.chatsystem.admin.controller.spam;

import static org.junit.jupiter.api.Assertions.*;
import com.chatsystem.common.domain.*;
import com.chatsystem.common.dto.spam.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;

class SpamReportViewDataTest {
    @Test void mapsSnapshotWithoutReadingPrivateChatAndKeepsRolesSeparate() {
        var view=new SpamReportViewData();view.setLive(true);
        var reporter=new SpamReportUserDto(UUID.randomUUID(),"reporter","Reporter",UserRole.USER,AccountStatus.ACTIVE);
        var target=new SpamReportUserDto(UUID.randomUUID(),"target","Target",UserRole.USER,AccountStatus.LOCKED);
        var id=UUID.randomUUID();
        var summary=new AdminSpamReportListItemDto(id,reporter,target,Instant.EPOCH,SpamReviewStatus.REVIEWED);
        var receipt=new SpamReportReceiptDto(id,Instant.EPOCH,SpamReviewStatus.REVIEWED,UUID.randomUUID(),Instant.EPOCH.plusSeconds(1),"note");
        var item=new SpamEvidenceItemDto(UUID.randomUUID(),target.id(),Instant.EPOCH,"shared text",true,true,1);
        var mapped=view.detail(new AdminSpamReportDetailDto(summary,UUID.randomUUID(),"why",List.of(item),receipt,List.of(target)));
        assertEquals(target.id().toString(),mapped.reportedUserId());
        assertTrue(mapped.evidence().getFirst().selected());assertTrue(mapped.evidence().getFirst().context());
        assertEquals("shared text",mapped.evidence().getFirst().message().text());
        assertEquals("note",view.review(mapped).note());assertFalse(view.canLockReportedAccount(mapped));
        assertTrue(view.conversation(mapped.conversationId()).isEmpty());
    }
}
