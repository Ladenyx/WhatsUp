package com.chatsystem.server.relationship;

import com.chatsystem.common.domain.PresenceStatus;
import com.chatsystem.common.dto.relationship.FriendDto;
import com.chatsystem.server.socket.PresenceService;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Relationship use cases; all pair mutations acquire DEC-03's lock before eligibility reads. */
@Service
public class RelationshipService {
    private final RelationshipRepository repository;
    private final PresenceService presence;

    public RelationshipService(RelationshipRepository repository, PresenceService presence) {
        this.repository = repository;
        this.presence = presence;
    }

    @Transactional(readOnly = true)
    public List<FriendDto> friends(UUID userId, String name, boolean onlineOnly) {
        return repository.findFriends(userId, name).stream()
                .map(user -> new FriendDto(user.userId(), user.username(), user.fullName(),
                        presence.isOnline(user.userId()) ? PresenceStatus.ONLINE : PresenceStatus.OFFLINE))
                .filter(user -> !onlineOnly || user.presence() == PresenceStatus.ONLINE)
                .toList();
    }
}
