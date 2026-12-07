package com.chatsystem.common.crypto;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import com.chatsystem.common.dto.e2ee.E2eeModels.Content;
import com.chatsystem.common.dto.e2ee.E2eeModels.Envelope;
import org.junit.jupiter.api.Test;

class GroupCryptoTest {
    @Test void encryptedContentAndWrappedKeysRoundTripAndRejectTampering() {
        var sender = GroupCrypto.identity();
        var recipient = GroupCrypto.identity();
        var group = UUID.randomUUID();
        var epoch = UUID.randomUUID();
        var message = UUID.randomUUID();
        var key = GroupCrypto.groupKey();
        var envelope = GroupCrypto.wrap(group, epoch, sender, recipient.device(), key);
        assertArrayEquals(key, GroupCrypto.unwrap(group, recipient, envelope));
        var content = GroupCrypto.encrypt(group, message, sender.device().userId(), epoch, key, "Xin chào nhóm");
        assertEquals("Xin chào nhóm", GroupCrypto.decrypt(group, message, sender.device().userId(), key, content));
        assertThrows(IllegalArgumentException.class,
                () -> GroupCrypto.decrypt(group, UUID.randomUUID(), sender.device().userId(), key, content));
        assertThrows(IllegalArgumentException.class,
                () -> GroupCrypto.decrypt(group, message, sender.device().userId(), GroupCrypto.groupKey(), content));
        assertThrows(IllegalArgumentException.class,
                () -> GroupCrypto.unwrap(group, GroupCrypto.identity(), envelope));
        byte[] changed = GroupCrypto.decode(content.cipher()); changed[0] ^= 1;
        var tampered = new Content(GroupCrypto.encode(changed), content.metadata());
        assertThrows(IllegalArgumentException.class,
                () -> GroupCrypto.decrypt(group, message, sender.device().userId(), key, tampered));
        var forged = new Envelope(envelope.epochId(), envelope.recipientDeviceId(), envelope.issuerDeviceId(),
                envelope.wrappedKey(), envelope.nonce(), GroupCrypto.encode(new byte[64]),
                envelope.issuerEncryptionPublicKey(), envelope.issuerSigningPublicKey());
        assertThrows(IllegalArgumentException.class, () -> GroupCrypto.unwrap(group, recipient, forged));
    }
}
