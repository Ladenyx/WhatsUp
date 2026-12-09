package com.chatsystem.common.dto.e2ee;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Public device material and opaque group-key envelopes. No private or raw group keys cross the API. */
public final class E2eeModels {
    private E2eeModels() {}
    public record Device(UUID id, UUID userId, String encryptionPublicKey, String signingPublicKey) {}
    public record Epoch(UUID id, int number) {}
    public record Envelope(UUID epochId, UUID recipientDeviceId, UUID issuerDeviceId, String wrappedKey,
            String nonce, String signature, String issuerEncryptionPublicKey, String issuerSigningPublicKey) {}
    public record Target(UUID epochId, Device device) {}
    public record Context(UUID conversationId, boolean admin, UUID activeEpochId, List<Epoch> epochs,
            List<Device> devices, List<Envelope> envelopes, List<Target> missing) {}
    public record Rotation(UUID expectedEpochId, UUID newEpochId, List<Envelope> envelopes) {
        public Rotation { envelopes = List.copyOf(envelopes); }
    }
    public record Share(List<Envelope> envelopes) {
        public Share { envelopes = List.copyOf(envelopes); }
    }
    public record Content(String cipher, Map<String, Object> metadata) {}
}
