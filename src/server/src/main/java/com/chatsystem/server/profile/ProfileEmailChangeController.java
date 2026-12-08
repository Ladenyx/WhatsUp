package com.chatsystem.server.profile;

import com.chatsystem.common.api.ApiHeaders;
import com.chatsystem.common.dto.auth.VerifyEmailCodeRequest;
import com.chatsystem.common.dto.profile.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(ApiHeaders.API_V1_PREFIX + "/profile/email-change")
public class ProfileEmailChangeController {
    private final ProfileEmailChangeService service;
    public ProfileEmailChangeController(ProfileEmailChangeService service) { this.service = service; }

    @PostMapping public EmailChangeChallengeResponse request(@RequestBody ChangeEmailRequest body, HttpServletRequest request) {
        return service.request(ProfileController.session(request), body);
    }
    @PostMapping("/resend") public EmailChangeChallengeResponse resend(HttpServletRequest request) {
        return service.resend(ProfileController.session(request));
    }
    @PostMapping("/verify") public ProfileData verify(@RequestBody VerifyEmailCodeRequest body, HttpServletRequest request) {
        return service.verify(ProfileController.session(request), body);
    }
    @DeleteMapping @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(HttpServletRequest request) { service.cancel(ProfileController.session(request)); }
}
