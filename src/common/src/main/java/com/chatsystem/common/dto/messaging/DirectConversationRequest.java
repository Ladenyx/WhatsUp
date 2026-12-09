package com.chatsystem.common.dto.messaging;

import java.util.UUID;

/** Open a direct conversation by user ID (contacts) or exact username. */
public record DirectConversationRequest(UUID peerUserId, String username) {}
