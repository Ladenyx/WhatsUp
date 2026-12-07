package com.chatsystem.server.e2ee;

import com.chatsystem.common.crypto.GroupCrypto;
import com.chatsystem.common.dto.e2ee.E2eeModels.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
public class E2eeRepository {
    private final JdbcTemplate jdbc;
    private final JsonMapper json = JsonMapper.builder().build();
    public E2eeRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Device device(UUID id) {
        var rows = jdbc.query("SELECT * FROM e2ee_devices WHERE id=? AND revoked_at IS NULL", (rs, n) ->
                new Device(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                        GroupCrypto.encode(rs.getBytes("encryption_public_key")), GroupCrypto.encode(rs.getBytes("signing_public_key"))), id);
        return rows.isEmpty() ? null : rows.getFirst();
    }
    public void lockDevice(UUID id) {
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended('device:' || ?::text,0))", id);
    }
    public boolean deviceExists(UUID id) { return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT FROM e2ee_devices WHERE id=?)", Boolean.class, id)); }
    public void insertDevice(Device d) {
        jdbc.update("INSERT INTO e2ee_devices(id,user_id,encryption_public_key,signing_public_key) VALUES (?,?,?,?)",
                d.id(), d.userId(), GroupCrypto.decode(d.encryptionPublicKey()), GroupCrypto.decode(d.signingPublicKey()));
    }
    public List<UUID> groups(UUID user) {
        return jdbc.query("""
                SELECT c.id FROM conversations c JOIN conversation_members m ON m.conversation_id=c.id
                WHERE c.type='GROUP' AND c.closed_at IS NULL AND m.user_id=? AND m.left_at IS NULL
                """, (rs, n) -> rs.getObject(1, UUID.class), user);
    }
    public List<Device> devices(Collection<UUID> users) {
        if (users.isEmpty()) return List.of();
        return jdbc.query("SELECT * FROM e2ee_devices WHERE revoked_at IS NULL AND user_id IN ("
                + String.join(",", Collections.nCopies(users.size(), "?")) + ") ORDER BY id", (rs, n) ->
                new Device(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                        GroupCrypto.encode(rs.getBytes("encryption_public_key")), GroupCrypto.encode(rs.getBytes("signing_public_key"))), users.toArray());
    }
    public List<Epoch> epochs(UUID group) {
        return jdbc.query("SELECT id,epoch_no FROM e2ee_group_key_epochs WHERE conversation_id=? ORDER BY epoch_no",
                (rs, n) -> new Epoch(rs.getObject(1, UUID.class), rs.getInt(2)), group);
    }
    public UUID activeEpoch(UUID group) {
        var rows = jdbc.query("SELECT id FROM e2ee_group_key_epochs WHERE conversation_id=? AND retired_at IS NULL",
                (rs, n) -> rs.getObject(1, UUID.class), group);
        return rows.isEmpty() ? null : rows.getFirst();
    }
    public boolean hasEnvelope(UUID epoch, UUID device) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT FROM e2ee_group_key_envelopes WHERE epoch_id=? AND recipient_device_id=?)",
                Boolean.class, epoch, device));
    }
    public List<Envelope> envelopes(UUID group, UUID device) {
        return jdbc.query("""
                SELECT e.*,d.encryption_public_key,d.signing_public_key FROM e2ee_group_key_envelopes e
                JOIN e2ee_group_key_epochs k ON k.id=e.epoch_id JOIN e2ee_devices d ON d.id=e.issued_by_device_id
                WHERE k.conversation_id=? AND e.recipient_device_id=? ORDER BY k.epoch_no
                """, (rs, n) -> {
                    var metadata = json.readTree(rs.getString("crypto_metadata"));
                    return new Envelope(rs.getObject("epoch_id", UUID.class), rs.getObject("recipient_device_id", UUID.class),
                            rs.getObject("issued_by_device_id", UUID.class), GroupCrypto.encode(rs.getBytes("wrapped_key")),
                            metadata.path("nonce").asText(), metadata.path("signature").asText(),
                            GroupCrypto.encode(rs.getBytes("encryption_public_key")), GroupCrypto.encode(rs.getBytes("signing_public_key")));
                }, group, device);
    }
    public void rotate(UUID group, UUID epoch) {
        jdbc.update("UPDATE e2ee_group_key_epochs SET retired_at=CURRENT_TIMESTAMP WHERE conversation_id=? AND retired_at IS NULL", group);
        jdbc.update("""
                INSERT INTO e2ee_group_key_epochs(id,conversation_id,epoch_no)
                SELECT ?,?,COALESCE(max(epoch_no),0)+1 FROM e2ee_group_key_epochs WHERE conversation_id=?
                """, epoch, group, group);
    }
    public int insertEnvelope(Envelope e) {
        return jdbc.update("""
                INSERT INTO e2ee_group_key_envelopes(epoch_id,recipient_device_id,issued_by_device_id,wrapped_key,crypto_metadata)
                VALUES (?,?,?,?,?::jsonb) ON CONFLICT DO NOTHING
                """, e.epochId(), e.recipientDeviceId(), e.issuerDeviceId(), GroupCrypto.decode(e.wrappedKey()),
                json.writeValueAsString(Map.of("version", 1, "nonce", e.nonce(), "signature", e.signature())));
    }
}
