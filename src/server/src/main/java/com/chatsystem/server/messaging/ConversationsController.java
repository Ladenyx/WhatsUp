package com.chatsystem.server.messaging;

import com.chatsystem.common.api.CursorPage;
import com.chatsystem.common.dto.messaging.*;
import com.chatsystem.server.auth.AuthenticatedSession;
import java.util.UUID;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/conversations")
public class ConversationsController {
    private final ConversationService service;
    public ConversationsController(ConversationService service) { this.service=service; }

    @GetMapping
    public CursorPage<ConversationSummaryDto> list(
            HttpServletRequest http,
            @RequestParam(defaultValue="50") int limit,@RequestParam(required=false) String cursor) {
        return service.list(((AuthenticatedSession) http.getAttribute(AuthenticatedSession.REQUEST_ATTRIBUTE)).userId(),limit,cursor);
    }

    @PostMapping("/direct")
    public DirectConversationResponse open(
            HttpServletRequest http,
            @RequestBody DirectConversationRequest request) {
        return new DirectConversationResponse(service.openDirect(((AuthenticatedSession) http.getAttribute(AuthenticatedSession.REQUEST_ATTRIBUTE)).userId(),request.peerUserId(),request.username()));
    }

    @GetMapping("/{conversationId}/messages")
    public MessageWindowResponse history(
            HttpServletRequest http,
            @PathVariable UUID conversationId,@RequestParam(defaultValue="50") int limit,
            @RequestParam(required=false) String cursor) {
        return service.history(((AuthenticatedSession) http.getAttribute(AuthenticatedSession.REQUEST_ATTRIBUTE)).userId(),conversationId,limit,cursor);
    }
}
