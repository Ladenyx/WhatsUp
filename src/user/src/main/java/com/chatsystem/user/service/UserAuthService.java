package com.chatsystem.user.service;

import com.chatsystem.common.api.ApiHeaders;
import com.chatsystem.common.dto.profile.ProfileData;
import com.chatsystem.common.dto.profile.ProfileUpdateRequest;
import com.chatsystem.common.domain.SessionScope;
import com.chatsystem.common.dto.auth.AuthNextAction;
import com.chatsystem.common.dto.auth.LoginRequest;
import com.chatsystem.common.dto.auth.LoginResponse;
import com.chatsystem.common.dto.auth.RegistrationRequest;
import com.chatsystem.desktop.client.ClientConfig;
import com.chatsystem.desktop.client.ClientSessionStore;
import com.chatsystem.desktop.client.RestApiClient;
import java.util.concurrent.CompletableFuture;

/** User authentication and the in-memory session shared by this window's client requests. */
public final class UserAuthService {
    private static final String AUTH_PATH = ApiHeaders.API_V1_PREFIX + "/auth";

    private final ClientSessionStore sessionStore = new ClientSessionStore();
    private final RestApiClient restApiClient;

    public UserAuthService(ClientConfig config) {
        restApiClient = new RestApiClient(config, sessionStore);
    }

    public ClientSessionStore sessionStore() {
        return sessionStore;
    }

    public CompletableFuture<Void> register(RegistrationRequest request) {
        return restApiClient.postEmptyAsync(AUTH_PATH + "/registrations", request);
    }

    public CompletableFuture<LoginResponse> login(String username, String password) {
        var request = new LoginRequest(username, password, SessionScope.USER_CLIENT, sessionStore.launchId());
        return restApiClient.postAsync(AUTH_PATH + "/login", request, LoginResponse.class);
    }

    /** Apply a grant only after the sign-in controller accepts the current, non-stale response. */
    public boolean acceptLogin(LoginResponse response) {
        if (response == null || response.nextAction() != AuthNextAction.SESSION_GRANTED
                || response.session().scope() != SessionScope.USER_CLIENT) {
            return false;
        }
        sessionStore.updateSession(response.sessionToken(), response.session());
        return true;
    }

    public CompletableFuture<ProfileData> getProfile() {
        return restApiClient.getAsync(ApiHeaders.API_V1_PREFIX + "/profile", ProfileData.class);
    }

    public CompletableFuture<ProfileData> updateProfile(ProfileUpdateRequest request) {
        return restApiClient.patchAsync(ApiHeaders.API_V1_PREFIX + "/profile", request, ProfileData.class);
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
