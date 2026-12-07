package com.chatsystem.server.auth;

import com.chatsystem.common.api.ApiHeaders;
import com.chatsystem.common.dto.auth.UsernameAvailabilityResponse;
import com.chatsystem.common.dto.auth.ChangeRegistrationEmailRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestParam;
import com.chatsystem.common.dto.auth.AuthenticatedUserSummary;
import com.chatsystem.common.dto.auth.CompleteRegistrationRequest;
import com.chatsystem.common.dto.auth.CreateRegistrationRequest;
import com.chatsystem.common.dto.auth.RegistrationChallengeResponse;
import com.chatsystem.common.dto.auth.VerifyEmailCodeRequest;
import com.chatsystem.common.dto.auth.VerifyRegistrationResponse;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(ApiHeaders.API_V1_PREFIX + "/auth/registrations")
public class AuthRegistrationController {
    private final AuthRegistrationService service;

    public AuthRegistrationController(AuthRegistrationService service) { this.service = service; }

    @GetMapping("/username-availability")
    public UsernameAvailabilityResponse availability(@RequestParam String username) { return service.usernameAvailability(username); }

    @PatchMapping("/{registrationId}/email")
    public RegistrationChallengeResponse changeEmail(@PathVariable UUID registrationId, @RequestBody ChangeRegistrationEmailRequest request) {
        return service.changeEmail(registrationId, request);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RegistrationChallengeResponse create(@RequestBody CreateRegistrationRequest request) {
        return service.create(request);
    }

    @PostMapping("/{registrationId}/verify")
    public VerifyRegistrationResponse verify(@PathVariable UUID registrationId, @RequestBody VerifyEmailCodeRequest request) {
        return service.verify(registrationId, request);
    }

    @PostMapping("/{registrationId}/resend-code")
    public RegistrationChallengeResponse resend(@PathVariable UUID registrationId) { return service.resend(registrationId); }

    @PostMapping("/{registrationId}/complete")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthenticatedUserSummary complete(@PathVariable UUID registrationId, @RequestBody CompleteRegistrationRequest request) {
        return service.complete(registrationId, request);
    }

    @DeleteMapping("/{registrationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable UUID registrationId) { service.cancel(registrationId); }
}
