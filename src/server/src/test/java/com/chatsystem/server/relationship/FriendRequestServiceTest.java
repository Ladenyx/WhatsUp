package com.chatsystem.server.relationship;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.FriendRequestStatus;
import com.chatsystem.common.dto.relationship.*;
import com.chatsystem.server.api.ApiException;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

class FriendRequestServiceTest {
    private final UUID alice = UUID.randomUUID(), bob = UUID.randomUUID(), id = UUID.randomUUID();
    private final RelationshipRepository repository = mock(RelationshipRepository.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final Instant now = Instant.parse("2026-12-08T00:00:00Z");
    private final FriendRequestService service = new FriendRequestService(repository, events, Clock.fixed(now, ZoneOffset.UTC));

    @BeforeEach void availableUsers() {
        when(repository.findActiveUser(alice)).thenReturn(Optional.of(new RelationshipRepository.Contact(alice,"alice01","Alice")));
        when(repository.findActiveUser(bob)).thenReturn(Optional.of(new RelationshipRepository.Contact(bob,"bob001","Bob")));
    }
    private FriendRequestDto request(FriendRequestStatus status) {
        return new FriendRequestDto(id, alice, bob, "alice01", "Alice", status, null, now,
                status == FriendRequestStatus.PENDING ? null : now);
    }
    @Test void sendsWithPairLockBeforeEligibilityAndPublishesOnlyOneCreation() {
        var saved = request(FriendRequestStatus.PENDING);
        when(repository.findRequest(id)).thenReturn(Optional.empty(), Optional.of(saved));
        when(repository.insertRequest(id, alice, bob, now)).thenReturn(1);
        assertThat(service.send(alice, new SendFriendRequestRequest(id,bob)).created()).isTrue();
        var order=inOrder(repository);
        order.verify(repository).lockPair(alice,bob);
        order.verify(repository).findActiveUser(alice);
        order.verify(repository).findActiveUser(bob);
        verify(events).publishEvent(any(RelationshipNotifications.Change.class));
    }
    @Test void sameUuidReturnsOriginalAndCannotBeReusedForOtherContent() {
        when(repository.findRequest(id)).thenReturn(Optional.of(request(FriendRequestStatus.ACCEPTED)));
        assertThat(service.send(alice,new SendFriendRequestRequest(id,bob)).created()).isFalse();
        assertThatThrownBy(() -> service.send(bob,new SendFriendRequestRequest(id,alice)))
                .isInstanceOfSatisfying(ApiException.class,e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.IDEMPOTENCY_CONFLICT));
        verify(repository,never()).insertRequest(any(),any(),any(),any());
    }
    @Test void selfNullBlankAndEitherBlockDirectionAreRejected() {
        assertThatThrownBy(() -> service.send(alice,new SendFriendRequestRequest(id,alice))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.send(alice,new SendFriendRequestRequest(null,bob))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.search(alice," @ ")).isInstanceOf(ApiException.class);
        when(repository.isBlocked(alice,bob)).thenReturn(true);
        assertThatThrownBy(() -> service.send(alice,new SendFriendRequestRequest(id,bob)))
                .isInstanceOfSatisfying(ApiException.class,e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.BLOCKED_BY_RELATIONSHIP));
    }
    @Test void existingSameDirectionReturnsPendingButReverseDoesNotAutoAccept() {
        when(repository.findPendingRequest(alice,bob)).thenReturn(Optional.of(request(FriendRequestStatus.PENDING)));
        assertThat(service.send(alice,new SendFriendRequestRequest(UUID.randomUUID(),bob)).created()).isFalse();
        when(repository.findPendingRequest(bob,alice)).thenReturn(Optional.of(request(FriendRequestStatus.PENDING)));
        assertThatThrownBy(() -> service.send(bob,new SendFriendRequestRequest(UUID.randomUUID(),alice))).isInstanceOf(ApiException.class);
        verify(repository,never()).insertFriendship(any(),any());
    }
    @Test void onlyRecipientCanAcceptAndResolvedDecisionIsNeverOverwritten() {
        when(repository.findRequest(id)).thenReturn(Optional.of(request(FriendRequestStatus.PENDING)));
        assertThatThrownBy(() -> service.resolve(alice,id,true)).isInstanceOf(ApiException.class);
        when(repository.findRequest(id)).thenReturn(Optional.of(request(FriendRequestStatus.REJECTED)));
        assertThat(service.resolve(bob,id,true).status()).isEqualTo(FriendRequestStatus.REJECTED);
        verify(repository,never()).insertFriendship(any(),any());
    }
    @Test void acceptCreatesFriendshipButDeclineDoesNot() {
        when(repository.findRequest(id)).thenReturn(Optional.of(request(FriendRequestStatus.PENDING)),
                Optional.of(request(FriendRequestStatus.PENDING)),Optional.of(request(FriendRequestStatus.ACCEPTED)));
        when(repository.resolvePendingRequest(id,alice,bob,FriendRequestStatus.ACCEPTED,now)).thenReturn(1);
        assertThat(service.resolve(bob,id,true).status()).isEqualTo(FriendRequestStatus.ACCEPTED);
        verify(repository).insertFriendship(alice,bob);
        reset(repository);
        when(repository.findRequest(id)).thenReturn(Optional.of(request(FriendRequestStatus.PENDING)),
                Optional.of(request(FriendRequestStatus.PENDING)),Optional.of(request(FriendRequestStatus.REJECTED)));
        when(repository.resolvePendingRequest(id,alice,bob,FriendRequestStatus.REJECTED,now)).thenReturn(1);
        assertThat(service.resolve(bob,id,false).status()).isEqualTo(FriendRequestStatus.REJECTED);
        verify(repository,never()).insertFriendship(any(),any());
    }
    @Test void acceptRechecksBlocksAndExistingFriendshipPreventsNewInvite() {
        when(repository.findRequest(id)).thenReturn(Optional.of(request(FriendRequestStatus.PENDING)));
        when(repository.isBlocked(alice,bob)).thenReturn(true);
        assertThatThrownBy(() -> service.resolve(bob,id,true)).isInstanceOf(ApiException.class);
        when(repository.findRequest(id)).thenReturn(Optional.empty());
        when(repository.isBlocked(alice,bob)).thenReturn(false);
        when(repository.areFriends(alice,bob)).thenReturn(true);
        assertThatThrownBy(() -> service.send(alice,new SendFriendRequestRequest(id,bob))).isInstanceOf(ApiException.class);
    }
}
