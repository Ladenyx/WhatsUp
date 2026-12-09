package com.chatsystem.server.relationship;

import com.chatsystem.common.dto.relationship.*;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class FriendRequestController {
    private final FriendRequestService service;
    public FriendRequestController(FriendRequestService service) { this.service = service; }

    @GetMapping("/users/search")
    public List<UserSearchResultDto> search(@RequestParam String query, HttpServletRequest request) {
        return service.search(RelationshipController.userId(request), query);
    }
    @GetMapping("/friend-requests")
    public List<FriendRequestDto> incoming(@RequestParam(defaultValue = "") String name, HttpServletRequest request) {
        return service.incoming(RelationshipController.userId(request), name);
    }
    @GetMapping("/friend-requests/{requestId}")
    public FriendRequestDto get(@PathVariable UUID requestId, HttpServletRequest request) {
        return service.get(RelationshipController.userId(request), requestId);
    }
    @PostMapping("/friend-requests")
    public ResponseEntity<FriendRequestDto> send(@RequestBody SendFriendRequestRequest body, HttpServletRequest request) {
        var result = service.send(RelationshipController.userId(request), body);
        return ResponseEntity.status(result.created() ? 201 : 200).body(result.request());
    }
    @PostMapping("/friend-requests/{requestId}/accept")
    public FriendRequestDto accept(@PathVariable UUID requestId, HttpServletRequest request) {
        return service.resolve(RelationshipController.userId(request), requestId, true);
    }
    @PostMapping({"/friend-requests/{requestId}/decline", "/friend-requests/{requestId}/reject"})
    public FriendRequestDto decline(@PathVariable UUID requestId, HttpServletRequest request) {
        return service.resolve(RelationshipController.userId(request), requestId, false);
    }

    @PostMapping("/friend-requests/{requestId}/cancel")
    public FriendRequestDto cancel(@PathVariable UUID requestId, HttpServletRequest request) {
        return service.cancel(RelationshipController.userId(request), requestId);
    }
}
