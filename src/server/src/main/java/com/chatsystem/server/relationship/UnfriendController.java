package com.chatsystem.server.relationship;

import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/friends")
public class UnfriendController {
    private final UnfriendService service;
    public UnfriendController(UnfriendService service) { this.service = service; }

    @DeleteMapping("/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unfriend(@PathVariable UUID userId, HttpServletRequest request) {
        service.unfriend(RelationshipController.userId(request), userId);
    }
}
