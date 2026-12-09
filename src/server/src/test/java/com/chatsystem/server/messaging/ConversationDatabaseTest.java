package com.chatsystem.server.messaging;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.mock;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.dto.messaging.SendMessageRequest;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.socket.PresenceService;
import com.chatsystem.server.socket.SocketEventDispatcher;
import java.util.HashSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Run against a disposable database bootstrapped with script/schema.sql. */
@EnabledIfSystemProperty(named="chatsystem.dbTests", matches="true")
class ConversationDatabaseTest {
    @Test
    void persistsOfflineHistoryPaginatesAndEnforcesPermissionsAndIdempotency() {
        var source=new DriverManagerDataSource(System.getProperty("chatsystem.test.db-url"),
                System.getProperty("chatsystem.test.db-user","chatsystem_test"),
                System.getProperty("chatsystem.test.db-password",""));
        var jdbc=new JdbcTemplate(source);
        var repository=new ConversationRepository(jdbc);
        var transactions=new DataSourceTransactionManager(source);
        var service=new ConversationService(repository,transactions,mock(SocketEventDispatcher.class),mock(PresenceService.class));
        UUID a=createUser(jdbc),b=createUser(jdbc),outsider=createUser(jdbc);
        UUID conversation=service.openDirect(a,b,null);
        assertThat(service.openDirect(b,a,null)).isEqualTo(conversation);
        UUID firstId=UUID.randomUUID();
        var first=new SendMessageRequest(firstId,conversation,"offline first",null,null);
        service.send(a,first,UUID.randomUUID());
        service.send(a,first,UUID.randomUUID());
        for (int i=0;i<51;i++) service.send(a,
                new SendMessageRequest(UUID.randomUUID(),conversation,"older page "+i,null,null),UUID.randomUUID());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM messages WHERE conversation_id=?",Integer.class,conversation)).isEqualTo(52);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM message_send_events WHERE message_id=?",Integer.class,firstId)).isEqualTo(1);
        var recent=service.history(b,conversation,50,null);
        assertThat(recent.items()).hasSize(50);
        assertThat(recent.hasMoreOlder()).isTrue();
        var old=service.history(b,conversation,50,recent.nextCursor());
        assertThat(old.items()).hasSize(2);
        assertThat(old.items().getFirst().id()).isEqualTo(firstId);
        var ids=new HashSet<UUID>();
        recent.items().forEach(message -> ids.add(message.id()));
        old.items().forEach(message -> ids.add(message.id()));
        assertThat(ids).hasSize(52);
        assertThatThrownBy(() -> service.history(outsider,conversation,50,null))
                .isInstanceOfSatisfying(ApiException.class,e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.NOT_CONVERSATION_MEMBER));
        jdbc.update("INSERT INTO blocks(blocker_id,blocked_id) VALUES (?,?)",b,a);
        assertThatThrownBy(() -> service.send(a,new SendMessageRequest(UUID.randomUUID(),conversation,"blocked",null,null),UUID.randomUUID()))
                .isInstanceOfSatisfying(ApiException.class,e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.BLOCKED_BY_RELATIONSHIP));
        assertThat(service.history(b,conversation,50,null).items()).hasSize(50);
        jdbc.update("INSERT INTO message_deletions(message_id,user_id) VALUES (?,?)",firstId,a);
        assertThat(service.history(a,conversation,50,recent.nextCursor()).items()).hasSize(1);
        assertThat(service.history(b,conversation,50,recent.nextCursor()).items()).hasSize(2);
        assertThatThrownBy(() -> service.history(a,conversation,51,null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.history(a,conversation,50,"bad-cursor")).isInstanceOf(ApiException.class);
        assertThat(service.list(b,50,null).items()).extracting(row -> row.id()).contains(conversation);
        // New repository/service instances read the same history without any in-memory socket/event state.
        var restarted=new ConversationService(new ConversationRepository(jdbc),transactions,
                mock(SocketEventDispatcher.class),mock(PresenceService.class));
        assertThat(restarted.history(b,conversation,50,recent.nextCursor()).items()).hasSize(2);
    }

    @Test
    void deletesSearchesAndOpensAnchorsWithoutChangingOtherUsersHistory() {
        var source = new DriverManagerDataSource(System.getProperty("chatsystem.test.db-url"),
                System.getProperty("chatsystem.test.db-user", "chatsystem_test"),
                System.getProperty("chatsystem.test.db-password", ""));
        var jdbc = new JdbcTemplate(source);
        var repository = new ConversationRepository(jdbc);
        var service = new ConversationService(repository, new DataSourceTransactionManager(source),
                mock(SocketEventDispatcher.class), mock(PresenceService.class));
        UUID a = createUser(jdbc), b = createUser(jdbc), c = createUser(jdbc);
        UUID ab = service.openDirect(a, b, null), ac = service.openDirect(a, c, null);
        String term = "Needle_%";
        var first = service.send(a, new SendMessageRequest(UUID.randomUUID(), ab, term + " old", null, null), UUID.randomUUID());
        var second = service.send(b, new SendMessageRequest(UUID.randomUUID(), ab, term + " reply", null, null), UUID.randomUUID());
        for (int n = 0; n < 52; n++) service.send(a,
                new SendMessageRequest(UUID.randomUUID(), ab, "page " + n, null, null), UUID.randomUUID());
        var elsewhere = service.send(a, new SendMessageRequest(UUID.randomUUID(), ac, term + " other", null, null), UUID.randomUUID());
        assertThat(service.search(a, ab, "needle_%", 50, null).items()).hasSize(2);
        assertThat(service.search(a, null, "needle_%", 50, null).items()).hasSize(3);
        assertThat(service.search(c, null, "needle_%", 50, null).items()).hasSize(1);
        var matches = service.search(a, null, "needle_%", 1, null);
        assertThat(matches.hasMore()).isTrue();
        assertThat(service.search(a, null, "needle_%", 1, matches.nextCursor()).items().getFirst().messageId())
                .isNotEqualTo(matches.items().getFirst().messageId());
        var around = service.history(a, ab, 50, null, null, first.id());
        assertThat(around.anchorMessageId()).isEqualTo(first.id());
        assertThat(around.items()).extracting(message -> message.id()).contains(first.id());
        assertThat(around.hasMoreNewer()).isTrue();
        assertThat(service.history(a, ab, 50, null, around.newerCursor(), null).items()).isNotEmpty();
        assertThatThrownBy(() -> service.deleteForSelf(a, ab, java.util.List.of(first.id(), elsewhere.id())))
                .isInstanceOf(ApiException.class);
        assertThat(service.search(a, ab, "needle_%", 50, null).items()).hasSize(2);
        service.deleteForSelf(a, ab, java.util.List.of(first.id()));
        service.deleteForSelf(a, ab, java.util.List.of(first.id(), second.id()));
        assertThat(service.search(a, ab, "needle_%", 50, null).items()).isEmpty();
        assertThat(service.search(b, ab, "needle_%", 50, null).items()).hasSize(2);
        assertThatThrownBy(() -> service.history(a, ab, 50, null, null, first.id())).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.clearHistory(c, ab, second.id())).isInstanceOf(ApiException.class);
        UUID boundary = service.history(a, ab, 50, null).items().getLast().id();
        var fresh = service.send(b, new SendMessageRequest(UUID.randomUUID(), ab, "after confirmation", null, null), UUID.randomUUID());
        service.clearHistory(a, ab, boundary);
        service.clearHistory(a, ab, boundary);
        assertThat(service.history(a, ab, 50, null).items()).extracting(message -> message.id()).containsExactly(fresh.id());
        assertThat(service.list(a, 50, null).items().stream().filter(row -> row.id().equals(ab)).findFirst().orElseThrow()
                .lastMessagePreview()).isEqualTo("after confirmation");
        var reopened = new ConversationService(repository, new DataSourceTransactionManager(source),
                mock(SocketEventDispatcher.class), mock(PresenceService.class));
        assertThat(reopened.history(a, ab, 50, null).items()).hasSize(1);
        assertThat(reopened.history(b, ab, 50, null).items()).hasSize(50);
    }

    private UUID createUser(JdbcTemplate jdbc) {
        UUID id=UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users(id,username,email,full_name,password_hash,email_verified_at)
                VALUES (?,?,?,?,?,CURRENT_TIMESTAMP)
                """,id,"test_"+id.toString().substring(0,20),id+"@example.test","Chat test","unused-test-hash");
        return id;
    }
}
