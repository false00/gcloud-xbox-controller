package com.gcloud.xboxcontroller;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Xbox Wireless Controller (VID 0x045E, PID 0x0B13) BLE HID-over-GATT descriptor and report codec.
 * Windows 11's built-in xinputhid.inf matches this PnP ID + report map and exposes native XInput.
 */
public final class XboxBleProtocol {

    public static final int INPUT_REPORT_ID = 1;
    public static final int INPUT_REPORT_SIZE = 16;
    public static final int OUTPUT_REPORT_ID = 3;
    public static final int OUTPUT_REPORT_SIZE = 8;

    // USB-IF vendor ID source (0x02), VID 0x045E (Microsoft), PID 0x0B13 (Xbox Wireless Controller), rev 0x0500
    public static final byte[] PNP_ID = new byte[] {
            0x02, 0x5E, 0x04, 0x13, 0x0B, 0x00, 0x05
    };

    // HID 1.11, country 0, remote wake + normally connectable
    public static final byte[] HID_INFO = new byte[] {
            0x11, 0x01, 0x00, 0x03
    };

    public static final byte[] REPORT_MAP = bytes(
            // Generic Desktop: Gamepad, Collection Application, Report ID 1
            0x05, 0x01, 0x09, 0x05, 0xA1, 0x01, 0x85, 0x01,
            // Left stick: X, Y (u16 0..65535, center 32768)
            0x09, 0x01, 0xA1, 0x00, 0x09, 0x30, 0x09, 0x31,
            0x15, 0x00, 0x27, 0xFF, 0xFF, 0x00, 0x00,
            0x95, 0x02, 0x75, 0x10, 0x81, 0x02, 0xC0,
            // Right stick: Z, Rz (u16 0..65535, center 32768)
            0x09, 0x01, 0xA1, 0x00, 0x09, 0x32, 0x09, 0x35,
            0x15, 0x00, 0x27, 0xFF, 0xFF, 0x00, 0x00,
            0x95, 0x02, 0x75, 0x10, 0x81, 0x02, 0xC0,
            // Left trigger (Simulation Controls: Brake), 10-bit + 6-bit padding
            0x05, 0x02, 0x09, 0xC5, 0x15, 0x00, 0x26, 0xFF, 0x03,
            0x95, 0x01, 0x75, 0x0A, 0x81, 0x02,
            0x15, 0x00, 0x25, 0x00, 0x75, 0x06, 0x95, 0x01, 0x81, 0x03,
            // Right trigger (Simulation Controls: Accelerator), 10-bit + 6-bit padding
            0x05, 0x02, 0x09, 0xC4, 0x15, 0x00, 0x26, 0xFF, 0x03,
            0x95, 0x01, 0x75, 0x0A, 0x81, 0x02,
            0x15, 0x00, 0x25, 0x00, 0x75, 0x06, 0x95, 0x01, 0x81, 0x03,
            // Hat switch (D-pad): 1..8 clockwise from North, 0 = neutral
            0x05, 0x01, 0x09, 0x39, 0x15, 0x01, 0x25, 0x08,
            0x35, 0x00, 0x46, 0x3B, 0x01, 0x66, 0x14, 0x00,
            0x75, 0x04, 0x95, 0x01, 0x81, 0x42,
            0x75, 0x04, 0x95, 0x01, 0x15, 0x00, 0x25, 0x00,
            0x35, 0x00, 0x45, 0x00, 0x65, 0x00, 0x81, 0x03,
            // 15 buttons + 1-bit padding
            0x05, 0x09, 0x19, 0x01, 0x29, 0x0F, 0x15, 0x00, 0x25, 0x01,
            0x75, 0x01, 0x95, 0x0F, 0x81, 0x02,
            0x75, 0x01, 0x95, 0x01, 0x15, 0x00, 0x25, 0x00, 0x81, 0x03,
            // Consumer Record (Share button) + 7-bit padding
            0x05, 0x0C, 0x09, 0xB2, 0x15, 0x00, 0x25, 0x01,
            0x95, 0x01, 0x75, 0x01, 0x81, 0x02,
            0x15, 0x00, 0x25, 0x00, 0x75, 0x07, 0x95, 0x01, 0x81, 0x03,
            // PID Output Report (ID 3): 8 bytes rumble
            0x05, 0x0F, 0x09, 0x21, 0x85, 0x03, 0xA1, 0x02,
            // 4 enable bits (LT, RT, strong, weak) + 4 padding bits
            0x09, 0x97, 0x15, 0x00, 0x25, 0x01, 0x75, 0x04, 0x95, 0x01, 0x91, 0x02,
            0x15, 0x00, 0x25, 0x00, 0x75, 0x04, 0x95, 0x01, 0x91, 0x03,
            // 4 motor magnitudes (0..100)
            0x09, 0x70, 0x15, 0x00, 0x25, 0x64, 0x75, 0x08, 0x95, 0x04, 0x91, 0x02,
            // Duration (10ms units)
            0x09, 0x50, 0x66, 0x01, 0x10, 0x55, 0x0E,
            0x15, 0x00, 0x26, 0xFF, 0x00, 0x75, 0x08, 0x95, 0x01, 0x91, 0x02,
            // Start delay (10ms units)
            0x09, 0xA7, 0x15, 0x00, 0x26, 0xFF, 0x00, 0x75, 0x08, 0x95, 0x01, 0x91, 0x02,
            // Loop count
            0x65, 0x00, 0x55, 0x00,
            0x09, 0x7C, 0x15, 0x00, 0x26, 0xFF, 0x00, 0x75, 0x08, 0x95, 0x01, 0x91, 0x02,
            0xC0,
            0xC0
    );

    // Wire button bits in bytes 13..14 (little-endian u16) for 045E:0B13
    public static final int BIT_A = 1 << 0;
    public static final int BIT_B = 1 << 1;
    public static final int BIT_X = 1 << 3;
    public static final int BIT_Y = 1 << 4;
    public static final int BIT_LB = 1 << 6;
    public static final int BIT_RB = 1 << 7;
    public static final int BIT_VIEW = 1 << 10;   // Back / Select
    public static final int BIT_MENU = 1 << 11;   // Start
    public static final int BIT_GUIDE = 1 << 12;  // Xbox / Guide button
    public static final int BIT_LS = 1 << 13;     // Left stick click
    public static final int BIT_RS = 1 << 14;     // Right stick click

    // D-pad mask bits: 1=Up, 2=Right, 4=Down, 8=Left
    public static final int DPAD_UP = 1;
    public static final int DPAD_RIGHT = 2;
    public static final int DPAD_DOWN = 4;
    public static final int DPAD_LEFT = 8;

    private static final byte[] HAT_TABLE = new byte[] {
            0, // 0: neutral
            1, // 1: N
            3, // 2: E
            2, // 3: NE
            5, // 4: S
            0, // 5: N+S (invalid)
            4, // 6: SE
            3, // 7: N+E+S
            7, // 8: W
            8, // 9: NW
            0, // 10: E+W (invalid)
            1, // 11: N+E+W
            6, // 12: SW
            7, // 13: N+S+W
            5, // 14: E+S+W
            0  // 15: all
    };

    public static final class GamepadState {
        public float lx = 0f; // -1..+1
        public float ly = 0f; // -1..+1
        public float rx = 0f; // -1..+1
        public float ry = 0f; // -1..+1
        public float lt = 0f; // 0..1
        public float rt = 0f; // 0..1
        public int dpadMask = 0;
        public int buttons = 0;
        public boolean share = false;

        public void reset() {
            lx = ly = rx = ry = lt = rt = 0f;
            dpadMask = 0;
            buttons = 0;
            share = false;
        }
    }

    public static final class RumbleCommand {
        public final int strong;      // 0..100
        public final int weak;        // 0..100
        public final int leftTrigger; // 0..100
        public final int rightTrigger;// 0..100
        public final int duration10ms;

        public RumbleCommand(int strong, int weak, int leftTrigger, int rightTrigger, int duration10ms) {
            this.strong = strong;
            this.weak = weak;
            this.leftTrigger = leftTrigger;
            this.rightTrigger = rightTrigger;
            this.duration10ms = duration10ms;
        }

        public int amplitude255() {
            int level = Math.max(Math.max(strong, weak * 7 / 10), Math.max(leftTrigger / 2, rightTrigger / 2));
            if (level <= 0) return 0;
            int amp = level * 255 / 100;
            return Math.max(1, Math.min(255, amp));
        }

        public long durationMs() {
            int ms = (duration10ms == 0) ? 120 : duration10ms * 10;
            return Math.max(20, Math.min(2550, ms));
        }
    }

    public static byte[] encodeInput(GamepadState s) {
        ByteBuffer buf = ByteBuffer.allocate(INPUT_REPORT_SIZE).order(ByteOrder.LITTLE_ENDIAN);
        buf.putShort((short) floatToU16AxisX(s.lx));
        buf.putShort((short) floatToU16AxisY(s.ly));
        buf.putShort((short) floatToU16AxisX(s.rx));
        buf.putShort((short) floatToU16AxisY(s.ry));
        buf.putShort((short) floatToU10Trigger(s.lt));
        buf.putShort((short) floatToU10Trigger(s.rt));
        buf.put(HAT_TABLE[s.dpadMask & 0x0F]);
        buf.putShort((short) (s.buttons & 0x7FFF));
        buf.put((byte) (s.share ? 1 : 0));
        return buf.array();
    }

    public static byte[] neutralReport() {
        return encodeInput(new GamepadState());
    }

    public static int floatToU16AxisX(float v) {
        float clamped = Math.max(-1f, Math.min(1f, v));
        int scaled = (clamped < 0f)
                ? Math.round(32768f + clamped * 32768f)
                : Math.round(32768f + clamped * 32767f);
        return Math.max(0, Math.min(65535, scaled));
    }

    // Windows xinputhid.sys inverts Y via (32767 - raw), so 32767 maps cleanly to XInput 0.
    public static int floatToU16AxisY(float v) {
        float clamped = Math.max(-1f, Math.min(1f, v));
        int scaled = (clamped <= 0f)
                ? Math.round(32767f + clamped * 32767f)
                : Math.round(32767f + clamped * 32768f);
        return Math.max(0, Math.min(65535, scaled));
    }

    public static int floatToU10Trigger(float v) {
        float clamped = Math.max(0f, Math.min(1f, v));
        int scaled = Math.round(clamped * 1023f);
        return Math.max(0, Math.min(1023, scaled));
    }

    public static RumbleCommand parseRumble(byte[] raw) {
        if (raw == null || raw.length < 6) return null;
        int offset = (raw.length >= 9 && (raw[0] & 0xFF) == OUTPUT_REPORT_ID) ? 1 : 0;
        if (raw.length - offset < 6) return null;
        int enable = raw[offset] & 0x0F;
        // Enable bit order in Xbox BLE PID report: bit3=LT, bit2=RT, bit1=Strong, bit0=Weak
        int lt = ((enable & 0x08) != 0) ? clamp100(raw[offset + 1] & 0xFF) : 0;
        int rt = ((enable & 0x04) != 0) ? clamp100(raw[offset + 2] & 0xFF) : 0;
        int strong = ((enable & 0x02) != 0) ? clamp100(raw[offset + 3] & 0xFF) : 0;
        int weak = ((enable & 0x01) != 0) ? clamp100(raw[offset + 4] & 0xFF) : 0;
        int dur = raw[offset + 5] & 0xFF;
        return new RumbleCommand(strong, weak, lt, rt, dur);
    }

    private static int clamp100(int v) {
        return Math.max(0, Math.min(100, v));
    }

    private static byte[] bytes(int... values) {
        byte[] out = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            out[i] = (byte) values[i];
        }
        return out;
    }
}
