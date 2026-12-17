package com.chatsystem.user.controller.chat;

import static com.chatsystem.common.domain.MessageDeliveryState.*;
import static org.junit.jupiter.api.Assertions.*;

import com.chatsystem.common.dto.messaging.*;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ChatUpdatesTest {
    private final UUID me = UUID.randomUUID();
    private final UUID peer = UUID.randomUUID();
    private final MessageDto message = new MessageDto(UUID.randomUUID(), UUID.randomUUID(), me,
            Instant.now(), "hello", null, null, null, STORED);

    @Test
    void lateReceiptsCannotUndoReadOrLoseReactions() {
        var reactions = List.of(new MessageReactionDto("😂", 2, true));
        var delivered = message.withReactions(reactions).advanceReceipt(DELIVERED);
        assertEquals(DELIVERED, delivered.state());
        var read = delivered.advanceReceipt(READ);
        assertEquals(READ, read.state());
        assertSame(read, read.advanceReceipt(DELIVERED));
        assertSame(read, read.advanceReceipt(STORED));
        assertEquals(reactions, read.reactions());
    }

    @Test
    void sameEventYieldsDifferentHighlightsForEachViewer() {
        var event = new MessageReactionEventDto(message.conversationId(), message.id(), peer,
                Map.of(me, "👍", peer, "❤️", UUID.randomUUID(), "👍"));
        assertEquals(List.of(new MessageReactionDto("👍", 2, true),
                new MessageReactionDto("❤️", 1, false)), event.forViewer(me));
        assertTrue(event.forViewer(peer).getLast().reactedByMe());
        assertFalse(event.forViewer(peer).getFirst().reactedByMe());
        assertThrows(IllegalArgumentException.class, () -> new ToggleReactionRequest("👎"));
    }
}
