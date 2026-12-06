package ddsmanager.service;

import org.junit.jupiter.api.Test;
import java.nio.ByteBuffer;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class XtpWireTest {
    @Test void versionTwoWireCarriesOnlyBoundedRequestIdentity() {
        UUID id = UUID.randomUUID(), actor = UUID.randomUUID(), target = UUID.randomUUID();
        byte[] packet = XtpWire.request(id, actor, target, 123456789L);
        assertEquals(XtpWire.REQUEST_LENGTH, packet.length);
        assertEquals(XtpWire.VERSION, packet[0]);
        assertEquals(XtpWire.REQUEST, packet[1]);
        ByteBuffer decoded = ByteBuffer.wrap(packet);
        decoded.position(2);
        assertEquals(id, readUuid(decoded));
        assertEquals(actor, readUuid(decoded));
        assertEquals(target, readUuid(decoded));
        assertEquals(123456789L, decoded.getLong());
    }
    @Test void responsesAreValidatedStrictly() {
        assertNull(XtpWire.readAck(null));
        assertNull(XtpWire.readAck(new byte[0]));
        ByteBuffer payload = ByteBuffer.allocate(XtpWire.ACK_LENGTH);
        UUID request = UUID.randomUUID();
        payload.put(XtpWire.VERSION).put(XtpWire.ACK)
                .putLong(request.getMostSignificantBits()).putLong(request.getLeastSignificantBits())
                .put((byte) 0);
        assertEquals(request, XtpWire.readAck(payload.array()).requestId());
        assertTrue(XtpWire.readAck(payload.array()).succeeded());
        payload.put(XtpWire.ACK_LENGTH - 1, (byte) 4);
        assertNull(XtpWire.readAck(payload.array()));
        payload.put(XtpWire.ACK_LENGTH - 1, (byte) 0);
        payload.put(0, (byte) 1); // Legacy signed v1 ACK must not be accepted.
        assertNull(XtpWire.readAck(payload.array()));
    }
    @Test void cameraRequestAndAckAreDistinctFromNormalAndRetiredPreflightTypes() {
        UUID id = UUID.randomUUID(), actor = UUID.randomUUID(), target = UUID.randomUUID();
        byte[] packet = XtpWire.cameraRequest(id, actor, target, 42L);
        assertEquals(XtpWire.REQUEST_LENGTH, packet.length);
        ByteBuffer decoded = ByteBuffer.wrap(packet);
        assertEquals(XtpWire.VERSION, decoded.get());
        assertEquals(7, decoded.get());
        assertEquals(id, readUuid(decoded));
        assertEquals(actor, readUuid(decoded));
        assertEquals(target, readUuid(decoded));
        assertEquals(42L, decoded.getLong());

        ByteBuffer reply = ByteBuffer.allocate(XtpWire.ACK_LENGTH);
        reply.put(XtpWire.VERSION).put(XtpWire.CAMERA_ACK)
                .putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).put((byte) 0);
        assertEquals(id, XtpWire.readCameraAck(reply.array()).requestId());
        assertTrue(XtpWire.readCameraAck(reply.array()).succeeded());
        assertNull(XtpWire.readAck(reply.array()));
        reply.put(1, XtpWire.ACK);
        assertNull(XtpWire.readCameraAck(reply.array()));
        for (byte retired : new byte[]{3, 4, 5, 6}) {
            reply.put(1, retired);
            assertNull(XtpWire.readAck(reply.array()));
            assertNull(XtpWire.readCameraAck(reply.array()));
        }
        reply.put(1, XtpWire.CAMERA_ACK);
        reply.put(XtpWire.ACK_LENGTH - 1, (byte) 4);
        assertNull(XtpWire.readCameraAck(reply.array()));
        reply.put(XtpWire.ACK_LENGTH - 1, (byte) 0);
        reply.put(0, (byte) 1);
        assertNull(XtpWire.readCameraAck(reply.array()));
        assertNull(XtpWire.readCameraAck(new byte[18]));
    }

    private static UUID readUuid(ByteBuffer payload) {
        return new UUID(payload.getLong(), payload.getLong());
    }
}
