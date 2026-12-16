package com.chatsystem.user.controller.report;

import static org.junit.jupiter.api.Assertions.*;
import com.chatsystem.desktop.navigation.ViewInput;
import com.chatsystem.user.controller.report.SpamReportController.ReportContext;
import com.chatsystem.user.messaging.ConversationCatalog;
import com.chatsystem.desktop.mock.model.*;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReportContextTest {
    @Test void manualCatalogTravelsAsExplicitInputWithoutDependingOnShellProperties() {
        ConversationCatalog local = new ConversationCatalog() {
            public List<MockConversation> conversations() { return List.of(); }
            public List<MockMessage> messagesFor(String id) { return List.of(); }
            public String currentUserId() { return "reporter"; }
            public MockUser user(String id) { throw new UnsupportedOperationException(); }
        };
        var input = new ReportContext("conversation", "Demo", local);
        assertInstanceOf(ViewInput.class, input);
        assertTrue(input.preselectedMessageIds().isEmpty());
        assertTrue(new ReportContext("conversation", "Demo").preselectedMessageIds().isEmpty());

        var withPreselected = new ReportContext("conversation", "Demo", local, List.of("msg-1", "msg-2"));
        assertEquals(List.of("msg-1", "msg-2"), withPreselected.preselectedMessageIds());
        assertSame(local, withPreselected.localCatalog());
    }
}
