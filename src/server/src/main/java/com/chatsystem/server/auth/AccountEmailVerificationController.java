package com.chatsystem.server.auth;

import com.chatsystem.common.api.ApiHeaders;
import com.chatsystem.common.dto.auth.VerifyEmailCodeRequest;
import com.chatsystem.common.dto.auth.ForcePasswordChangeRequest;
import com.chatsystem.common.dto.auth.LoginResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(ApiHeaders.API_V1_PREFIX + "/auth")
public class AccountEmailVerificationController {
    private final LoginChallengeService service;
    public AccountEmailVerificationController(LoginChallengeService service) { this.service = service; }

    @PostMapping("/resend-account-email")
    public LoginResponse resend(@RequestHeader(value = ApiHeaders.AUTHORIZATION, required = false) String authorization) {
        return service.resendEmail(AuthHeaderExtractor.extractBearerToken(authorization));
    }

    @PostMapping("/force-password-change")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void forceChange(@RequestHeader(value = ApiHeaders.AUTHORIZATION, required = false) String authorization,
                            @RequestBody ForcePasswordChangeRequest request) {
        service.forcePasswordChange(AuthHeaderExtractor.extractBearerToken(authorization), request);
    }

    @PostMapping("/verify-account-email")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void verify(@RequestHeader(value = ApiHeaders.AUTHORIZATION, required = false) String authorization, @RequestBody VerifyEmailCodeRequest request) {
        service.verifyEmail(AuthHeaderExtractor.extractBearerToken(authorization), request);
    }
}
