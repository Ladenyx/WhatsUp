package com.chatsystem.user.e2ee;

import com.chatsystem.common.crypto.GroupCrypto;
import com.chatsystem.common.crypto.GroupCrypto.Identity;
import com.chatsystem.common.dto.e2ee.E2eeModels.Device;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;

/** One owner-only identity file per account, outside the repository. Group keys are unwrapped from DB envelopes. */
public final class LocalKeyStore {
    private final Path root;
    public LocalKeyStore(Path root) { this.root = root; }
    public static Path defaultRoot() {
        return Path.of(System.getProperty("chatsystem.keys.dir", Path.of(System.getProperty("user.home"), ".chatsystem", "keys").toString()));
    }

    // Only a UI hint. Recovered keys persist as self-envelopes, unlocked by this store's device identity.
    public boolean synced(Device device, long revision) {
        try {
            return Files.readString(root.resolve(device.id() + ".revision")).equals(Long.toString(revision));
        } catch (IOException unavailable) {
            return false;
        }
    }

    public void markSynced(Device device, long revision) {
        try {
            Files.writeString(root.resolve(device.id() + ".revision"), Long.toString(revision),
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException unavailable) {
            // A missing hint must not turn a committed backup into a failed write.
        }
    }

    public synchronized Identity load(UUID user) {
        try {
            Files.createDirectories(root);
            boolean posix = Files.getFileStore(root).supportsFileAttributeView("posix");
            if (posix) Files.setPosixFilePermissions(root, PosixFilePermissions.fromString("rwx------"));
            Path path = root.resolve(user + ".properties");
            if (Files.isSymbolicLink(path)) throw new IOException("Identity path must not be a symbolic link");
            var attributes = posix ? new java.nio.file.attribute.FileAttribute<?>[] {
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")) }
                    : new java.nio.file.attribute.FileAttribute<?>[0];
            try (var channel = FileChannel.open(path, Set.of(StandardOpenOption.CREATE, StandardOpenOption.READ,
                    StandardOpenOption.WRITE), attributes); var lock = channel.lock()) {
                if (posix) Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"));
                if (channel.size() == 0) {
                    var identity = GroupCrypto.identity(user);
                    var properties = new Properties();
                    properties.setProperty("userId", user.toString());
                    properties.setProperty("deviceId", identity.device().id().toString());
                    properties.setProperty("encryptionPublicKey", identity.device().encryptionPublicKey());
                    properties.setProperty("signingPublicKey", identity.device().signingPublicKey());
                    properties.setProperty("encryptionPrivateKey", GroupCrypto.encode(identity.encryptionPrivateKey().getEncoded()));
                    properties.setProperty("signingPrivateKey", GroupCrypto.encode(identity.signingPrivateKey().getEncoded()));
                    var output = new ByteArrayOutputStream(); properties.store(output, "ChatSystem local device identity");
                    var bytes = ByteBuffer.wrap(output.toByteArray());
                    while (bytes.hasRemaining()) channel.write(bytes);
                    channel.force(true);
                    return identity;
                }
                var bytes = ByteBuffer.allocate(Math.toIntExact(channel.size()));
                while (bytes.hasRemaining() && channel.read(bytes) != -1) { }
                var properties = new Properties(); properties.load(new ByteArrayInputStream(bytes.array()));
                if (!user.toString().equals(properties.getProperty("userId"))) throw new IOException("Identity owner mismatch");
                return new Identity(new Device(UUID.fromString(properties.getProperty("deviceId")), user,
                        properties.getProperty("encryptionPublicKey"), properties.getProperty("signingPublicKey")),
                        GroupCrypto.privateKey("X25519", properties.getProperty("encryptionPrivateKey")),
                        GroupCrypto.privateKey("Ed25519", properties.getProperty("signingPrivateKey")));
            }
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("Không đọc được khóa cục bộ. Kiểm tra thư mục dữ liệu ứng dụng.", e);
        }
    }
}
