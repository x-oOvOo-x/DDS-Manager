package ddsmanager.service;

import java.nio.ByteBuffer;
import java.util.UUID;

/**
 * Protocol v2: trusted Velocity backend connection, no XTP-specific shared secret.
 * Only deploy when backend access is restricted to the trusted Velocity proxy.
 */
public final class XtpWire {
    public static final byte VERSION = 2, REQUEST = 1, ACK = 2, CAMERA_REQUEST = 7, CAMERA_ACK = 8;
    public static final int REQUEST_LENGTH = 58, ACK_LENGTH = 19;
    private XtpWire() {}

    public static byte[] request(UUID requestId, UUID actor, UUID target, long issuedAtMillis) {
        return command(REQUEST, requestId, actor, target, issuedAtMillis);
    }

    public static byte[] cameraRequest(UUID requestId, UUID actor, UUID target, long issuedAtMillis) {
        return command(CAMERA_REQUEST, requestId, actor, target, issuedAtMillis);
    }

    private static byte[] command(byte type, UUID requestId, UUID actor, UUID target, long issuedAtMillis) {
        ByteBuffer buffer = ByteBuffer.allocate(REQUEST_LENGTH);
        buffer.put(VERSION).put(type);
        putUuid(buffer, requestId);
        putUuid(buffer, actor);
        putUuid(buffer, target);
        buffer.putLong(issuedAtMillis);
        return buffer.array();
    }

    public static Ack readAck(byte[] payload) { return readAck(payload, ACK); }

    public static Ack readCameraAck(byte[] payload) { return readAck(payload, CAMERA_ACK); }

    private static Ack readAck(byte[] payload, byte type) {
        if (payload == null || payload.length != ACK_LENGTH) return null;
        ByteBuffer buffer = ByteBuffer.wrap(payload);
        if (buffer.get() != VERSION || buffer.get() != type) return null;
        UUID requestId = readUuid(buffer);
        byte result = buffer.get();
        return result >= 0 && result <= 3 ? new Ack(requestId, result) : null;
    }

    private static void putUuid(ByteBuffer buffer, UUID value) {
        buffer.putLong(value.getMostSignificantBits()).putLong(value.getLeastSignificantBits());
    }

    private static UUID readUuid(ByteBuffer buffer) {
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    public record Ack(UUID requestId, byte status) {
        public boolean succeeded() { return status == 0; }
    }
}
