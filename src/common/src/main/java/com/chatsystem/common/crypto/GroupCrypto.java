package com.chatsystem.common.crypto;

import com.chatsystem.common.dto.e2ee.E2eeModels.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;

/** Version 1: X25519/HKDF-SHA256 key wrapping, Ed25519 signatures and AES-256-GCM content. */
public final class GroupCrypto {
    private static final SecureRandom RANDOM = new SecureRandom();
    private GroupCrypto() {}

    public record Identity(Device device, PrivateKey encryptionPrivateKey, PrivateKey signingPrivateKey) {}

    public static Identity identity() { return identity(UUID.randomUUID()); }
    public static Identity identity(UUID user) {
        try {
            var encryption = KeyPairGenerator.getInstance("X25519").generateKeyPair();
            var signing = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            return new Identity(new Device(UUID.randomUUID(), user, encode(encryption.getPublic().getEncoded()),
                    encode(signing.getPublic().getEncoded())), encryption.getPrivate(), signing.getPrivate());
        } catch (GeneralSecurityException e) { throw invalid(e); }
    }

    public static byte[] groupKey() { byte[] key = new byte[32]; RANDOM.nextBytes(key); return key; }
    public static String encode(byte[] value) { return Base64.getEncoder().encodeToString(value); }
    public static byte[] decode(String value) { return Base64.getDecoder().decode(value); }
    public static PublicKey publicKey(String algorithm, String encoded) {
        try { return KeyFactory.getInstance(algorithm).generatePublic(new X509EncodedKeySpec(decode(encoded))); }
        catch (GeneralSecurityException e) { throw invalid(e); }
    }
    public static PrivateKey privateKey(String algorithm, String encoded) {
        try { return KeyFactory.getInstance(algorithm).generatePrivate(new PKCS8EncodedKeySpec(decode(encoded))); }
        catch (GeneralSecurityException e) { throw invalid(e); }
    }

    public static Content encrypt(UUID group, UUID message, UUID sender, UUID epoch, byte[] key, String text) {
        byte[] nonce = nonce();
        return new Content(encode(aes(Cipher.ENCRYPT_MODE, key, nonce, aad(group, message, sender, epoch), bytes(text))),
                Map.of("version", 1, "epochId", epoch.toString(), "nonce", encode(nonce)));
    }

    public static String decrypt(UUID group, UUID message, UUID sender, byte[] key, Content content) {
        UUID epoch = epoch(content.metadata());
        return new String(aes(Cipher.DECRYPT_MODE, key, decode((String) content.metadata().get("nonce")),
                aad(group, message, sender, epoch), decode(content.cipher())), StandardCharsets.UTF_8);
    }

    public static UUID epoch(Map<String, Object> metadata) {
        if (metadata == null || !(metadata.get("version") instanceof Number version) || version.intValue() != 1
                || !(metadata.get("nonce") instanceof String nonce) || decode(nonce).length != 12) {
            throw new IllegalArgumentException("Invalid encryption metadata");
        }
        return UUID.fromString((String) metadata.get("epochId"));
    }

    public static Envelope wrap(UUID group, UUID epoch, Identity issuer, Device recipient, byte[] key) {
        byte[] nonce = nonce();
        byte[] context = wrapContext(group, epoch, issuer.device().id(), recipient.id());
        byte[] wrappingKey = wrappingKey(issuer.encryptionPrivateKey(), recipient.encryptionPublicKey(), context);
        String cipher = encode(aes(Cipher.ENCRYPT_MODE, wrappingKey, nonce, context, key));
        String nonceText = encode(nonce);
        String signature = sign(issuer.signingPrivateKey(), signed(context, nonceText, cipher));
        return new Envelope(epoch, recipient.id(), issuer.device().id(), cipher, nonceText, signature,
                issuer.device().encryptionPublicKey(), issuer.device().signingPublicKey());
    }

    public static boolean verify(UUID group, Envelope envelope, String signingPublicKey) {
        try {
            var verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(publicKey("Ed25519", signingPublicKey));
            verifier.update(signed(wrapContext(group, envelope.epochId(), envelope.issuerDeviceId(),
                    envelope.recipientDeviceId()), envelope.nonce(), envelope.wrappedKey()));
            return verifier.verify(decode(envelope.signature()));
        } catch (GeneralSecurityException | IllegalArgumentException e) { return false; }
    }

    public static byte[] unwrap(UUID group, Identity recipient, Envelope envelope) {
        if (!recipient.device().id().equals(envelope.recipientDeviceId())
                || !verify(group, envelope, envelope.issuerSigningPublicKey())) {
            throw new IllegalArgumentException("Invalid key envelope");
        }
        byte[] context = wrapContext(group, envelope.epochId(), envelope.issuerDeviceId(), recipient.device().id());
        byte[] key = aes(Cipher.DECRYPT_MODE,
                wrappingKey(recipient.encryptionPrivateKey(), envelope.issuerEncryptionPublicKey(), context),
                decode(envelope.nonce()), context, decode(envelope.wrappedKey()));
        if (key.length != 32) throw new IllegalArgumentException("Invalid group key");
        return key;
    }

    private static byte[] wrappingKey(PrivateKey own, String peer, byte[] context) {
        try {
            var agreement = KeyAgreement.getInstance("X25519");
            agreement.init(own); agreement.doPhase(publicKey("X25519", peer), true);
            var hmac = Mac.getInstance("HmacSHA256");
            hmac.init(new SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(context), "HmacSHA256"));
            byte[] secret = agreement.generateSecret();
            byte[] extracted = hmac.doFinal(secret);
            Arrays.fill(secret, (byte) 0);
            hmac.init(new SecretKeySpec(extracted, "HmacSHA256"));
            hmac.update(bytes("chatsystem-group-wrap-v1"));
            hmac.update(context); hmac.update((byte) 1);
            byte[] result = hmac.doFinal();
            Arrays.fill(extracted, (byte) 0);
            return result;
        } catch (GeneralSecurityException e) { throw invalid(e); }
    }
    private static String sign(PrivateKey key, byte[] input) {
        try {
            var signature = Signature.getInstance("Ed25519");
            signature.initSign(key); signature.update(input); return encode(signature.sign());
        } catch (GeneralSecurityException e) { throw invalid(e); }
    }
    private static byte[] aes(int mode, byte[] key, byte[] nonce, byte[] aad, byte[] input) {
        if (key.length != 32 || nonce.length != 12) throw new IllegalArgumentException("Invalid AES key/nonce");
        try {
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
            cipher.updateAAD(aad); return cipher.doFinal(input);
        } catch (GeneralSecurityException e) { throw invalid(e); }
    }
    private static byte[] nonce() { byte[] nonce = new byte[12]; RANDOM.nextBytes(nonce); return nonce; }
    private static byte[] aad(UUID group, UUID message, UUID sender, UUID epoch) {
        return bytes("content-v1|" + group + "|" + message + "|" + sender + "|" + epoch);
    }
    private static byte[] wrapContext(UUID group, UUID epoch, UUID issuer, UUID recipient) {
        return bytes("wrap-v1|" + group + "|" + epoch + "|" + issuer + "|" + recipient);
    }
    private static byte[] signed(byte[] context, String nonce, String cipher) {
        return bytes(new String(context, StandardCharsets.UTF_8) + "|" + nonce + "|" + cipher);
    }
    private static byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }
    private static IllegalArgumentException invalid(Exception e) { return new IllegalArgumentException("Invalid encrypted data", e); }
}
