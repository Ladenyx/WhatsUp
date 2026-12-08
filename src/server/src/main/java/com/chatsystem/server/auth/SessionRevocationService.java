package com.chatsystem.server.auth;

import com.chatsystem.common.socket.SessionRevocationReason;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Coordinates database revocation and immediate TCP Socket termination for revoked sessions. */
@Service
public class SessionRevocationService {
    private final SessionRepository sessionRepository;
    private final SessionRevocationPublisher revocationPublisher;
    private final Clock clock;

    public SessionRevocationService(
            SessionRepository sessionRepository,
            SessionRevocationPublisher revocationPublisher,
            Clock clock
    ) {
        this.sessionRepository = Objects.requireNonNull(sessionRepository, "sessionRepository");
        this.revocationPublisher = Objects.requireNonNull(revocationPublisher, "revocationPublisher");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public boolean revokeSingle(UUID sessionId, SessionRevocationReason reason, String message) {
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(message, "message");
        boolean revoked = sessionRepository.revokeSession(sessionId, clock.instant());
        if (revoked) {
            publishAfterCommit(sessionId, reason, message);
        }
        return revoked;
    }

    public List<UUID> revokeAllForUser(
            UUID userId,
            SessionRevocationReason reason,
            String message,
            UUID excludedSessionId
    ) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(message, "message");
        List<UUID> revokedIds = sessionRepository.revokeAllUserSessions(userId, clock.instant(), excludedSessionId);
        revokedIds.forEach(sessionId -> publishAfterCommit(sessionId, reason, message));
        return revokedIds;
    }

    public List<UUID> revokeActiveAdminSessions(
            UUID userId,
            SessionRevocationReason reason,
            String message,
            UUID excludedSessionId
    ) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(message, "message");
        List<UUID> revokedIds = sessionRepository.revokeActiveAdminSessions(userId, clock.instant(), excludedSessionId);
        revokedIds.forEach(sessionId -> publishAfterCommit(sessionId, reason, message));
        return revokedIds;
    }
    private void publishAfterCommit(UUID sessionId, SessionRevocationReason reason, String message) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            revocationPublisher.publishSessionRevoked(sessionId, reason, message);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                revocationPublisher.publishSessionRevoked(sessionId, reason, message);
            }
        });
    }
}
