package com.chatsystem.server.auth;

import com.chatsystem.common.api.ApiHeaders;
import com.chatsystem.common.dto.auth.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(ApiHeaders.API_V1_PREFIX + "/auth/password-resets")
public class PasswordResetController {
    private final PasswordResetService service;
    public PasswordResetController(PasswordResetService service) { this.service = service; }

    @PostMapping @ResponseStatus(HttpStatus.ACCEPTED)
    public PasswordResetAcceptedResponse request(@RequestBody PasswordResetRequest request) { return service.request(request); }

    @PostMapping("/verify")
    public LoginResponse verify(@RequestBody VerifyTemporaryPasswordRequest request) { return service.verify(request); }
}
