package com.chatsystem.user.service;

import static org.junit.jupiter.api.Assertions.*;
import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.crypto.E2eeBackupCrypto;
import com.chatsystem.common.dto.messaging.SendMessageRequest;
import com.chatsystem.desktop.client.ApiClientException;
import com.chatsystem.desktop.client.ClientConfig;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/** Run alone against a fresh disposable database with demo-seed.sql. */
@EnabledIfSystemProperty(named = "chatsystem.recoveryTests", matches = "true")
class E2eeRecoveryLiveTest {
    @Test void offlineSourceRecoverySurvivesRestartAndCodeChange(@TempDir Path root) {
        var config = ClientConfig.fromSystemPropertiesOrDefaults();
        var group = UUID.randomUUID();
        var code = E2eeBackupCrypto.generateCode();
        var second = root.resolve("second");
        try (var a = new UserChatService(config, root.resolve("first"));
             var peer = new UserChatService(config, root.resolve("peer"))) {
            a.login("user01", "User@123").join();
            peer.login("user02", "User@123").join();
            a.connect().join();
            var user = peer.session().sessionInfo().orElseThrow().user().id();
            a.createGroup(group, "Backup test", List.of(user)).join();
            a.sendGroup(new SendMessageRequest(UUID.randomUUID(), group, "History", null, null)).join();
            var status = a.recovery().status().join();
            assertNull(status.current());
            a.recovery().saveBackup(status, "", code).join();
        }
        try (var b = new UserChatService(config, second)) {
            b.login("user01", "User@123").join();
            var error = assertThrows(CompletionException.class, () -> b.prepareGroup(group).join());
            var denied = assertInstanceOf(ApiClientException.class, error.getCause());
            assertEquals(403, denied.httpStatus());
            assertEquals(ErrorCode.E2EE_DEVICE_UNTRUSTED, denied.apiError().orElseThrow().code());
            assertThrows(CompletionException.class, () -> b.recovery().restoreBackup(E2eeBackupCrypto.generateCode()).join());
            var status = b.recovery().status().join();
            assertFalse(status.trusted());
            assertEquals(1, status.current().revision());
            assertTrue(b.recovery().restoreBackup(code).join());
            assertEquals("History", b.messageText(b.history(group, null).join().items().getFirst()));
            b.recovery().saveBackup(b.recovery().status().join(), code, E2eeBackupCrypto.generateCode()).join();
            assertThrows(CompletionException.class, () -> b.recovery().restoreBackup(code).join());
        }
        try (var restarted = new UserChatService(config, second)) {
            restarted.login("user01", "User@123").join();
            var status = restarted.recovery().status().join();
            assertTrue(restarted.recovery().synced(status));
            assertEquals(2, status.current().revision());
            assertEquals(1, status.replaced().size());
            assertEquals("History", restarted.messageText(restarted.history(group, null).join().items().getFirst()));
        }
    }
}
