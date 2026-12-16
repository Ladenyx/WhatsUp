package com.chatsystem.common.crypto;

import static com.chatsystem.common.crypto.E2eeBackupCrypto.*;
import static org.junit.jupiter.api.Assertions.*;
import com.chatsystem.common.dto.e2ee.E2eeModels.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class E2eeBackupCryptoTest {
    @Test void bindsAccountRevisionTargetAndBothSignatures() {
        var first = GroupCrypto.identity();
        var user = first.device().userId();
        var next = GroupCrypto.identity(user);
        var code = generateCode();
        assertTrue(code.matches("[A-F0-9]{4}(-[A-F0-9]{4}){7}"));
        assertFalse(validCode("123456"));
        var keys = Map.of(UUID.randomUUID(), GroupCrypto.encode(GroupCrypto.groupKey()));
        var write = seal(first, 0, code, keys);
        var b = write.backup();
        assertTrue(validWrite(first.device(), write));
        assertFalse(validWrite(next.device(), write));
        var contents = open(user, b, code.toLowerCase(Locale.ROOT).replace("-", ""));
        assertEquals(keys, contents.keys());
        var proof = recover(next, 1, contents);
        assertTrue(validRecovery(next.device(), b, proof));
        assertFalse(validRecovery(first.device(), b, proof));
        assertFalse(validRecovery(next.device(), b, new Recovery(1, proof.nonce(), proof.deviceSignature(), proof.deviceSignature())));
        assertThrows(IllegalArgumentException.class, () -> open(user, b, generateCode()));
        assertThrows(IllegalArgumentException.class, () -> open(UUID.randomUUID(), b, code));
        assertThrows(IllegalArgumentException.class, () -> open(user, new Backup(2, b.payload(), b.metadata()), code));
    }
}
