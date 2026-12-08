package com.chatsystem.server.ai;

import com.chatsystem.common.dto.ai.AiAssistRequest;
import com.chatsystem.common.dto.ai.AiAssistResponse;
import com.chatsystem.server.auth.AuthenticatedSession;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/ai")
public class AiAssistController {
    private final AiAssistService service;

    public AiAssistController(AiAssistService service) { this.service = service; }

    @PostMapping("/assist")
    public AiAssistResponse assist(HttpServletRequest http, @RequestBody AiAssistRequest request) {
        var session = (AuthenticatedSession) http.getAttribute(AuthenticatedSession.REQUEST_ATTRIBUTE);
        return service.assist(session.userId(), request);
    }
}
