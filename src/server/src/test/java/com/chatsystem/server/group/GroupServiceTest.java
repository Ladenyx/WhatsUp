package com.chatsystem.server.group;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.ConversationType;
import com.chatsystem.common.domain.GroupMemberRole;
import com.chatsystem.common.dto.group.GroupDetailDto;
import com.chatsystem.common.dto.group.GroupRequests;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.socket.SocketEventDispatcher;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

class GroupServiceTest {
    private final GroupRepository repository = mock(GroupRepository.class);
    private final SocketEventDispatcher dispatcher = mock(SocketEventDispatcher.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final UUID admin = UUID.randomUUID();
    private final UUID member = UUID.randomUUID();
    private final UUID group = UUID.randomUUID();
    private GroupService service;

    @BeforeEach
    void setup() {
        when(transactions.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(repository.lockConversation(group)).thenReturn(new GroupRepository.StoredGroup(group, "Test group",
                admin, Instant.now(), null, ConversationType.GROUP));
        when(repository.members(group)).thenReturn(List.of(
                new GroupDetailDto.Member(admin, "admin01", "Admin", GroupMemberRole.ADMIN),
                new GroupDetailDto.Member(member, "member01", "Member", GroupMemberRole.MEMBER)));
        service = new GroupService(repository, transactions, dispatcher, mock(com.chatsystem.server.e2ee.E2eeService.class));
    }

    @Test
    void rejectsEmptyNameAndGroupWithoutAnotherMember() {
        assertThatThrownBy(() -> service.create(admin, new GroupRequests.Create(group, " ", List.of(member))))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.create(admin, new GroupRequests.Create(group, "Group", List.of())))
                .isInstanceOf(ApiException.class);
        verify(repository, never()).insertGroup(any(), any(), any());
    }

    @Test
    void memberCannotManageGroupAndLastAdminCannotBeRemoved() {
        assertThatThrownBy(() -> service.rename(member, group, "New name"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.GROUP_ADMIN_REQUIRED));
        assertThatThrownBy(() -> service.addMembers(member, group, List.of(UUID.randomUUID())))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.grantAdmin(member, group, admin, GroupMemberRole.ADMIN))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.removeMember(admin, group, admin))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.LAST_GROUP_ADMIN_REQUIRED));
        verifyNoInteractions(dispatcher);
    }

    @Test
    void commitsBeforePublishingMetadataChange() {
        service.rename(admin, group, "New name");
        verify(repository).rename(group, "New name");
        var order = inOrder(transactions, dispatcher);
        order.verify(transactions).commit(any());
        order.verify(dispatcher).sendToUser(eq(admin), any(), isNull(), any(), isNull());
    }

    @Test
    @EnabledIfSystemProperty(named = "chatsystem.dbTests", matches = "true")
    void managesRealGroupWithFriendsPermissionsAndPersistentMembership() {
        var source = new DriverManagerDataSource(System.getProperty("chatsystem.test.db-url"),
                System.getProperty("chatsystem.test.db-user", "chatsystem_test"),
                System.getProperty("chatsystem.test.db-password", ""));
        var jdbc = new JdbcTemplate(source);
        var repo = new GroupRepository(jdbc);
        var live = new GroupService(repo, new DataSourceTransactionManager(source), dispatcher,
                new com.chatsystem.server.e2ee.E2eeService(new com.chatsystem.server.e2ee.E2eeRepository(jdbc), repo, new DataSourceTransactionManager(source), dispatcher));
        UUID a = createUser(jdbc), b = createUser(jdbc), c = createUser(jdbc), stranger = createUser(jdbc);
        jdbc.update("INSERT INTO friendships(user_low_id,user_high_id) VALUES (LEAST(?::uuid,?::uuid),GREATEST(?::uuid,?::uuid))", a,b,a,b);
        jdbc.update("INSERT INTO friendships(user_low_id,user_high_id) VALUES (LEAST(?::uuid,?::uuid),GREATEST(?::uuid,?::uuid))", a,c,a,c);
        assertThat(live.candidates(a, null)).extracting(GroupDetailDto.Candidate::userId).containsExactlyInAnyOrder(b,c);
        UUID invalid = UUID.randomUUID();
        assertThatThrownBy(() -> live.create(a, new GroupRequests.Create(invalid,"Invalid",List.of(b,stranger))))
                .isInstanceOf(ApiException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM conversations WHERE id=?", Integer.class, invalid)).isZero();
        UUID id = UUID.randomUUID();
        var request = new GroupRequests.Create(id,"Demo group",List.of(b));
        var created = live.create(a, request);
        assertThat(created.members()).hasSize(2);
        assertThat(created.members().stream().filter(m -> m.userId().equals(a)).findFirst().orElseThrow().role())
                .isEqualTo(GroupMemberRole.ADMIN);
        assertThat(live.create(a, request).id()).isEqualTo(id);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM conversations WHERE id=?",Integer.class,id)).isEqualTo(1);
        assertThatThrownBy(() -> live.rename(b,id,"Denied")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> live.removeMember(a,id,a)).isInstanceOf(ApiException.class);
        live.rename(a,id,"Renamed");
        assertThat(live.detail(b,id).name()).isEqualTo("Renamed");
        jdbc.update("INSERT INTO blocks(blocker_id,blocked_id) VALUES (?,?)",c,a);
        assertThat(live.candidates(a,id)).isEmpty();
        assertThatThrownBy(() -> live.addMembers(a,id,List.of(c))).isInstanceOf(ApiException.class);
        assertThat(live.detail(a,id).members()).hasSize(2);
        jdbc.update("DELETE FROM blocks WHERE blocker_id=? AND blocked_id=?",c,a);
        assertThat(live.addMembers(a,id,List.of(c)).members()).hasSize(3);
        assertThat(live.addMembers(a,id,List.of(c)).members()).hasSize(3);
        live.grantAdmin(a,id,b,GroupMemberRole.ADMIN);
        assertThat(live.rename(b,id,"By second admin").name()).isEqualTo("By second admin");
        assertThat(live.removeMember(b,id,c).members()).hasSize(2);
        assertThatThrownBy(() -> live.detail(c,id)).isInstanceOf(ApiException.class);
        var reopened = new GroupService(repo,new DataSourceTransactionManager(source),dispatcher,
                new com.chatsystem.server.e2ee.E2eeService(new com.chatsystem.server.e2ee.E2eeRepository(jdbc), repo, new DataSourceTransactionManager(source), dispatcher));
        assertThat(reopened.detail(a,id).members()).hasSize(2);
        assertThat(reopened.addMembers(a,id,List.of(c)).members()).hasSize(3);
    }

    @Test
    @EnabledIfSystemProperty(named = "chatsystem.dbTests", matches = "true")
    void adminListsFilteredSortedPagesAndReadsOnlyCurrentGroupRoles() {
        var source = new DriverManagerDataSource(System.getProperty("chatsystem.test.db-url"),
                System.getProperty("chatsystem.test.db-user", "chatsystem_test"), System.getProperty("chatsystem.test.db-password", ""));
        var jdbc = new JdbcTemplate(source);
        var repo = new GroupRepository(jdbc);
        UUID owner = createUser(jdbc), other = createUser(jdbc), first = UUID.randomUUID(), second = UUID.randomUUID();
        String prefix = "Lookup " + UUID.randomUUID();
        jdbc.update("INSERT INTO conversations(id,type,group_name,created_by_user_id,created_at) VALUES (?,'GROUP',?,?,CURRENT_TIMESTAMP-INTERVAL '1 day'),(?,'GROUP',?,?,CURRENT_TIMESTAMP)",
                first, prefix + " Alpha", owner, second, prefix + " Beta", owner);
        jdbc.update("INSERT INTO conversation_members(conversation_id,user_id,role) VALUES (?,?,'ADMIN'),(?,?,'MEMBER')", first,owner,first,other);
        var page = repo.adminGroups("  " + prefix.toUpperCase() + "  ", "name", com.chatsystem.common.api.SortDirection.ASC, 0, 1);
        assertThat(page.totalItems()).isEqualTo(2);
        assertThat(page.totalPages()).isEqualTo(2);
        assertThat(page.items().getFirst().id()).isEqualTo(first);
        assertThat(page.items().getFirst().memberCount()).isEqualTo(2);
        assertThat(repo.adminGroups(prefix, "createdAt", com.chatsystem.common.api.SortDirection.DESC, 0, 25).items())
                .extracting(row -> row.id()).containsExactly(second, first);
        assertThat(repo.adminGroups(prefix, "name", com.chatsystem.common.api.SortDirection.DESC, 1, 1).items().getFirst().id()).isEqualTo(first);
        assertThat(repo.adminDetail(first).members()).extracting(row -> row.role())
                .containsExactlyInAnyOrder(GroupMemberRole.ADMIN, GroupMemberRole.MEMBER);
        repo.removeMember(first, other);
        assertThat(repo.adminDetail(first).members()).hasSize(1);
        assertThatThrownBy(() -> repo.adminDetail(UUID.randomUUID())).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> repo.adminGroups(prefix, "contentPlain", com.chatsystem.common.api.SortDirection.ASC, 0, 25)).isInstanceOf(ApiException.class);
    }

    private UUID createUser(JdbcTemplate jdbc) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,username,email,full_name,password_hash,email_verified_at) VALUES (?,?,?,?,?,CURRENT_TIMESTAMP)",
                id,"group_"+id.toString().substring(0,18),id+"@example.test","Group test","unused-test-hash");
        return id;
    }
}
