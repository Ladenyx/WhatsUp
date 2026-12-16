package com.chatsystem.common.crypto;

import static com.chatsystem.common.crypto.GroupCrypto.*;
import com.chatsystem.common.dto.e2ee.E2eeModels.*;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.Signature;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.PBEKeySpec;
import tools.jackson.databind.json.JsonMapper;

/** DEC-05 v1. Only the encrypted backup and public signatures belong in REST DTOs. */
public final class E2eeBackupCrypto {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private E2eeBackupCrypto() {}

    public static String generateCode() {
        String hex = HexFormat.of().withUpperCase().formatHex(random(16));
        return hex.replaceAll("(.{4})(?!$)", "$1-");
    }

    private static byte[] random(int length) {
        byte[] data = new byte[length];
        RANDOM.nextBytes(data);
        return data;
    }

    private static String normalize(String code) {
        return code.replaceAll("[-\\s]", "").toUpperCase(Locale.ROOT);
    }

    public static boolean validCode(String code) {
        return code != null && normalize(code).matches("[0-9A-F]{32}");
    }

    public static BackupWrite seal(Identity actor, long expected, String code, Map<UUID, String> keys) {
        UUID user = actor.device().userId();
        try {
            var pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            var data = new Contents(encode(pair.getPrivate().getEncoded()), Map.copyOf(keys));
            var meta = new Metadata(encode(random(16)), encode(random(12)), encode(pair.getPublic().getEncoded()));
            long revision = Math.incrementExact(expected);
            var backup = new Backup(revision, encode(crypt(Cipher.ENCRYPT_MODE, code, user, revision, meta,
                    JSON.writeValueAsBytes(data))), meta);
            if (!open(user, backup, code).equals(data)) throw new IllegalArgumentException();
            return new BackupWrite(expected, backup, sign(actor.signingPrivateKey(), write(actor.device(), expected, backup)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] crypt(int mode, String code, UUID user, long revision, Metadata meta, byte[] data) {
        if (!validCode(code) || decode(meta.salt()).length != 16) throw new IllegalArgumentException();
        var spec = new PBEKeySpec(normalize(code).toCharArray(), decode(meta.salt()), 600_000, 256);
        try {
            byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            try {
                return aes(mode, key, decode(meta.iv()), bytes(aad(user, revision, meta)), data);
            } finally { Arrays.fill(key, (byte) 0); }
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        } finally { spec.clearPassword(); }
    }

    public record Contents(String proofKey, Map<UUID, String> keys) {
        @Override public String toString() { return "Contents[redacted]"; }
    }

    public static Contents open(UUID user, Backup backup, String code) {
        try {
            byte[] data = crypt(Cipher.DECRYPT_MODE, code, user, backup.revision(), backup.metadata(), decode(backup.payload()));
            var contents = JSON.readValue(data, Contents.class);
            if (contents.keys().values().stream().anyMatch(value -> decode(value).length != 32)) throw new IllegalArgumentException();
            var challenge = random(32);
            if (!verifySignature(backup.metadata().verificationKey(), challenge,
                    sign(privateKey("Ed25519", contents.proofKey()), challenge))) throw new IllegalArgumentException();
            return contents;
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Mã khôi phục không đúng hoặc bản sao lưu không hợp lệ.");
        }
    }

    public static boolean validWrite(Device actor, BackupWrite request) {
        try {
            var b = request.backup();
            publicKey("Ed25519", b.metadata().verificationKey());
            return request.expectedRevision() >= 0 && b.revision() > 0 && b.revision() == request.expectedRevision() + 1
                    && decode(b.metadata().salt()).length == 16 && decode(b.metadata().iv()).length == 12
                    && decode(b.payload()).length > 16
                    && verifySignature(actor.signingPublicKey(), write(actor, request.expectedRevision(), b), request.signature());
        } catch (RuntimeException e) { return false; }
    }

    public static Approval approve(Identity actor, Device target) {
        UUID nonce = UUID.randomUUID();
        return new Approval(actor.device().id(), nonce, sign(actor.signingPrivateKey(),
                transcript("approve-v1", actor.device().id(), target, nonce)));
    }

    public static boolean validApproval(Device actor, Device target, Approval proof) {
        return actor.id().equals(proof.approvingDeviceId()) && proof.nonce() != null
                && verifySignature(actor.signingPublicKey(), transcript("approve-v1", actor.id(), target, proof.nonce()), proof.signature());
    }

    public static Revocation revoke(Identity actor, Device target) {
        UUID nonce = UUID.randomUUID();
        return new Revocation(nonce, sign(actor.signingPrivateKey(), transcript("revoke-v1", actor.device().id(), target, nonce)));
    }

    public static boolean validRevocation(Device actor, Device target, Revocation proof) {
        return proof.nonce() != null && verifySignature(actor.signingPublicKey(),
                transcript("revoke-v1", actor.id(), target, proof.nonce()), proof.signature());
    }

    public static Recovery recover(Identity target, long revision, Contents contents) {
        UUID nonce = UUID.randomUUID();
        var input = transcript("recover-v1", revision, target.device(), nonce);
        return new Recovery(revision, nonce, sign(target.signingPrivateKey(), input),
                sign(privateKey("Ed25519", contents.proofKey()), input));
    }

    public static boolean validRecovery(Device target, Backup current, Recovery proof) {
        var input = transcript("recover-v1", proof.revision(), target, proof.nonce());
        return proof.nonce() != null && current != null && current.revision() == proof.revision()
                && verifySignature(target.signingPublicKey(), input, proof.deviceSignature())
                && verifySignature(current.metadata().verificationKey(), input, proof.recoverySignature());
    }

    private static boolean verifySignature(String key, byte[] input, String signature) {
        try {
            var verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(publicKey("Ed25519", key));
            verifier.update(input);
            return signature != null && verifier.verify(decode(signature));
        } catch (GeneralSecurityException | IllegalArgumentException e) { return false; }
    }

    private static byte[] transcript(String purpose, Object source, Device d, UUID nonce) {
        return bytes(purpose + "|" + source + "|" + d.userId() + "|" + d.id() + "|"
                + d.encryptionPublicKey() + "|" + d.signingPublicKey() + "|" + nonce);
    }

    private static byte[] write(Device actor, long expected, Backup backup) {
        return bytes("write-v1|" + actor.id() + "|" + expected + "|"
                + aad(actor.userId(), backup.revision(), backup.metadata()) + "|" + backup.payload());
    }

    private static String aad(UUID user, long revision, Metadata meta) {
        return "backup-v1|" + user + "|" + revision + "|" + meta.salt() + "|" + meta.iv() + "|" + meta.verificationKey();
    }

    private static byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }
}
