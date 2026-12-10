package com.cinemotion.controller;

import static org.junit.Assert.assertEquals;

import java.util.HexFormat;
import org.junit.Test;

public class OmProtocolTest {
    // Golden packets generated with buildRotateMessage in the existing Web Bluetooth controller.
    @Test public void relativeRotationUsesYawRollPitchOrderAndSignedTenths() {
        check("551504a902040100000414c201220088ff040fa9c5",
                OmProtocol.rotation(new Movement(450, -120, 34, 15, Movement.Mode.RELATIVE, 0)));
    }

    @Test public void absoluteRotationKeepsUnsignedDurationByte() {
        check("551504a902040100000414f8f8f8f8080705ff1ef8",
                OmProtocol.rotation(new Movement(-1800, 1800, -1800, 255, Movement.Mode.ABSOLUTE, 0)));
    }

    @Test public void speedRotationAndStopUseTheSpeedCommand() {
        check("551504a90204010000040c7d000e00e9ff8014cf39",
                OmProtocol.rotation(new Movement(125, -23, 14, 20, Movement.Mode.SPEED, 0)));
        check("551504a90204010000040c0000000000008001fffe", OmProtocol.stop());
    }

    private void check(String expected, byte[] packet) {
        assertEquals(expected, HexFormat.of().formatHex(packet));
    }
}
