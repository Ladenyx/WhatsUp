package com.chatsystem.server.relationship;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.FriendRequestCancelReason;
import com.chatsystem.common.domain.FriendRequestStatus;
import com.chatsystem.common.dto.relationship.FriendRequestDto;
import com.chatsystem.server.api.ApiException;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

class FriendRequestCancellationTest {
    private final RelationshipRepository repository = mock(RelationshipRepository.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final Instant now = Instant.parse("2026-12-09T00:00:00Z");
    private final UUID sender = UUID.randomUUID(), recipient = UUID.randomUUID(), id = UUID.randomUUID();
    private final FriendRequestService service = new FriendRequestService(repository, events, Clock.fixed(now, ZoneOffset.UTC));

    private FriendRequestDto request(FriendRequestStatus status, FriendRequestCancelReason reason) {
        return new FriendRequestDto(id, sender, recipient, "sender01", "Sender", status, reason,
                now.minusSeconds(60), status == FriendRequestStatus.PENDING ? null : now);
    }

    @Test void senderWithdrawsPendingWithPairLockAndOnePostCommitInvalidation() {
        var pending = request(FriendRequestStatus.PENDING, null);
        var canceled = request(FriendRequestStatus.CANCELLED, FriendRequestCancelReason.SENDER_WITHDREW);
        when(repository.findRequest(id)).thenReturn(Optional.of(pending), Optional.of(pending), Optional.of(canceled));
        when(repository.withdrawPendingRequest(id, sender, recipient, now)).thenReturn(1);
        assertThat(service.cancel(sender, id)).isEqualTo(canceled);
        var order = inOrder(repository);
        order.verify(repository).findRequest(id);
        order.verify(repository).lockPair(sender, recipient);
        order.verify(repository).findRequest(id);
        order.verify(repository).withdrawPendingRequest(id, sender, recipient, now);
        order.verify(repository).findRequest(id);
        order.verifyNoMoreInteractions(); // No changes to friendship, blocks, messages or groups.
        verify(events).publishEvent(any(RelationshipNotifications.Change.class));
    }

    @Test void recipientAndUnrelatedAccountCannotWithdrawAndMissingRequestIsNotFound() {
        when(repository.findRequest(id)).thenReturn(Optional.of(request(FriendRequestStatus.PENDING, null)));
        for (UUID actor : List.of(recipient, UUID.randomUUID())) {
            assertThatThrownBy(() -> service.cancel(actor, id)).isInstanceOfSatisfying(ApiException.class,
                    e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
        }
        when(repository.findRequest(id)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.cancel(sender, id)).isInstanceOf(ApiException.class);
        verify(repository, never()).withdrawPendingRequest(any(), any(), any(), any());
        verify(repository, never()).lockPair(any(), any());
        verifyNoInteractions(events);
    }

    @Test void acceptWinningTheRaceCannotBeUndoneByWithdrawal() {
        var accepted = request(FriendRequestStatus.ACCEPTED, null);
        when(repository.findRequest(id)).thenReturn(Optional.of(request(FriendRequestStatus.PENDING, null)), Optional.of(accepted));
        assertThat(service.cancel(sender, id)).isEqualTo(accepted);
        verify(repository, never()).withdrawPendingRequest(any(), any(), any(), any());
        verify(repository, never()).deleteFriendship(any(), any());
        verifyNoInteractions(events);
    }

    @Test void repeatWithdrawalAndOtherResolvedStatesKeepTheirOriginalReasonAndTimestamp() {
        var resolved = List.of(request(FriendRequestStatus.REJECTED, null),
                request(FriendRequestStatus.CANCELLED, FriendRequestCancelReason.BLOCKED),
                request(FriendRequestStatus.CANCELLED, FriendRequestCancelReason.SENDER_WITHDREW));
        for (var value : resolved) {
            when(repository.findRequest(id)).thenReturn(Optional.of(value));
            assertThat(service.cancel(sender, id)).isEqualTo(value);
        }
        verify(repository, never()).withdrawPendingRequest(any(), any(), any(), any());
        verifyNoInteractions(events);
    }

    @Test void withdrawalWinningTheRacePreventsLaterAcceptanceFromCreatingFriendship() {
        var canceled = request(FriendRequestStatus.CANCELLED, FriendRequestCancelReason.SENDER_WITHDREW);
        when(repository.findRequest(id)).thenReturn(Optional.of(canceled));
        assertThat(service.resolve(recipient, id, true)).isEqualTo(canceled);
        verify(repository, never()).resolvePendingRequest(any(), any(), any(), any(), any());
        verify(repository, never()).insertFriendship(any(), any());
        verifyNoInteractions(events);
    }
}
