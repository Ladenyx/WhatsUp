package com.chatsystem.server.messaging;

import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.dto.messaging.*;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.auth.AuthenticatedSession;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class ConversationsController {
    private final ConversationService service;

    public ConversationsController(ConversationService service) {
        this.service = service;
    }

    @GetMapping("/conversations")
    public CursorPage<ConversationSummaryDto> list(HttpServletRequest http,
            @RequestParam(defaultValue = "50") int limit, @RequestParam(required = false) String cursor) {
        return service.list(userId(http), limit, cursor);
    }

    @PostMapping("/conversations/direct")
    public DirectConversationResponse open(HttpServletRequest http, @RequestBody DirectConversationRequest request) {
        return new DirectConversationResponse(service.openDirect(userId(http), request.peerUserId(), request.username()));
    }

    @GetMapping("/conversations/{conversationId}/messages")
    public MessageWindowResponse history(HttpServletRequest http, @PathVariable UUID conversationId,
            @RequestParam(defaultValue = "50") int limit, @RequestParam(required = false) String cursor,
            @RequestParam(required = false) String before, @RequestParam(required = false) String after,
            @RequestParam(required = false) UUID aroundMessageId) {
        if (cursor != null && before != null) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Không kết hợp cursor và before.");
        }
        return service.history(userId(http), conversationId, limit, before == null ? cursor : before, after, aroundMessageId);
    }

    @PostMapping("/conversations/{conversationId}/messages/{messageId}/reaction")
    public MessageReactionEventDto react(HttpServletRequest http, @PathVariable UUID conversationId,
            @PathVariable UUID messageId, @RequestBody ToggleReactionRequest request) {
        return service.toggleReaction(userId(http), conversationId, messageId, request.emoji());
    }

    @PostMapping("/conversations/{conversationId}/messages/delete-for-self")
    public Map<String, Object> delete(HttpServletRequest http, @PathVariable UUID conversationId,
            @RequestBody DeleteMessagesForSelfRequest request) {
        return service.deleteForSelf(userId(http), conversationId, request.messageIds());
    }

    @DeleteMapping("/conversations/{conversationId}/history")
    public Map<String, Object> clear(HttpServletRequest http, @PathVariable UUID conversationId,
            @RequestParam UUID throughMessageId) {
        return service.clearHistory(userId(http), conversationId, throughMessageId);
    }

    @GetMapping("/conversations/{conversationId}/messages/search")
    public CursorPage<MessageSearchHitDto> searchConversation(HttpServletRequest http, @PathVariable UUID conversationId,
            @RequestParam String q, @RequestParam(defaultValue = "50") int limit,
            @RequestParam(required = false) String before) {
        return service.search(userId(http), conversationId, q, limit, before);
    }

    @GetMapping("/messages/search")
    public CursorPage<MessageSearchHitDto> searchAll(HttpServletRequest http, @RequestParam String q,
            @RequestParam(defaultValue = "50") int limit, @RequestParam(required = false) String before) {
        return service.search(userId(http), null, q, limit, before);
    }

    private static UUID userId(HttpServletRequest request) {
        return ((AuthenticatedSession) request.getAttribute(AuthenticatedSession.REQUEST_ATTRIBUTE)).userId();
    }
}
