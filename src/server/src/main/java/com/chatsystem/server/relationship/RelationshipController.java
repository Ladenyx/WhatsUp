package com.chatsystem.server.relationship;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.dto.relationship.FriendDto;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.auth.AuthenticatedSession;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class RelationshipController {
    private final RelationshipService service;

    public RelationshipController(RelationshipService service) {
        this.service = service;
    }

    @GetMapping("/friends")
    public List<FriendDto> friends(@RequestParam(defaultValue = "") String name,
                                  @RequestParam(defaultValue = "false") boolean onlineOnly,
                                  HttpServletRequest request) {
        return service.friends(userId(request), name, onlineOnly);
    }

    @GetMapping("/friends/online")
    public List<FriendDto> online(@RequestParam(defaultValue = "") String name, HttpServletRequest request) {
        return service.friends(userId(request), name, true);
    }

    static UUID userId(HttpServletRequest request) {
        if (!(request.getAttribute(AuthenticatedSession.REQUEST_ATTRIBUTE) instanceof AuthenticatedSession session)) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "Vui lòng đăng nhập lại.");
        }
        if (session.scope() != SessionScope.USER_CLIENT) {
            throw new ApiException(ErrorCode.SESSION_SCOPE_MISMATCH, "Chỉ dành cho phiên User Client.");
        }
        return session.userId();
    }
}
