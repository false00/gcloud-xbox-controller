package com.gcloud.xboxcontroller;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class XboxBleProtocolTest {

    private static void assertEq(int expected, int actual, String msg) {
        if (expected != actual) {
            throw new AssertionError(msg + ": expected=" + expected + " actual=" + actual);
        }
    }

    public static void main(String[] args) {
        // 1. Neutral state: X = 32768 (XInput 0), Y = 32767 (XInput 0 after 32767-raw invert)
        byte[] neutral = XboxBleProtocol.neutralReport();
        assertEq(16, neutral.length, "neutral length");
        ByteBuffer nb = ByteBuffer.wrap(neutral).order(ByteOrder.LITTLE_ENDIAN);
        assertEq(32768, nb.getShort() & 0xFFFF, "neutral LX");
        assertEq(32767, nb.getShort() & 0xFFFF, "neutral LY");
        assertEq(32768, nb.getShort() & 0xFFFF, "neutral RX");
        assertEq(32767, nb.getShort() & 0xFFFF, "neutral RY");
        assertEq(0, nb.getShort() & 0xFFFF, "neutral LT");
        assertEq(0, nb.getShort() & 0xFFFF, "neutral RT");
        assertEq(0, nb.get() & 0xFF, "neutral hat");
        assertEq(0, nb.getShort() & 0xFFFF, "neutral buttons");
        assertEq(0, nb.get() & 0xFF, "neutral share");

        // 2. Full extremes + buttons + diagonal D-pad
        XboxBleProtocol.GamepadState s = new XboxBleProtocol.GamepadState();
        s.lx = 1f;   // full right -> 65535 -> XInput +32767
        s.ly = -1f;  // full up    -> 0     -> XInput +32767
        s.rx = -1f;  // full left  -> 0     -> XInput -32768
        s.ry = 1f;   // full down  -> 65535 -> XInput -32768
        s.lt = 1f;
        s.rt = 0.5f;
        s.dpadMask = XboxBleProtocol.DPAD_UP | XboxBleProtocol.DPAD_RIGHT;
        s.buttons = XboxBleProtocol.BIT_A | XboxBleProtocol.BIT_RB | XboxBleProtocol.BIT_MENU | XboxBleProtocol.BIT_LS;
        ByteBuffer eb = ByteBuffer.wrap(XboxBleProtocol.encodeInput(s)).order(ByteOrder.LITTLE_ENDIAN);
        assertEq(65535, eb.getShort() & 0xFFFF, "full right LX");
        assertEq(0, eb.getShort() & 0xFFFF, "full up LY");
        assertEq(0, eb.getShort() & 0xFFFF, "full left RX");
        assertEq(65535, eb.getShort() & 0xFFFF, "full down RY");
        assertEq(1023, eb.getShort() & 0xFFFF, "full LT");
        assertEq(512, eb.getShort() & 0xFFFF, "half RT");
        assertEq(2, eb.get() & 0xFF, "NE hat");
        assertEq(XboxBleProtocol.BIT_A | XboxBleProtocol.BIT_RB | XboxBleProtocol.BIT_MENU | XboxBleProtocol.BIT_LS,
                eb.getShort() & 0xFFFF, "button bits");

        // 3. Rumble parsing (with and without leading report ID)
        XboxBleProtocol.RumbleCommand r1 = XboxBleProtocol.parseRumble(
                new byte[] { 0x03, 0x00, 0x00, 80, 50, 25, 0, 0 });
        assertEq(80, r1.strong, "rumble strong");
        assertEq(50, r1.weak, "rumble weak");
        assertEq(204, r1.amplitude255(), "rumble amp");
        assertEq(250, (int) r1.durationMs(), "rumble dur");

        XboxBleProtocol.RumbleCommand rStop = XboxBleProtocol.parseRumble(
                new byte[] { 0x03, 0x03, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00 });
        assertEq(0, rStop.amplitude255(), "rumble stop amp");

        System.out.println("XboxBleProtocolTest: ALL PASSED");
    }
}
