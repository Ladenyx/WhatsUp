package com.chatsystem.common.dto.messaging;

public record MessageReactionDto(String emoji, int count, boolean reactedByMe) {
    public MessageReactionDto {
        if (emoji == null || emoji.isBlank() || count < 1) {
            throw new IllegalArgumentException("A reaction needs an emoji and a positive count");
        }
    }
}
