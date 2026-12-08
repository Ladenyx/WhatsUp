package com.chatsystem.server.profile;

import com.chatsystem.common.api.ApiHeaders;
import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.Gender;
import com.chatsystem.common.dto.profile.ProfileData;
import com.chatsystem.common.dto.profile.ChangePasswordRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.http.HttpStatus;
import com.chatsystem.common.dto.profile.ProfileUpdateRequest;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.auth.AuthenticatedSession;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(ApiHeaders.API_V1_PREFIX + "/profile")
public class ProfileController {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final ProfileSecurityService security;

    public ProfileController(JdbcTemplate jdbc, Clock clock, ProfileSecurityService security) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.security = security;
    }

    @GetMapping
    public ProfileData get(HttpServletRequest request) {
        return find(userId(request));
    }

    @PatchMapping
    public ProfileData update(@RequestBody ProfileUpdateRequest body, HttpServletRequest request) {
        UUID id = userId(request);
        var value = ProfileUpdate.validate(body, LocalDate.now(clock.withZone(BUSINESS_ZONE)));
        jdbc.update("UPDATE users SET full_name = ?, address = ?, date_of_birth = ?, gender = ? WHERE id = ?",
                value.fullName(), value.address(), value.dateOfBirth(),
                value.gender() == null ? null : value.gender().databaseValue(), id);
        return find(id);
    }

    @PostMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(@RequestBody ChangePasswordRequest body, HttpServletRequest request) {
        security.changePassword(session(request), body);
    }

    static AuthenticatedSession session(HttpServletRequest request) {
        if (request.getAttribute(AuthenticatedSession.REQUEST_ATTRIBUTE) instanceof AuthenticatedSession session) {
            return session;
        }
        throw new ApiException(ErrorCode.UNAUTHORIZED, "Không tìm thấy phiên đăng nhập hợp lệ.");
    }

    private ProfileData find(UUID id) {
        return jdbc.queryForObject(
                "SELECT username, email, full_name, address, date_of_birth, gender FROM users WHERE id = ?",
                (rs, row) -> new ProfileData(rs.getString("username"), rs.getString("email"),
                        rs.getString("full_name"), rs.getString("address"),
                        rs.getObject("date_of_birth", LocalDate.class),
                        rs.getString("gender") == null ? null : Gender.fromDatabaseValue(rs.getString("gender"))),
                id);
    }

    private static UUID userId(HttpServletRequest request) {
        if (request.getAttribute(AuthenticatedSession.REQUEST_ATTRIBUTE) instanceof AuthenticatedSession session) {
            return session.userId();
        }
        throw new ApiException(ErrorCode.UNAUTHORIZED, "Không tìm thấy phiên đăng nhập hợp lệ.");
    }
}
