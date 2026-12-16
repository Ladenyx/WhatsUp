package com.chatsystem.user.messaging;

import static org.junit.jupiter.api.Assertions.*;

import com.chatsystem.common.domain.AccountStatus;
import com.chatsystem.common.domain.ConversationType;
import com.chatsystem.common.domain.MessageDeliveryState;
import com.chatsystem.common.domain.PresenceStatus;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.domain.UserRole;
import com.chatsystem.common.dto.auth.AuthenticatedUserSummary;
import com.chatsystem.common.dto.auth.SessionInfo;
import com.chatsystem.common.dto.messaging.ConversationSummaryDto;
import com.chatsystem.common.dto.messaging.MessageDto;
import com.chatsystem.desktop.client.ClientConfig;
import com.chatsystem.desktop.client.ClientSessionStore;
import com.chatsystem.desktop.client.RestApiClient;
import com.chatsystem.desktop.mock.model.MockConversation;
import com.chatsystem.user.service.HttpSpamReportService;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LiveConversationCatalogTest {
    @Test
    void mapsDirectAndE2eeGroupMessagesWithDecryptedPlaintextAndExactTimestamps() {
        UUID selfId = UUID.randomUUID();
        UUID peerId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();
        UUID dmId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();

        var dmSummary = new ConversationSummaryDto(dmId, ConversationType.DIRECT, "Peer User",
                peerId, PresenceStatus.ONLINE, false, 0, 2, "hi", Instant.EPOCH.plusSeconds(10), Instant.EPOCH, null);
        var groupSummary = new ConversationSummaryDto(groupId, ConversationType.GROUP, "E2EE Group",
                null, null, true, 0, 3, null, Instant.EPOCH.plusSeconds(20), Instant.EPOCH, null);
        Map<UUID, ConversationSummaryDto> summaries = Map.of(dmId, dmSummary, groupId, groupSummary);

        Map<UUID, MessageDto> activeMessages = new LinkedHashMap<>();
        UUID[] activeConversation = {dmId};
        Map<UUID, String> names = Map.of(peerId, "Peer User", memberId, "Group Member");

        var catalog = new LiveConversationCatalog(
                () -> selfId,
                () -> "Self User",
                summaries::values,
                () -> activeConversation[0],
                activeMessages::values,
                msg -> {
                    if (msg.recalledAt() != null) return Optional.empty();
                    if (msg.contentPlain() != null) return Optional.of(msg.contentPlain());
                    return "cipher-ok".equals(msg.contentCipher())
                            ? Optional.of("Decrypted group text")
                            : Optional.empty();
                },
                id -> names.getOrDefault(id, "Thành viên cũ"));

        assertEquals(selfId.toString(), catalog.currentUserId());
        var mappedConversations = catalog.conversations();
        assertEquals(2, mappedConversations.size());
        assertTrue(mappedConversations.stream().anyMatch(c -> c.id().equals(dmId.toString()) && c.kind() == MockConversation.Kind.DIRECT));
        assertTrue(mappedConversations.stream().anyMatch(c -> c.id().equals(groupId.toString()) && c.kind() == MockConversation.Kind.GROUP));

        Instant dmTs = Instant.parse("2026-12-16T04:00:00.123456Z");
        UUID dmMsgId = UUID.randomUUID();
        activeMessages.put(dmMsgId, new MessageDto(dmMsgId, dmId, peerId, dmTs, "Spam link",
                null, null, null, MessageDeliveryState.STORED));
        activeMessages.put(UUID.randomUUID(), new MessageDto(UUID.randomUUID(), dmId, selfId, dmTs.plusSeconds(1),
                "Pending own", null, null, null, MessageDeliveryState.PENDING));
        activeMessages.put(UUID.randomUUID(), new MessageDto(UUID.randomUUID(), dmId, peerId, dmTs.plusSeconds(2),
                null, null, null, dmTs.plusSeconds(3), MessageDeliveryState.RECALLED));

        var store = new ClientSessionStore();
        store.updateSession("token", new SessionInfo(UUID.randomUUID(), SessionScope.USER_CLIENT,
                Instant.now().plusSeconds(3600),
                new AuthenticatedUserSummary(selfId, "self", "Self User", "self@demo.local",
                        UserRole.USER, AccountStatus.ACTIVE, true)));
        var reportService = new HttpSpamReportService(new RestApiClient(ClientConfig.defaults(), store), store, catalog);

        var dmTargets = reportService.getTargetUserOptions(dmId.toString());
        assertEquals(1, dmTargets.size());
        assertEquals(peerId.toString(), dmTargets.getFirst().id());
        assertEquals(Optional.of(peerId.toString()), reportService.resolveTargetUserId(dmId.toString(), List.of(dmMsgId.toString())));
        var dmEligible = reportService.getEligibleMessages(dmId.toString(), peerId.toString());
        assertEquals(1, dmEligible.size());
        assertEquals("Spam link", dmEligible.getFirst().content());
        var dmPrep = reportService.prepareReport(dmId.toString(), "Peer User", peerId.toString(), "Peer User",
                "Spam", Set.of(dmMsgId.toString()));
        assertEquals(1, dmPrep.selectedCount());
        assertEquals(dmTs, catalog.messagesFor(dmId.toString()).getFirst().sentAt());

        // Switch to E2EE group: undecrypted cipher messages must be excluded; decrypted ones must work.
        activeConversation[0] = groupId;
        activeMessages.clear();
        UUID groupMsgId = UUID.randomUUID();
        UUID undecryptedMsgId = UUID.randomUUID();
        Instant groupTs = Instant.parse("2026-12-16T05:00:00.654321Z");
        activeMessages.put(groupMsgId, new MessageDto(groupMsgId, groupId, memberId, groupTs, null,
                "cipher-ok", Map.of("epochId", UUID.randomUUID().toString()), null, MessageDeliveryState.STORED));
        activeMessages.put(undecryptedMsgId, new MessageDto(undecryptedMsgId, groupId, memberId, groupTs.plusSeconds(1),
                null, "cipher-missing-key", Map.of("epochId", UUID.randomUUID().toString()), null, MessageDeliveryState.STORED));

        var groupMessages = catalog.messagesFor(groupId.toString());
        assertEquals(1, groupMessages.size());
        assertEquals(groupMsgId.toString(), groupMessages.getFirst().id());
        assertEquals("Decrypted group text", groupMessages.getFirst().text());
        assertEquals(groupTs, groupMessages.getFirst().sentAt());

        var groupPrep = reportService.prepareReport(groupId.toString(), "E2EE Group", memberId.toString(), "Group Member",
                "Spam in group", Set.of(groupMsgId.toString()));
        assertEquals(1, groupPrep.selectedCount());
        assertEquals("Decrypted group text", groupPrep.selectedMessages().getFirst().content());
    }
}
