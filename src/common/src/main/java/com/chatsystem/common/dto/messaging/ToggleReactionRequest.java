package com.chatsystem.common.dto.messaging;

import java.util.List;

public record ToggleReactionRequest(String emoji) {
    public static final List<String> EMOJIS = List.of("👍", "❤️", "😂", "😮", "😢", "😡");

    public ToggleReactionRequest {
        if (emoji != null && emoji.isBlank()) emoji = null;
        if (emoji != null && !EMOJIS.contains(emoji)) {
            throw new IllegalArgumentException("Unsupported reaction");
        }
    }
}
