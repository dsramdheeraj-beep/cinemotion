package com.cinemotion.controller;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.UUID;

/** Packet layout from the repository's OM Research Web Bluetooth controller. */
final class OmProtocol {
    static final UUID SERVICE = bluetoothUuid("fff0");
    static final UUID NOTIFY = bluetoothUuid("fff4");
    static final UUID WRITE = bluetoothUuid("fff5");
    static final UUID CLIENT_CONFIGURATION = bluetoothUuid("2902");

    private OmProtocol() {}

    private static UUID bluetoothUuid(String shortId) {
        return UUID.fromString("0000" + shortId + "-0000-1000-8000-00805f9b34fb");
    }

    static byte[] rotation(Movement move) {
        return rotation(move.yaw(), move.pitch(), move.roll(), move.duration(), move.mode());
    }

    static byte[] stop() {
        return rotation(0, 0, 0, 1, Movement.Mode.SPEED);
    }

    private static byte[] rotation(int yaw, int pitch, int roll, int duration, Movement.Mode mode) {
        ByteBuffer packet = ByteBuffer.allocate(21).order(ByteOrder.LITTLE_ENDIAN);
        packet.put(new byte[] {0x55, 0x15, 0x04, (byte) 0xa9, 0x02, 0x04, 0x01, 0, 0, 0x04});
        packet.put((byte) (mode == Movement.Mode.SPEED ? 0x0c : 0x14));
        packet.putShort((short) yaw).putShort((short) roll).putShort((short) pitch)
                .put((byte) mode.wireValue).put((byte) duration);
        int crc = 0xdf0c;
        for (int i = 4; i < packet.position(); i++) {
            crc ^= Byte.toUnsignedInt(packet.get(i));
            for (int bit = 0; bit < 8; bit++) {
                crc = (crc >>> 1) ^ ((crc & 1) == 1 ? 0x8408 : 0);
            }
        }
        return packet.putShort((short) crc).array();
    }
}
