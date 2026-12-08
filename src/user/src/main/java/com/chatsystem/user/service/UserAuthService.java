package com.chatsystem.user.service;

import com.chatsystem.common.api.ApiHeaders;
import com.chatsystem.common.dto.profile.*;
import com.chatsystem.common.dto.auth.PasswordResetRequest;
import com.chatsystem.common.dto.auth.PasswordResetAcceptedResponse;
import com.chatsystem.common.dto.auth.VerifyTemporaryPasswordRequest;
import com.chatsystem.common.dto.auth.SessionInfo;
import com.chatsystem.common.dto.profile.ProfileUpdateRequest;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.dto.auth.AuthNextAction;
import com.chatsystem.common.dto.auth.UsernameAvailabilityResponse;
import com.chatsystem.common.dto.auth.ChangeRegistrationEmailRequest;
import com.chatsystem.common.dto.auth.ForcePasswordChangeRequest;
import com.chatsystem.common.dto.auth.AuthenticatedUserSummary;
import com.chatsystem.common.dto.auth.CompleteRegistrationRequest;
import com.chatsystem.common.dto.auth.CreateRegistrationRequest;
import com.chatsystem.common.dto.auth.LoginRequest;
import com.chatsystem.common.dto.auth.LoginResponse;
import com.chatsystem.common.dto.auth.RegistrationChallengeResponse;
import com.chatsystem.common.dto.auth.VerifyEmailCodeRequest;
import com.chatsystem.common.dto.auth.VerifyRegistrationResponse;
import com.chatsystem.desktop.client.ClientConfig;
import com.chatsystem.desktop.client.ClientSessionStore;
import com.chatsystem.desktop.client.RestApiClient;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** User authentication and the in-memory session shared by this window's client requests. */
public final class UserAuthService {
    private static final String AUTH_PATH = ApiHeaders.API_V1_PREFIX + "/auth";

    private final ClientSessionStore sessionStore = new ClientSessionStore();
    private final RestApiClient restApiClient;
    private final ClientConfig config;

    public UserAuthService(ClientConfig config) {
        this.config = config;
        restApiClient = new RestApiClient(config, sessionStore);
    }

    public ClientConfig config() { return config; }

    public ClientSessionStore sessionStore() {
        return sessionStore;
    }

    public CompletableFuture<UsernameAvailabilityResponse> usernameAvailability(String username) {
        return restApiClient.getAsync(AUTH_PATH + "/registrations/username-availability?username="
                + java.net.URLEncoder.encode(username, java.nio.charset.StandardCharsets.UTF_8), UsernameAvailabilityResponse.class);
    }

    public CompletableFuture<RegistrationChallengeResponse> changeRegistrationEmail(UUID id, String email) {
        return restApiClient.patchAsync(AUTH_PATH + "/registrations/" + id + "/email", new ChangeRegistrationEmailRequest(email), RegistrationChallengeResponse.class);
    }

    public CompletableFuture<RegistrationChallengeResponse> createRegistration(CreateRegistrationRequest request) {
        return restApiClient.postAsync(AUTH_PATH + "/registrations", request, RegistrationChallengeResponse.class);
    }

    public CompletableFuture<VerifyRegistrationResponse> verifyRegistration(UUID id, String code) {
        return restApiClient.postAsync(AUTH_PATH + "/registrations/" + id + "/verify",
                new VerifyEmailCodeRequest(code), VerifyRegistrationResponse.class);
    }

    public CompletableFuture<RegistrationChallengeResponse> resendRegistration(UUID id) {
        return restApiClient.postAsync(AUTH_PATH + "/registrations/" + id + "/resend-code", null,
                RegistrationChallengeResponse.class);
    }

    public CompletableFuture<AuthenticatedUserSummary> completeRegistration(UUID id, CompleteRegistrationRequest request) {
        return restApiClient.postAsync(AUTH_PATH + "/registrations/" + id + "/complete", request,
                AuthenticatedUserSummary.class);
    }

    public CompletableFuture<Void> cancelRegistration(UUID id) {
        return restApiClient.deleteAsync(AUTH_PATH + "/registrations/" + id);
    }

    public CompletableFuture<LoginResponse> login(String username, String password) {
        var request = new LoginRequest(username, password, SessionScope.USER_CLIENT, sessionStore.launchId());
        return restApiClient.postAsync(AUTH_PATH + "/login", request, LoginResponse.class);
    }

    /** Apply a grant only after the sign-in controller accepts the current, non-stale response. */
    public boolean acceptLogin(LoginResponse response) {
        if (response == null || response.nextAction() != AuthNextAction.SESSION_GRANTED
                || response.session().scope() != SessionScope.USER_CLIENT
                || !response.session().user().emailVerified()
                || response.session().user().status() != com.chatsystem.common.domain.AccountStatus.ACTIVE) {
            return false;
        }
        sessionStore.updateSession(response.sessionToken(), response.session());
        return true;
    }

    public CompletableFuture<Void> verifyAccountEmail(String transitionToken, String code) {
        return restApiClient.postTransitionAsync(AUTH_PATH + "/verify-account-email", transitionToken, new VerifyEmailCodeRequest(code), Void.class);
    }

    public CompletableFuture<LoginResponse> resendAccountEmail(String token) {
        return restApiClient.postTransitionAsync(AUTH_PATH + "/resend-account-email", token, null, LoginResponse.class);
    }

    public CompletableFuture<Void> forcePasswordChange(String token, String password) {
        return restApiClient.postTransitionAsync(AUTH_PATH + "/force-password-change", token, new ForcePasswordChangeRequest(password), Void.class);
    }

    public CompletableFuture<ProfileData> getProfile() {
        return restApiClient.getAsync(ApiHeaders.API_V1_PREFIX + "/profile", ProfileData.class);
    }

    public CompletableFuture<ProfileData> updateProfile(ProfileUpdateRequest request) {
        return restApiClient.patchAsync(ApiHeaders.API_V1_PREFIX + "/profile", request, ProfileData.class);
    }

    public CompletableFuture<Void> changePassword(String current, String next) {
        return restApiClient.postAsync(ApiHeaders.API_V1_PREFIX + "/profile/password", new ChangePasswordRequest(current, next), Void.class);
    }

    public CompletableFuture<EmailChangeChallengeResponse> requestEmailChange(String email, String current) {
        return restApiClient.postAsync(ApiHeaders.API_V1_PREFIX + "/profile/email-change", new ChangeEmailRequest(email, current), EmailChangeChallengeResponse.class);
    }

    public CompletableFuture<EmailChangeChallengeResponse> resendEmailChange() {
        return restApiClient.postAsync(ApiHeaders.API_V1_PREFIX + "/profile/email-change/resend", null, EmailChangeChallengeResponse.class);
    }

    public CompletableFuture<ProfileData> verifyEmailChange(String code) {
        return restApiClient.postAsync(ApiHeaders.API_V1_PREFIX + "/profile/email-change/verify", new VerifyEmailCodeRequest(code), ProfileData.class);
    }

    public CompletableFuture<Void> cancelEmailChange() {
        return restApiClient.deleteAsync(ApiHeaders.API_V1_PREFIX + "/profile/email-change");
    }

    public CompletableFuture<PasswordResetAcceptedResponse> requestPasswordReset(String username, String email) {
        return restApiClient.postAsync(AUTH_PATH + "/password-resets", new PasswordResetRequest(username, email), PasswordResetAcceptedResponse.class);
    }

    public CompletableFuture<LoginResponse> verifyTemporaryPassword(String username, String password) {
        return restApiClient.postAsync(AUTH_PATH + "/password-resets/verify", new VerifyTemporaryPasswordRequest(username, password), LoginResponse.class);
    }

    /** Called only by a current, accepted profile verification response. */
    public void acceptProfileEmail(ProfileData profile) {
        sessionStore.sessionInfo().ifPresent(session -> sessionStore.sessionToken().ifPresent(token -> {
            var user = session.user();
            sessionStore.updateSession(token, new SessionInfo(session.sessionId(), session.scope(), session.createdAt(),
                    new AuthenticatedUserSummary(user.id(), user.username(), user.fullName(), profile.email(), user.role(), user.status(), true)));
        }));
    }

    public CompletableFuture<Void> logout() {
        try {
            return sessionStore.isAuthenticated()
                    ? restApiClient.postEmptyAsync(AUTH_PATH + "/logout", null)
                    : CompletableFuture.completedFuture(null);
        } finally {
            sessionStore.clear();
        }
    }
}
