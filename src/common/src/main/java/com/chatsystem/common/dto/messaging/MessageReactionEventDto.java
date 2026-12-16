package com.chatsystem.common.dto.messaging;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** A complete snapshot: removing a reaction and replaying the same event are both unambiguous. */
public record MessageReactionEventDto(UUID conversationId, UUID messageId, UUID actorUserId,
                                      Map<UUID, String> reactions) {
    public MessageReactionEventDto {
        Objects.requireNonNull(conversationId);
        Objects.requireNonNull(messageId);
        Objects.requireNonNull(actorUserId);
        reactions = Map.copyOf(reactions);
    }

    public List<MessageReactionDto> forViewer(UUID viewer) {
        return summarize(reactions, viewer);
    }

    public static List<MessageReactionDto> summarize(Map<UUID, String> reactions, UUID viewer) {
        return ToggleReactionRequest.EMOJIS.stream()
                .filter(reactions::containsValue)
                .map(emoji -> new MessageReactionDto(emoji, Collections.frequency(reactions.values(), emoji),
                        emoji.equals(reactions.get(viewer))))
                .toList();
    }
}
