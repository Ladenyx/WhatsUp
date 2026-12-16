package com.chatsystem.user.e2ee;

import static org.junit.jupiter.api.Assertions.*;
import com.chatsystem.common.crypto.GroupCrypto;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalKeyStoreTest {
    @TempDir Path directory;
    @Test void syncHintIsScopedToDeviceAndRevision() {
        var store = new LocalKeyStore(directory);
        var user = UUID.randomUUID();
        var device = store.load(user).device();
        assertFalse(store.synced(device, 1));
        store.markSynced(device, 1);
        assertTrue(new LocalKeyStore(directory).synced(device, 1));
        assertFalse(store.synced(device, 2));
        assertFalse(store.synced(GroupCrypto.identity(user).device(), 1));
    }

    @Test void restartKeepsDeviceAndPrivateKeysForHistory() {
        UUID user = UUID.randomUUID();
        var first = new LocalKeyStore(directory).load(user);
        var afterRestart = new LocalKeyStore(directory).load(user);
        assertEquals(first.device(), afterRestart.device());
        UUID group = UUID.randomUUID();
        byte[] key = GroupCrypto.groupKey();
        var envelope = GroupCrypto.wrap(group, UUID.randomUUID(), first, first.device(), key);
        assertArrayEquals(key, GroupCrypto.unwrap(group, afterRestart, envelope));
        assertNotEquals(first.device().id(), new LocalKeyStore(directory).load(UUID.randomUUID()).device().id());
    }
}
