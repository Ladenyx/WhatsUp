package com.chatsystem.server.relationship;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.chatsystem.common.domain.FriendRequestStatus;
import com.chatsystem.common.dto.relationship.UserSearchResultDto;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class RelationshipRepositoryTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final RelationshipPairLock lock = mock(RelationshipPairLock.class);
    private final RelationshipRepository repository = new RelationshipRepository(jdbc, lock);
    private final UUID alice = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private final UUID bob = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff");
    private final UUID request = UUID.fromString("00000000-0000-0000-0000-000000000003");
    private final Instant now = Instant.parse("2026-12-08T00:00:00Z");

    @Test
    void friendFilterIsTrimmedLiteralAndExcludesBlockedOrInactiveAccounts() {
        repository.findFriends(alice, "  Mi%_nh  ");
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq(alice), eq("Mi%_nh"));
        assertThat(sql.getValue()).contains("strpos(lower(u.full_name), lower(?))", "u.status = 'ACTIVE'",
                "b.blocker_id = v.id", "b.blocked_id = v.id", "ORDER BY lower(u.full_name), lower(u.username), u.id");
        repository.findFriends(alice, null);
        verify(jdbc).query(anyString(), any(RowMapper.class), eq(alice), eq(""));
    }

    @Test
    void searchUsesLiteralNameAndUsernameAndHidesBothBlockDirections() {
        repository.searchUsers(alice, "  @Mi%_nh  ");
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq(alice), eq("@Mi%_nh"), eq("Mi%_nh"));
        assertThat(sql.getValue()).contains("u.id <> v.id", "u.status = 'ACTIVE'", "b.blocker_id = v.id",
                "b.blocked_id = v.id", "strpos(lower(u.username), lower(?))", "'INCOMING'", "'OUTGOING'");
    }

    @Test
    void rejectsEmptySearchWithoutRunningSql() {
        for (String query : new String[] {null, "", "   ", " @ "}) {
            assertThatThrownBy(() -> repository.searchUsers(alice, query)).isInstanceOf(IllegalArgumentException.class);
        }
        verifyNoInteractions(jdbc);
    }

    @Test
    void everyMutationLocksThePairBeforeWritingAndUsesCanonicalFriendshipOrder() {
        repository.insertRequest(request, alice, bob, now);
        repository.resolvePendingRequest(request, alice, bob, FriendRequestStatus.ACCEPTED, now);
        repository.insertFriendship(alice, bob);
        repository.deleteFriendship(alice, bob);
        repository.insertBlock(alice, bob);
        repository.cancelPendingRequests(alice, bob, now);
        repository.deleteBlock(alice, bob);
        var ordered = inOrder(lock, jdbc);
        ordered.verify(lock).lock(alice, bob);
        ordered.verify(jdbc).update(anyString(), eq(request), eq(alice), eq(bob), eq(Timestamp.from(now)));
        ordered.verify(lock).lock(alice, bob);
        ordered.verify(jdbc).update(anyString(), eq("ACCEPTED"), eq(Timestamp.from(now)), eq(request), eq(alice), eq(bob));
        ArgumentCaptor<String> friendshipSql = ArgumentCaptor.forClass(String.class);
        ordered.verify(lock).lock(alice, bob);
        ordered.verify(jdbc).update(friendshipSql.capture(), eq(alice), eq(bob), eq(alice), eq(bob));
        assertThat(friendshipSql.getValue()).contains("LEAST(?::uuid, ?::uuid)", "GREATEST(?::uuid, ?::uuid)", "ON CONFLICT DO NOTHING");
        ordered.verify(lock).lock(alice, bob);
        ordered.verify(jdbc).update(anyString(), eq(alice), eq(bob), eq(alice), eq(bob));
        ordered.verify(lock).lock(alice, bob);
        ordered.verify(jdbc).update(anyString(), eq(alice), eq(bob));
        ordered.verify(lock).lock(alice, bob);
        ArgumentCaptor<String> cancelSql = ArgumentCaptor.forClass(String.class);
        ordered.verify(jdbc).update(cancelSql.capture(), eq(Timestamp.from(now)), eq(alice), eq(bob), eq(bob), eq(alice));
        assertThat(cancelSql.getValue()).contains("status = 'CANCELLED'", "cancel_reason = 'BLOCKED'", "status = 'PENDING'");
        ordered.verify(lock).lock(alice, bob);
        ArgumentCaptor<String> unblockSql = ArgumentCaptor.forClass(String.class);
        ordered.verify(jdbc).update(unblockSql.capture(), eq(alice), eq(bob));
        assertThat(unblockSql.getValue()).contains("WHERE blocker_id = ? AND blocked_id = ?");
        ordered.verifyNoMoreInteractions();
    }

    @Test
    void senderWithdrawalOnlyUpdatesItsMatchingPendingRequest() {
        repository.withdrawPendingRequest(request, alice, bob, now);
        var order = inOrder(lock, jdbc);
        order.verify(lock).lock(alice, bob);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        order.verify(jdbc).update(sql.capture(), eq(Timestamp.from(now)), eq(request), eq(alice), eq(bob));
        assertThat(sql.getValue()).contains("status = 'CANCELLED'", "cancel_reason = 'SENDER_WITHDREW'",
                "sender_id = ? AND recipient_id = ? AND status = 'PENDING'");
        order.verifyNoMoreInteractions();
    }

    @Test
    void doesNotOverwriteResolvedRequestsOrAllowInvalidDecisionStates() {
        repository.resolvePendingRequest(request, alice, bob, FriendRequestStatus.REJECTED, now);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(sql.capture(), eq("REJECTED"), eq(Timestamp.from(now)), eq(request), eq(alice), eq(bob));
        assertThat(sql.getValue()).contains("status = 'PENDING'", "sender_id = ? AND recipient_id = ?");
        assertThatThrownBy(() -> repository.resolvePendingRequest(request, alice, bob, FriendRequestStatus.PENDING, now))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> repository.resolvePendingRequest(request, alice, bob, FriendRequestStatus.CANCELLED, now))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void lockAndDatabaseFailuresPropagateInsteadOfPretendingSuccess() {
        doThrow(new IllegalStateException("No transaction")).when(lock).lock(alice, bob);
        assertThatThrownBy(() -> repository.insertFriendship(alice, bob)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(jdbc);
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(alice), eq(bob), eq(bob), eq(alice)))
                .thenThrow(new DataAccessResourceFailureException("DB unavailable"));
        assertThatThrownBy(() -> repository.isBlocked(alice, bob)).isInstanceOf(DataAccessResourceFailureException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void mapsPendingSearchRequestWithoutPublishingPrivateAccountFields() throws Exception {
        var rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(bob);
        when(rs.getString("username")).thenReturn("bob001");
        when(rs.getString("full_name")).thenReturn("Bob");
        when(rs.getString("relationship")).thenReturn("INCOMING");
        when(rs.getObject("request_id", UUID.class)).thenReturn(request);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(alice), eq("Bob"), eq("Bob")))
                .thenAnswer(call -> List.of(((RowMapper<UserSearchResultDto>) call.getArgument(1)).mapRow(rs, 0)));
        assertThat(repository.searchUsers(alice, "Bob")).containsExactly(
                new UserSearchResultDto(bob, "bob001", "Bob", UserSearchResultDto.Relationship.INCOMING, request));
    }
}
