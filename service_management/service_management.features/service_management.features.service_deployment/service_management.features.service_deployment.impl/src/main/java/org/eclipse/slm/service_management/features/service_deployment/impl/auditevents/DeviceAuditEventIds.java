package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

/**
 * Id of the change log entry (and of the stored row) of a device audit event: a name-based UUID version 5 (RFC 9562)
 * with the service instance id as namespace and the event id of the device as name. Event ids are only unique per
 * service instance, so the same event id of two instances gives two different entries.
 */
public final class DeviceAuditEventIds {

    private DeviceAuditEventIds() {
    }

    public static UUID changeLogEntryId(UUID serviceInstanceId, UUID eventId) {
        return uuidV5(serviceInstanceId, eventId.toString());
    }

    static UUID uuidV5(UUID namespace, String name) {
        try {
            var sha1 = MessageDigest.getInstance("SHA-1");
            sha1.update(ByteBuffer.allocate(16)
                    .putLong(namespace.getMostSignificantBits())
                    .putLong(namespace.getLeastSignificantBits())
                    .array());
            sha1.update(name.getBytes(StandardCharsets.UTF_8));
            var hash = sha1.digest();
            hash[6] = (byte) ((hash[6] & 0x0f) | 0x50); // version 5
            hash[8] = (byte) ((hash[8] & 0x3f) | 0x80); // IETF variant
            var buffer = ByteBuffer.wrap(hash, 0, 16);
            return new UUID(buffer.getLong(), buffer.getLong());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
