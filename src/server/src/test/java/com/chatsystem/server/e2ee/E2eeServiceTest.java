package com.chatsystem.server.e2ee;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.crypto.GroupCrypto;
import com.chatsystem.common.crypto.E2eeBackupCrypto;
import com.chatsystem.common.crypto.GroupCrypto.Identity;
import com.chatsystem.common.dto.e2ee.E2eeModels.*;
import com.chatsystem.common.dto.group.GroupRequests;
import com.chatsystem.common.dto.messaging.SendMessageRequest;
import com.chatsystem.server.api.ApiException;
import com.chatsystem.server.group.*;
import com.chatsystem.server.messaging.*;
import com.chatsystem.server.socket.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.*;

class E2eeServiceTest {
    @Test void registeredDeviceCannotChangeOwnerOrPublicKeys() {
        var repo = mock(E2eeRepository.class);
        var manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        var service = new E2eeService(repo, mock(GroupRepository.class), manager, mock(SocketEventDispatcher.class));
        var device = GroupCrypto.identity().device();
        when(repo.device(device.id())).thenReturn(device);
        assertThat(service.register(device.userId(), device.id(), device)).isEqualTo(device);
        var other = GroupCrypto.identity(device.userId()).device();
        var changed = new Device(device.id(), device.userId(), other.encryptionPublicKey(), other.signingPublicKey());
        when(repo.deviceExists(device.id())).thenReturn(true);
        assertThatThrownBy(() -> service.register(device.userId(), device.id(), changed)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.register(UUID.randomUUID(), device.id(), device)).isInstanceOf(ApiException.class);
        verify(repo, never()).insertDevice(any(), anyBoolean());
    }

    @Test void trustAndRecoveryRequireCurrentProofAndTrustedWriters() {
        var repo = mock(E2eeRepository.class);
        var manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        var service = new E2eeService(repo, mock(GroupRepository.class), manager, mock(SocketEventDispatcher.class));
        var a = GroupCrypto.identity();
        UUID user = a.device().userId(), actor = a.device().id();
        var b = GroupCrypto.identity(user);
        UUID target = b.device().id(), group = UUID.randomUUID();
        service.register(user, actor, a.device());
        verify(repo).insertDevice(a.device(), true);
        when(repo.hasHistory(user)).thenReturn(true);
        service.register(user, target, b.device());
        verify(repo).insertDevice(b.device(), false);
        when(repo.device(actor)).thenReturn(a.device());
        when(repo.device(target)).thenReturn(b.device());
        when(repo.trusted(actor)).thenReturn(true);
        assertThatThrownBy(() -> service.context(user, target, group, List.of()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.E2EE_DEVICE_UNTRUSTED));
        assertThatThrownBy(() -> service.initialize(user, target, group, null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.share(user, target, group, new Share(List.of()))).isInstanceOf(ApiException.class);
        var approval = E2eeBackupCrypto.approve(a, b.device());
        assertThatThrownBy(() -> service.approve(user, target, target, approval)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.approve(user, actor, target, E2eeBackupCrypto.approve(a, a.device())))
                .isInstanceOf(ApiException.class);
        service.approve(user, actor, target, approval);
        verify(repo).trust(target, actor, approval);
        var code = E2eeBackupCrypto.generateCode();
        var write = E2eeBackupCrypto.seal(a, 0, code, Map.of());
        assertThatThrownBy(() -> service.replace(user, target, write)).isInstanceOf(ApiException.class);
        service.replace(user, actor, write);
        when(repo.current(user)).thenReturn(write.backup());
        assertThatThrownBy(() -> service.replace(user, actor, write))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.E2EE_BACKUP_REVISION_CONFLICT));
        var contents = E2eeBackupCrypto.open(user, write.backup(), code);
        var proof = E2eeBackupCrypto.recover(b, 1, contents);
        assertThatThrownBy(() -> service.recover(user, target, target, E2eeBackupCrypto.recover(b, 2, contents)))
                .isInstanceOf(ApiException.class);
        service.recover(user, target, target, proof);
        verify(repo).trust(target, null, proof);
        when(repo.trusted(target)).thenReturn(true);
        assertThatThrownBy(() -> service.recover(user, target, target, proof)).isInstanceOf(ApiException.class);
        service.revoke(user, actor, target, E2eeBackupCrypto.revoke(a, b.device()));
        verify(repo).revoke(target);
    }

    @Test
    @EnabledIfSystemProperty(named = "chatsystem.dbTests", matches = "true")
    void postgresDeviceLifecycleAndRevisionRetention() {
        var source = new DriverManagerDataSource(System.getProperty("chatsystem.test.db-url"),
                System.getProperty("chatsystem.test.db-user", "chatsystem_test"), System.getProperty("chatsystem.test.db-password", ""));
        var jdbc = new JdbcTemplate(source);
        var repo = new E2eeRepository(jdbc);
        var service = new E2eeService(repo, new GroupRepository(jdbc), new DataSourceTransactionManager(source),
                mock(SocketEventDispatcher.class));
        UUID user = user(jdbc);
        var a = GroupCrypto.identity(user);
        var b = GroupCrypto.identity(user);
        var c = GroupCrypto.identity(user);
        UUID actor = a.device().id(), target = b.device().id(), third = c.device().id();
        for (var id : List.of(a, b, c)) service.register(user, id.device().id(), id.device());
        assertThat(repo.devices(List.of(user))).containsExactly(a.device());
        assertThat(service.current(user, target).trusted()).isFalse();
        assertThat(repo.canReplayTrustRequest(user, actor, target)).isTrue();
        assertThat(repo.canReplayTrustRequest(user, third, target)).isFalse();
        service.approve(user, actor, target, E2eeBackupCrypto.approve(a, b.device()));
        assertThat(repo.canReplayTrustRequest(user, actor, target)).isFalse();
        service.revoke(user, actor, target, E2eeBackupCrypto.revoke(a, b.device()));
        assertThat(repo.canReplayTrustRequest(user, target, third)).isFalse();
        assertThatThrownBy(() -> service.requireDevice(user, target)).isInstanceOf(ApiException.class);
        var code = E2eeBackupCrypto.generateCode();
        var backup = service.replace(user, actor, E2eeBackupCrypto.seal(a, 0, code, Map.of()));
        service.recover(user, third, third, E2eeBackupCrypto.recover(c, 1, E2eeBackupCrypto.open(user, backup, code)));
        service.replace(user, third, E2eeBackupCrypto.seal(c, 1, E2eeBackupCrypto.generateCode(), Map.of()));
        assertThat(service.current(user, third).current().revision()).isEqualTo(2);
        assertThat(service.current(user, third).replaced()).extracting(Replaced::revision).containsExactly(1L);
        assertThat(service.devices(user)).hasSize(3);
        assertThat(repo.devices(List.of(user))).containsExactlyInAnyOrder(a.device(), c.device());
    }

    @Test
    @EnabledIfSystemProperty(named = "chatsystem.dbTests", matches = "true")
    void encryptedMessagesAndMembershipRotateAtomicallyInPostgres() {
        var source = new DriverManagerDataSource(System.getProperty("chatsystem.test.db-url"),
                System.getProperty("chatsystem.test.db-user", "chatsystem_test"), System.getProperty("chatsystem.test.db-password", ""));
        var jdbc = new JdbcTemplate(source);
        var manager = new DataSourceTransactionManager(source);
        var dispatcher = mock(SocketEventDispatcher.class);
        var groups = new GroupRepository(jdbc);
        var keys = new E2eeRepository(jdbc);
        var service = new E2eeService(keys, groups, manager, dispatcher);
        var management = new GroupService(groups, manager, dispatcher, service);
        var messages = new ConversationService(new ConversationRepository(jdbc), manager, dispatcher, mock(PresenceService.class));
        var a = GroupCrypto.identity(user(jdbc)); var b = GroupCrypto.identity(user(jdbc)); var c = GroupCrypto.identity(user(jdbc));
        for (var target : List.of(b, c)) jdbc.update("INSERT INTO friendships(user_low_id,user_high_id) VALUES (LEAST(?::uuid,?::uuid),GREATEST(?::uuid,?::uuid))",
                a.device().userId(), target.device().userId(), a.device().userId(), target.device().userId());
        for (var identity : List.of(a, b, c)) service.register(identity.device().userId(), identity.device().id(), identity.device());
        UUID group = UUID.randomUUID();
        management.create(a.device().userId(), new GroupRequests.Create(group, "Crypto test", List.of(b.device().userId())));
        byte[] firstKey = GroupCrypto.groupKey(); UUID first = UUID.randomUUID();
        var initial = rotation(group, null, first, firstKey, a, List.of(a, b));
        service.initialize(a.device().userId(), a.device().id(), group, initial);
        var request = encrypted(group, first, firstKey, a, "Secret group content");
        var stored = messages.send(a.device().userId(), a.device().id(), request, UUID.randomUUID());
        assertThat(messages.send(a.device().userId(), a.device().id(), request, UUID.randomUUID()).id()).isEqualTo(stored.id());
        assertThat(jdbc.queryForObject("SELECT content_plain FROM messages WHERE id=?", String.class, stored.id())).isNull();
        assertThat(jdbc.queryForObject("SELECT content_cipher FROM messages WHERE id=?", byte[].class, stored.id())).isNotEqualTo("Secret group content".getBytes());
        var bEnvelope = service.context(b.device().userId(), b.device().id(), group, List.of()).envelopes().getFirst();
        assertThat(GroupCrypto.unwrap(group, b, bEnvelope)).isEqualTo(firstKey);
        assertThat(GroupCrypto.decode(bEnvelope.wrappedKey())).isNotEqualTo(firstKey);
        assertThatThrownBy(() -> management.addMembers(a.device().userId(), group, List.of(c.device().userId())))
                .isInstanceOf(ApiException.class);
        assertThat(management.detail(a.device().userId(), group).members()).hasSize(2);
        UUID second = UUID.randomUUID(); byte[] secondKey = GroupCrypto.groupKey();
        var envelopes = new ArrayList<>(rotation(group, first, second, secondKey, a, List.of(a,b,c)).envelopes());
        envelopes.add(GroupCrypto.wrap(group, first, a, c.device(), firstKey));
        management.addMembers(a.device().userId(), a.device().id(), group, List.of(c.device().userId()), new Rotation(first, second, envelopes));
        var cContext = service.context(c.device().userId(), c.device().id(), group, List.of());
        assertThat(cContext.envelopes()).hasSize(2);
        var history = messages.history(c.device().userId(), group, 50, null);
        assertThat(history.items()).extracting(m -> m.id()).contains(stored.id());
        assertThatThrownBy(() -> messages.send(a.device().userId(), a.device().id(), encrypted(group, first, firstKey, a, "old epoch"), UUID.randomUUID()))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.E2EE_EPOCH_STALE));
        UUID third = UUID.randomUUID(); byte[] thirdKey = GroupCrypto.groupKey();
        management.removeMember(a.device().userId(), a.device().id(), group, b.device().userId(),
                rotation(group, second, third, thirdKey, a, List.of(a,c)));
        assertThat(keys.hasEnvelope(third, b.device().id())).isFalse();
        assertThatThrownBy(() -> service.context(b.device().userId(), b.device().id(), group, List.of())).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> messages.history(b.device().userId(), group, 50, null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> messages.send(b.device().userId(), b.device().id(), encrypted(group, third, thirdKey, b, "removed"), UUID.randomUUID()))
                .isInstanceOf(ApiException.class);
        var last = messages.send(a.device().userId(), a.device().id(), encrypted(group, third, thirdKey, a, "after removal"), UUID.randomUUID());
        assertThat(messages.history(c.device().userId(), group, 50, null).items()).extracting(m -> m.id()).contains(last.id());
        verify(dispatcher, never()).sendToUser(eq(b.device().userId()), eq(com.chatsystem.common.socket.SocketEventType.MESSAGE_CREATED), any(), eq(last), any());
    }

    private static Rotation rotation(UUID group, UUID expected, UUID epoch, byte[] key, Identity issuer, List<Identity> recipients) {
        return new Rotation(expected, epoch, recipients.stream().map(i -> GroupCrypto.wrap(group, epoch, issuer, i.device(), key)).toList());
    }
    private static SendMessageRequest encrypted(UUID group, UUID epoch, byte[] key, Identity sender, String text) {
        UUID id = UUID.randomUUID(); var content = GroupCrypto.encrypt(group, id, sender.device().userId(), epoch, key, text);
        return new SendMessageRequest(id, group, null, content.cipher(), content.metadata());
    }
    private static UUID user(JdbcTemplate jdbc) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,username,email,full_name,password_hash,email_verified_at) VALUES (?,?,?,?,?,CURRENT_TIMESTAMP)",
                id, "crypto_" + id.toString().substring(0,18), id + "@example.test", "Crypto test", "unused-test-hash");
        return id;
    }
}
