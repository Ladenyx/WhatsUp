package com.chatsystem.user.service;

import static org.junit.jupiter.api.Assertions.*;
import com.chatsystem.common.domain.*;
import com.chatsystem.common.dto.auth.*;
import com.chatsystem.desktop.client.*;
import com.chatsystem.desktop.mock.model.*;
import com.chatsystem.user.messaging.ConversationCatalog;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class HttpSpamReportServiceTest {
    final UUID reporter=UUID.randomUUID(),target=UUID.randomUUID(),conv=UUID.randomUUID();
    final List<MockMessage> messages=new ArrayList<>();
    final ClientSessionStore store=new ClientSessionStore();
    final ConversationCatalog local=new ConversationCatalog() {
        public List<MockConversation> conversations(){return List.of();}
        public List<MockMessage> messagesFor(String id){return messages;}
        public String currentUserId(){return reporter.toString();}
        public MockUser user(String id){return new MockUser(id,id,"User", "", "",Optional.empty(),MockUser.Gender.UNSPECIFIED,
                MockUser.Role.USER,MockUser.Status.ACTIVE,MockUser.Presence.OFFLINE,Instant.EPOCH,Optional.empty());}
    };
    HttpSpamReportService service() {
        store.updateSession("test-session",new SessionInfo(UUID.randomUUID(),SessionScope.USER_CLIENT,Instant.EPOCH,
                new AuthenticatedUserSummary(reporter,"reporter","Reporter","r@demo.local",UserRole.USER,AccountStatus.ACTIVE,true)));
        return new HttpSpamReportService(new RestApiClient(ClientConfig.defaults(),store),store,local);
    }
    @Test void selectedOutsideLast30IsKeptAndRetryUsesSameFrozenId() {
        for(int i=0;i<35;i++) messages.add(new MockMessage(UUID.randomUUID().toString(),conv.toString(),
                (i%2==0?target:reporter).toString(),"message "+i,Instant.EPOCH.plusSeconds(i),MockMessage.State.STORED));
        var service=service();
        var prepared=service.prepareReport(conv.toString(),"Chat",target.toString(),"Target","  reason\n",Set.of(messages.getFirst().id()));
        var request=service.submissionFor(prepared);
        assertEquals(1,prepared.selectedCount());assertEquals(30,prepared.contextCount());
        assertEquals(31,request.evidence().size());assertEquals("  reason\n",request.reason());
        messages.add(new MockMessage(UUID.randomUUID().toString(),conv.toString(),target.toString(),"later",Instant.now(),MockMessage.State.STORED));
        assertSame(request,service.submissionFor(prepared));
    }
    @Test void noSilentDroppingOfInvalidSelectedAndNoSyntheticIds() {
        messages.add(new MockMessage(UUID.randomUUID().toString(),conv.toString(),target.toString(),"recalled",Instant.EPOCH,MockMessage.State.RECALLED));
        var service=service();
        assertThrows(IllegalArgumentException.class,()->service.prepareReport(conv.toString(),"Chat",target.toString(),"Target","why",Set.of(messages.getFirst().id())));
        assertThrows(IllegalArgumentException.class,()->service.getEligibleMessages("conv-group-java",target.toString()));
    }
}
