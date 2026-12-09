package com.chatsystem.server.relationship;

import com.chatsystem.common.dto.relationship.BlockedUserDto;
import com.chatsystem.server.api.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/blocks")
public class BlockController {
    private final BlockService service;
    public BlockController(BlockService service) { this.service = service; }

    @GetMapping
    public List<BlockedUserDto> blocked(HttpServletRequest request) {
        return service.blocked(RelationshipController.userId(request));
    }
    @PostMapping
    public BlockedUserDto block(@RequestBody BlockedUserDto.BlockRequest body, HttpServletRequest request) {
        if (body == null) throw ApiException.validation("userId", "REQUIRED", "Chọn tài khoản cần chặn.");
        return service.block(RelationshipController.userId(request), body.userId());
    }
    @DeleteMapping("/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unblock(@PathVariable UUID userId, HttpServletRequest request) {
        service.unblock(RelationshipController.userId(request), userId);
    }
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unblockQuery(@RequestParam UUID userId, HttpServletRequest request) {
        service.unblock(RelationshipController.userId(request), userId);
    }
}
