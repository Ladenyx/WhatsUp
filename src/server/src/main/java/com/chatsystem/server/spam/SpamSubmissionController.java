package com.chatsystem.server.spam;

import com.chatsystem.common.dto.spam.*;
import com.chatsystem.server.auth.AuthenticatedSession;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
public class SpamSubmissionController {
    private final SpamSubmissionService service;
    public SpamSubmissionController(SpamSubmissionService service) { this.service=service; }
    @PostMapping("/api/v1/spam-reports")
    public ResponseEntity<SpamReportReceiptDto> submit(
            @RequestAttribute("com.chatsystem.server.auth.AuthenticatedSession.CURRENT") AuthenticatedSession session,
            @RequestBody SubmitSpamReportRequest request) {
        var result=service.submit(session,request);
        return ResponseEntity.status(result.created()?201:200).body(result.receipt());
    }
}
