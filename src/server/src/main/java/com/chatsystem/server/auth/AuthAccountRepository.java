package com.chatsystem.server.auth;

import com.chatsystem.common.domain.SessionScope;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Persistence port for account registration, lookup, and login writes. */
public interface AuthAccountRepository {
    boolean insertRegisteredUser(RegistrationProfile profile, String passwordHash);

    Optional<AuthAccountRecord> findByUsernameIgnoreCase(String username);

    UUID insertSession(UUID userId, SessionScope scope, String tokenHash, Instant createdAt);

    void insertLoginLog(UUID userId, SessionScope scope, Instant loginAt);

    void recordAppOpen(UUID userId, UUID launchId, SessionScope scope);
}
