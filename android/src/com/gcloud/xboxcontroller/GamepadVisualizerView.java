package com.gcloud.xboxcontroller;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

import java.util.Locale;

/**
 * Refined matte-hardware live gamepad visualizer matching the Logitech G Cloud / Xbox layout.
 */
public final class GamepadVisualizerView extends View {

    private static final int COL_CARD_BG = 0xFF16191E;
    private static final int COL_CARD_BORDER = 0xFF252A32;
    private static final int COL_WELL_BG = 0xFF101317;
    private static final int COL_WELL_BORDER = 0xFF262C36;
    private static final int COL_CAP_BG = 0xFF1F242C;
    private static final int COL_CAP_BORDER = 0xFF353D4B;
    private static final int COL_GUIDE_LINE = 0xFF20252E;
    private static final int COL_ACTIVE_FILL = 0xFFE6EAF0;
    private static final int COL_ACTIVE_TEXT = 0xFF0E1013;
    private static final int COL_TEXT_PRIMARY = 0xFFD8DEE9;
    private static final int COL_TEXT_MUTED = 0xFF7B8494;

    private static final int COL_BTN_A = 0xFF4ADE80;
    private static final int COL_BTN_B = 0xFFF87171;
    private static final int COL_BTN_X = 0xFF60A5FA;
    private static final int COL_BTN_Y = 0xFFFBBF24;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint monoPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float density;

    private XboxBleProtocol.GamepadState state = new XboxBleProtocol.GamepadState();

    public GamepadVisualizerView(Context context) {
        super(context);
        this.density = context.getResources().getDisplayMetrics().density;

        fillPaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);

        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        textPaint.setTextAlign(Paint.Align.CENTER);

        monoPaint.setTypeface(Typeface.MONOSPACE);
        monoPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void updateState(XboxBleProtocol.GamepadState s) {
        this.state = s;
        invalidate();
    }

    private float dp(float v) {
        return v * density;
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        // Outer hardware card
        float inset = dp(1f);
        rect.set(inset, inset, w - inset, h - inset);
        fillPaint.setColor(COL_CARD_BG);
        c.drawRoundRect(rect, dp(16f), dp(16f), fillPaint);
        strokePaint.setColor(COL_CARD_BORDER);
        strokePaint.setStrokeWidth(dp(1f));
        c.drawRoundRect(rect, dp(16f), dp(16f), strokePaint);

        // Compute centered proportional layout frame
        float padX = w * 0.055f;
        float padY = h * 0.075f;
        float iw = w - padX * 2f;
        float ih = h - padY * 2f;

        // Subtle horizontal divider separating shoulder section from main deck
        float shoulderBottom = padY + ih * 0.30f;
        strokePaint.setColor(0xFF1F232A);
        strokePaint.setStrokeWidth(dp(1f));
        c.drawLine(padX, shoulderBottom, w - padX, shoulderBottom, strokePaint);

        // Top row: Analog Triggers (LT / RT)
        float trigW = iw * 0.28f;
        float trigH = Math.min(ih * 0.11f, dp(34f));
        float trigY = padY;
        drawTrigger(c, padX, trigY, trigW, trigH, state.lt, "LT", false);
        drawTrigger(c, w - padX - trigW, trigY, trigW, trigH, state.rt, "RT", true);

        // Second row: Bumpers (LB / RB)
        float bumpY = trigY + trigH + ih * 0.04f;
        float bumpH = Math.min(ih * 0.105f, dp(32f));
        drawBumper(c, padX, bumpY, trigW, bumpH, (state.buttons & XboxBleProtocol.BIT_LB) != 0, "LB");
        drawBumper(c, w - padX - trigW, bumpY, trigW, bumpH, (state.buttons & XboxBleProtocol.BIT_RB) != 0, "RB");

        // Center top cluster: View, Guide (Xbox), Menu
        float centerY = trigY + (bumpY + bumpH - trigY) * 0.50f;
        float smallR = Math.min(ih * 0.072f, dp(22f));
        float guideR = Math.min(ih * 0.095f, dp(29f));
        float centerSpread = iw * 0.088f;
        drawViewButton(c, w * 0.5f - centerSpread, centerY, smallR, (state.buttons & XboxBleProtocol.BIT_VIEW) != 0);
        drawGuideButton(c, w * 0.5f, centerY, guideR, (state.buttons & XboxBleProtocol.BIT_GUIDE) != 0);
        drawMenuButton(c, w * 0.5f + centerSpread, centerY, smallR, (state.buttons & XboxBleProtocol.BIT_MENU) != 0);

        // Main deck area below shoulder divider
        float deckTop = shoulderBottom + ih * 0.06f;
        float deckH = (padY + ih) - deckTop;
        float stickR = Math.min(iw * 0.092f, deckH * 0.36f);

        // Authentic offset Xbox / G Cloud layout:
        // Left Stick (upper-left), D-Pad (lower-mid-left), Right Stick (lower-mid-right), ABXY (upper-right)
        float lsX = padX + iw * 0.135f;
        float lsY = deckTop + deckH * 0.42f;

        float dpadX = padX + iw * 0.375f;
        float dpadY = deckTop + deckH * 0.58f;

        float rsX = padX + iw * 0.625f;
        float rsY = deckTop + deckH * 0.58f;

        float faceX = padX + iw * 0.865f;
        float faceY = deckTop + deckH * 0.42f;

        drawStick(c, lsX, lsY, stickR, state.lx, state.ly, (state.buttons & XboxBleProtocol.BIT_LS) != 0, "LEFT STICK");
        drawDpad(c, dpadX, dpadY, stickR * 0.94f, state.dpadMask);
        drawStick(c, rsX, rsY, stickR, state.rx, state.ry, (state.buttons & XboxBleProtocol.BIT_RS) != 0, "RIGHT STICK");
        drawFaceCluster(c, faceX, faceY, stickR * 0.98f);
    }

    private void drawTrigger(Canvas c, float x, float y, float w, float h, float val, String label, boolean rightAlignFill) {
        float radius = dp(8f);
        rect.set(x, y, x + w, y + h);
        fillPaint.setColor(COL_WELL_BG);
        c.drawRoundRect(rect, radius, radius, fillPaint);

        float clamped = Math.max(0f, Math.min(1f, val));
        if (clamped > 0.005f) {
            float fillW = Math.max(radius * 1.4f, w * clamped);
            if (rightAlignFill) {
                rect.set(x + w - fillW, y, x + w, y + h);
            } else {
                rect.set(x, y, x + fillW, y + h);
            }
            fillPaint.setColor(COL_ACTIVE_FILL);
            c.drawRoundRect(rect, radius, radius, fillPaint);
        }

        rect.set(x, y, x + w, y + h);
        strokePaint.setColor(clamped > 0.05f ? COL_ACTIVE_FILL : COL_WELL_BORDER);
        strokePaint.setStrokeWidth(dp(1.2f));
        c.drawRoundRect(rect, radius, radius, strokePaint);

        // Label and percentage
        int pct = Math.round(clamped * 100f);
        boolean invertedText = clamped > 0.52f;
        textPaint.setTextSize(h * 0.44f);
        textPaint.setColor(invertedText ? COL_ACTIVE_TEXT : COL_TEXT_PRIMARY);
        float textY = y + h * 0.66f;
        textPaint.setTextAlign(Paint.Align.LEFT);
        c.drawText(label, x + dp(12f), textY, textPaint);

        monoPaint.setTextSize(h * 0.42f);
        monoPaint.setColor(invertedText ? COL_ACTIVE_TEXT : COL_TEXT_MUTED);
        monoPaint.setTextAlign(Paint.Align.RIGHT);
        c.drawText(pct + "%", x + w - dp(12f), textY, monoPaint);
        textPaint.setTextAlign(Paint.Align.CENTER);
        monoPaint.setTextAlign(Paint.Align.CENTER);
    }

    private void drawBumper(Canvas c, float x, float y, float w, float h, boolean down, String label) {
        float radius = h * 0.45f;
        rect.set(x, y, x + w, y + h);
        fillPaint.setColor(down ? COL_ACTIVE_FILL : COL_CAP_BG);
        c.drawRoundRect(rect, radius, radius, fillPaint);
        strokePaint.setColor(down ? COL_ACTIVE_FILL : COL_CAP_BORDER);
        strokePaint.setStrokeWidth(dp(1.2f));
        c.drawRoundRect(rect, radius, radius, strokePaint);

        textPaint.setTextSize(h * 0.46f);
        textPaint.setColor(down ? COL_ACTIVE_TEXT : COL_TEXT_PRIMARY);
        c.drawText(label, x + w * 0.5f, y + h * 0.66f, textPaint);
    }

    private void drawViewButton(Canvas c, float cx, float cy, float r, boolean down) {
        drawRoundCap(c, cx, cy, r, down);
        strokePaint.setColor(down ? COL_ACTIVE_TEXT : COL_TEXT_PRIMARY);
        strokePaint.setStrokeWidth(dp(1.5f));
        float s = r * 0.34f;
        // Two overlapping miniature windows (Xbox View icon)
        rect.set(cx - s * 1.15f, cy - s * 0.95f, cx + s * 0.35f, cy + s * 0.35f);
        c.drawRect(rect, strokePaint);
        rect.set(cx - s * 0.35f, cy - s * 0.35f, cx + s * 1.15f, cy + s * 0.95f);
        c.drawRect(rect, strokePaint);

        drawSubLabel(c, cx, cy + r + dp(14f), "VIEW");
    }

    private void drawMenuButton(Canvas c, float cx, float cy, float r, boolean down) {
        drawRoundCap(c, cx, cy, r, down);
        strokePaint.setColor(down ? COL_ACTIVE_TEXT : COL_TEXT_PRIMARY);
        strokePaint.setStrokeWidth(dp(1.7f));
        float hw = r * 0.38f;
        float gap = r * 0.28f;
        c.drawLine(cx - hw, cy - gap, cx + hw, cy - gap, strokePaint);
        c.drawLine(cx - hw, cy, cx + hw, cy, strokePaint);
        c.drawLine(cx - hw, cy + gap, cx + hw, cy + gap, strokePaint);

        drawSubLabel(c, cx, cy + r + dp(14f), "MENU");
    }

    private void drawGuideButton(Canvas c, float cx, float cy, float r, boolean down) {
        drawRoundCap(c, cx, cy, r, down);
        // Clean minimalist X emblem
        strokePaint.setColor(down ? COL_ACTIVE_TEXT : COL_TEXT_PRIMARY);
        strokePaint.setStrokeWidth(dp(2.2f));
        float d = r * 0.38f;
        c.drawLine(cx - d, cy - d, cx + d, cy + d, strokePaint);
        c.drawLine(cx + d, cy - d, cx - d, cy + d, strokePaint);
        drawSubLabel(c, cx, cy + r + dp(14f), "XBOX");
    }

    private void drawRoundCap(Canvas c, float cx, float cy, float r, boolean down) {
        fillPaint.setColor(down ? COL_ACTIVE_FILL : COL_CAP_BG);
        c.drawCircle(cx, cy, r, fillPaint);
        strokePaint.setColor(down ? COL_ACTIVE_FILL : COL_CAP_BORDER);
        strokePaint.setStrokeWidth(dp(1.2f));
        c.drawCircle(cx, cy, r, strokePaint);
    }

    private void drawStick(Canvas c, float cx, float cy, float r, float ax, float ay, boolean pressed, String label) {
        // Outer recessed well
        fillPaint.setColor(COL_WELL_BG);
        c.drawCircle(cx, cy, r, fillPaint);
        strokePaint.setColor(pressed ? COL_ACTIVE_FILL : COL_WELL_BORDER);
        strokePaint.setStrokeWidth(dp(1.5f));
        c.drawCircle(cx, cy, r, strokePaint);

        // Subtle crosshair guide lines
        strokePaint.setColor(COL_GUIDE_LINE);
        strokePaint.setStrokeWidth(dp(1f));
        c.drawLine(cx - r * 0.78f, cy, cx + r * 0.78f, cy, strokePaint);
        c.drawLine(cx, cy - r * 0.78f, cx, cy + r * 0.78f, strokePaint);
        c.drawCircle(cx, cy, r * 0.45f, strokePaint);

        // Deflection vector line
        float travel = r * 0.56f;
        float knobX = cx + ax * travel;
        float knobY = cy + ay * travel;
        boolean moved = Math.abs(ax) > 0.01f || Math.abs(ay) > 0.01f;
        if (moved) {
            strokePaint.setColor(0xFF4B5563);
            strokePaint.setStrokeWidth(dp(1.5f));
            c.drawLine(cx, cy, knobX, knobY, strokePaint);
        }

        // Thumbstick cap
        float capR = r * 0.40f;
        fillPaint.setColor(pressed ? COL_ACTIVE_FILL : (moved ? 0xFF323946 : COL_CAP_BG));
        c.drawCircle(knobX, knobY, capR, fillPaint);
        strokePaint.setColor(pressed ? COL_ACTIVE_FILL : (moved ? COL_ACTIVE_FILL : 0xFF475163));
        strokePaint.setStrokeWidth(dp(1.8f));
        c.drawCircle(knobX, knobY, capR, strokePaint);

        // Inner concave rim detail
        strokePaint.setColor(pressed ? 0xFF9CA3AF : 0xFF2B313C);
        strokePaint.setStrokeWidth(dp(1f));
        c.drawCircle(knobX, knobY, capR * 0.62f, strokePaint);

        // Label + live coordinate readout
        drawSubLabel(c, cx, cy + r + dp(18f), label);
        monoPaint.setTextSize(dp(10.5f));
        monoPaint.setColor(moved ? COL_TEXT_PRIMARY : 0xFF525B6B);
        float dx = Math.abs(ax) < 0.005f ? 0f : ax;
        float dy = Math.abs(ay) < 0.005f ? 0f : -ay;
        String coords = String.format(Locale.US, "%+.2f, %+.2f", dx, dy);
        c.drawText(coords, cx, cy + r + dp(33f), monoPaint);
    }

    private void drawDpad(Canvas c, float cx, float cy, float r, int mask) {
        // Subtle circular dish behind the cross
        fillPaint.setColor(COL_WELL_BG);
        c.drawCircle(cx, cy, r * 1.04f, fillPaint);
        strokePaint.setColor(COL_WELL_BORDER);
        strokePaint.setStrokeWidth(dp(1.2f));
        c.drawCircle(cx, cy, r * 1.04f, strokePaint);

        float armHalf = r * 0.30f;
        float armLen = r * 0.90f;
        float corner = dp(6f);

        // Unified base cross
        fillPaint.setColor(COL_CAP_BG);
        rect.set(cx - armHalf, cy - armLen, cx + armHalf, cy + armLen);
        c.drawRoundRect(rect, corner, corner, fillPaint);
        rect.set(cx - armLen, cy - armHalf, cx + armLen, cy + armHalf);
        c.drawRoundRect(rect, corner, corner, fillPaint);

        // Directional active highlights
        fillPaint.setColor(COL_ACTIVE_FILL);
        if ((mask & XboxBleProtocol.DPAD_UP) != 0) {
            rect.set(cx - armHalf, cy - armLen, cx + armHalf, cy - armHalf * 0.25f);
            c.drawRoundRect(rect, corner, corner, fillPaint);
        }
        if ((mask & XboxBleProtocol.DPAD_DOWN) != 0) {
            rect.set(cx - armHalf, cy + armHalf * 0.25f, cx + armHalf, cy + armLen);
            c.drawRoundRect(rect, corner, corner, fillPaint);
        }
        if ((mask & XboxBleProtocol.DPAD_LEFT) != 0) {
            rect.set(cx - armLen, cy - armHalf, cx - armHalf * 0.25f, cy + armHalf);
            c.drawRoundRect(rect, corner, corner, fillPaint);
        }
        if ((mask & XboxBleProtocol.DPAD_RIGHT) != 0) {
            rect.set(cx + armHalf * 0.25f, cy - armHalf, cx + armLen, cy + armHalf);
            c.drawRoundRect(rect, corner, corner, fillPaint);
        }

        // Center pivot dimple
        fillPaint.setColor(COL_WELL_BG);
        c.drawCircle(cx, cy, armHalf * 0.45f, fillPaint);

        drawSubLabel(c, cx, cy + r * 1.04f + dp(18f), "D-PAD");
    }

    private void drawFaceCluster(Canvas c, float cx, float cy, float r) {
        float spread = r * 0.66f;
        float btnR = r * 0.34f;
        drawFaceButton(c, cx, cy + spread, btnR, (state.buttons & XboxBleProtocol.BIT_A) != 0, "A", COL_BTN_A);
        drawFaceButton(c, cx + spread, cy, btnR, (state.buttons & XboxBleProtocol.BIT_B) != 0, "B", COL_BTN_B);
        drawFaceButton(c, cx - spread, cy, btnR, (state.buttons & XboxBleProtocol.BIT_X) != 0, "X", COL_BTN_X);
        drawFaceButton(c, cx, cy - spread, btnR, (state.buttons & XboxBleProtocol.BIT_Y) != 0, "Y", COL_BTN_Y);
        drawSubLabel(c, cx, cy + r + dp(18f), "BUTTONS");
    }

    private void drawFaceButton(Canvas c, float cx, float cy, float r, boolean down, String label, int accentColor) {
        fillPaint.setColor(down ? accentColor : COL_CAP_BG);
        c.drawCircle(cx, cy, r, fillPaint);

        strokePaint.setColor(down ? accentColor : mixBorder(accentColor));
        strokePaint.setStrokeWidth(dp(down ? 2.0f : 1.5f));
        c.drawCircle(cx, cy, r, strokePaint);

        textPaint.setTextSize(r * 0.92f);
        textPaint.setColor(down ? COL_ACTIVE_TEXT : accentColor);
        c.drawText(label, cx, cy + r * 0.33f, textPaint);
    }

    private static int mixBorder(int accent) {
        // Subtle 35% tint of the button accent mixed into dark slate border
        int r = (((accent >> 16) & 0xFF) * 35 + 0x35 * 65) / 100;
        int g = (((accent >> 8) & 0xFF) * 35 + 0x3D * 65) / 100;
        int b = ((accent & 0xFF) * 35 + 0x4B * 65) / 100;
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private void drawSubLabel(Canvas c, float cx, float y, String label) {
        textPaint.setTextSize(dp(10.5f));
        textPaint.setColor(COL_TEXT_MUTED);
        c.drawText(label, cx, y, textPaint);
    }
}
