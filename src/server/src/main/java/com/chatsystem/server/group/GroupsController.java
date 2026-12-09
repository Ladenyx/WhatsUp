package com.chatsystem.server.group;

import com.chatsystem.common.dto.group.GroupDetailDto;
import com.chatsystem.common.dto.e2ee.E2eeModels.Rotation;
import com.chatsystem.common.dto.group.GroupRequests;
import com.chatsystem.server.auth.AuthenticatedSession;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/groups")
public class GroupsController {
    private final GroupService service;

    public GroupsController(GroupService service) { this.service = service; }

    @PostMapping
    public GroupDetailDto create(HttpServletRequest http, @RequestBody GroupRequests.Create request) {
        return service.create(user(http), request);
    }

    @GetMapping("/candidates")
    public List<GroupDetailDto.Candidate> candidates(HttpServletRequest http, @RequestParam(required = false) UUID groupId) {
        return service.candidates(user(http), groupId);
    }

    @GetMapping("/{id}")
    public GroupDetailDto detail(HttpServletRequest http, @PathVariable UUID id) {
        return service.detail(user(http), id);
    }

    @PatchMapping("/{id}")
    public GroupDetailDto rename(HttpServletRequest http, @PathVariable UUID id, @RequestBody GroupRequests.Rename request) {
        return service.rename(user(http), id, request.name());
    }

    @PostMapping("/{id}/members")
    public GroupDetailDto add(HttpServletRequest http, @PathVariable UUID id, @RequestBody GroupRequests.Members request) {
        return service.addMembers(user(http), session(http).deviceId(), id, request.userIds(), request.rotation());
    }

    @PatchMapping("/{id}/members/{userId}/role")
    public GroupDetailDto grant(HttpServletRequest http, @PathVariable UUID id, @PathVariable UUID userId,
            @RequestBody GroupRequests.Role request) {
        return service.grantAdmin(user(http), id, userId, request.role());
    }

    @DeleteMapping("/{id}/members/{userId}")
    public GroupDetailDto remove(HttpServletRequest http, @PathVariable UUID id, @PathVariable UUID userId,
            @RequestBody(required = false) Rotation rotation) {
        return service.removeMember(user(http), session(http).deviceId(), id, userId, rotation);
    }

    private static AuthenticatedSession session(HttpServletRequest http) {
        return (AuthenticatedSession) http.getAttribute(AuthenticatedSession.REQUEST_ATTRIBUTE);
    }

    private static UUID user(HttpServletRequest http) {
        return session(http).userId();
    }
}
