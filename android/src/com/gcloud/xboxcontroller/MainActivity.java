package com.gcloud.xboxcontroller;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Logitech G Cloud (GR0006) wireless Xbox BLE Controller activity.
 * Captures all physical gamepad keys, analog sticks, analog triggers, and D-pad hat events
 * and forwards them to XboxBleService (BLE HID-over-GATT 045E:0B13).
 */
public final class MainActivity extends Activity implements XboxBleService.UiCallback {

    private static final float STICK_DEADZONE = 0.04f;
    private static final float TRIGGER_DEADZONE = 0.02f;
    private static final String KEY_SCREENSHOT_SHORTCUT = "gamepad_screenshot_shortcut_key";

    private final XboxBleProtocol.GamepadState padState = new XboxBleProtocol.GamepadState();
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private XboxBleService bleService;
    private boolean serviceBound = false;
    private boolean screenDimmed = false;
    private boolean pendingDisableScreenshotChord = false;

    private TextView statusText;
    private View statusDot;
    private TextView statsText;
    private TextView hintText;
    private GamepadVisualizerView visualizer;
    private View blackoutOverlay;
    private Button rumbleBtn;
    private Button dimBtn;
    private Button disableShotBtn;

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            bleService = ((XboxBleService.LocalBinder) binder).getService();
            serviceBound = true;
            bleService.setUiCallback(MainActivity.this);
            if (rumbleBtn != null) {
                rumbleBtn.setText(bleService.isRumbleEnabled() ? "Rumble ON" : "Rumble OFF");
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            serviceBound = false;
            bleService = null;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemUi();
        buildUi();

        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) {
            statusText.setText("Bluetooth unavailable");
        } else if (!adapter.isEnabled()) {
            statusText.setText("Bluetooth is OFF — tap BT Settings to enable");
        } else {
            ensureServiceRunning();
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter != null && adapter.isEnabled()) {
            ensureServiceRunning();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemUi();
        if (pendingDisableScreenshotChord && Settings.System.canWrite(this)) {
            pendingDisableScreenshotChord = false;
            disableGCloudScreenshotChord();
        }
        refreshScreenshotShortcutButton();
    }

    @Override
    protected void onPause() {
        // Zero sticks/buttons when leaving foreground so nothing can stick, while keeping BLE linked.
        padState.reset();
        if (bleService != null) {
            bleService.sendNeutral();
        }
        if (visualizer != null) {
            visualizer.updateState(padState);
        }
        super.onPause();
    }

    @Override
    protected void onStop() {
        if (serviceBound) {
            if (bleService != null) {
                bleService.setUiCallback(null);
            }
            unbindService(serviceConnection);
            serviceBound = false;
            bleService = null;
        }
        super.onStop();
    }

    private void ensureServiceRunning() {
        Intent svcIntent = new Intent(this, XboxBleService.class);
        startForegroundService(svcIntent);
        if (!serviceBound) {
            bindService(svcIntent, serviceConnection, BIND_AUTO_CREATE);
        }
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        );
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable roundedBox(int fillColor, int strokeColor, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        gd.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) {
            gd.setStroke(dp(1), strokeColor);
        }
        return gd;
    }

    private StateListDrawable buttonBg(int normalFill, int pressedFill, int strokeColor, int radiusDp) {
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[] { android.R.attr.state_pressed }, roundedBox(pressedFill, strokeColor, radiusDp));
        sld.addState(new int[] {}, roundedBox(normalFill, strokeColor, radiusDp));
        return sld;
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0E1013);

        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        main.setPadding(dp(22), dp(16), dp(22), dp(14));

        // Top bar: Title + status chip on left, primary action pills on right
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout leftGroup = new LinearLayout(this);
        leftGroup.setOrientation(LinearLayout.HORIZONTAL);
        leftGroup.setGravity(Gravity.CENTER_VERTICAL);
        leftGroup.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView title = new TextView(this);
        title.setText("G Cloud Controller");
        title.setTextColor(0xFFF2F4F7);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
        leftGroup.addView(title);

        // Status chip
        LinearLayout statusChip = new LinearLayout(this);
        statusChip.setOrientation(LinearLayout.HORIZONTAL);
        statusChip.setGravity(Gravity.CENTER_VERTICAL);
        statusChip.setBackground(roundedBox(0xFF16191E, 0xFF262B34, 999));
        statusChip.setPadding(dp(11), dp(5), dp(12), dp(5));
        LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        chipLp.leftMargin = dp(14);
        statusChip.setLayoutParams(chipLp);

        statusDot = new View(this);
        statusDot.setBackground(roundedBox(0xFFD9A441, 0, 999));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dotLp.rightMargin = dp(8);
        statusDot.setLayoutParams(dotLp);
        statusChip.addView(statusDot);

        statusText = new TextView(this);
        statusText.setText("Starting...");
        statusText.setTextColor(0xFFD8DEE9);
        statusText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        statusText.setSingleLine(true);
        statusChip.addView(statusText);
        leftGroup.addView(statusChip);

        // Telemetry counter
        statsText = new TextView(this);
        statsText.setText("0 reports · 0 rumble");
        statsText.setTextColor(0xFF6B7280);
        statsText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        LinearLayout.LayoutParams statsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        statsLp.leftMargin = dp(12);
        statsText.setLayoutParams(statsLp);
        leftGroup.addView(statsText);

        header.addView(leftGroup);

        // Primary action pills
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        dimBtn = makePillButton("Screen Off", false, v -> toggleBlackout(true));
        rumbleBtn = makePillButton("Rumble ON", false, v -> {
            if (bleService != null) {
                boolean next = !bleService.isRumbleEnabled();
                bleService.setRumbleEnabled(next);
                rumbleBtn.setText(next ? "Rumble ON" : "Rumble OFF");
            }
        });
        Button guideBtn = makePillButton("Xbox Guide", false, v -> {
            setButton(XboxBleProtocol.BIT_GUIDE, true);
            uiHandler.postDelayed(() -> setButton(XboxBleProtocol.BIT_GUIDE, false), 120);
        });
        Button stopBtn = makePillButton("Stop", true, v -> {
            if (bleService != null) {
                bleService.stopControllerService();
            } else {
                stopService(new Intent(this, XboxBleService.class));
                finish();
            }
        });

        actions.addView(dimBtn);
        actions.addView(rumbleBtn);
        actions.addView(guideBtn);
        actions.addView(stopBtn);
        header.addView(actions);
        main.addView(header);

        // Center live hardware visualizer
        visualizer = new GamepadVisualizerView(this);
        visualizer.setFocusable(false);
        visualizer.setFocusableInTouchMode(false);
        LinearLayout.LayoutParams visLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        visLp.topMargin = dp(14);
        visLp.bottomMargin = dp(10);
        visualizer.setLayoutParams(visLp);
        main.addView(visualizer);

        // Minimal footer bar with status tip + secondary utility links
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);

        hintText = new TextView(this);
        hintText.setText("Pair 'GR0006' in Windows Settings -> Bluetooth & devices -> Add device");
        hintText.setTextColor(0xFF7B8494);
        hintText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        hintText.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        footer.addView(hintText);

        disableShotBtn = makeQuietButton("Disable Start+Select Shot", v -> {
            if (Settings.System.canWrite(this)) {
                disableGCloudScreenshotChord();
            } else {
                pendingDisableScreenshotChord = true;
                Intent intent = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        Uri.parse("package:" + getPackageName()));
                startActivity(intent);
            }
        });
        Button advBtn = makeQuietButton("Re-advertise", v -> {
            ensureServiceRunning();
            if (bleService != null) {
                bleService.restartAdvertising();
            }
        });
        Button btBtn = makeQuietButton("Bluetooth Settings", v ->
                startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
        footer.addView(disableShotBtn);
        footer.addView(advBtn);
        footer.addView(btBtn);
        main.addView(footer);
        refreshScreenshotShortcutButton();

        root.addView(main, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Pure OLED/IPS blackout overlay for battery saving while playing
        blackoutOverlay = new View(this);
        blackoutOverlay.setBackgroundColor(Color.BLACK);
        blackoutOverlay.setVisibility(View.GONE);
        blackoutOverlay.setFocusable(false);
        blackoutOverlay.setOnClickListener(v -> toggleBlackout(false));
        root.addView(blackoutOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        setContentView(root);
    }

    private Button makePillButton(String label, boolean danger, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(danger ? 0xFFF28B82 : 0xFFE6EAF0);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setBackground(danger
                ? buttonBg(0xFF23181A, 0xFF332124, 0xFF4D292E, 10)
                : buttonBg(0xFF1C2027, 0xFF292F3A, 0xFF2E3542, 10));
        b.setStateListAnimator(null);
        b.setFocusable(false);
        b.setFocusableInTouchMode(false);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(8);
        b.setLayoutParams(lp);
        b.setOnClickListener(listener);
        return b;
    }

    private Button makeQuietButton(String label, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(0xFF9AA4B2);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setBackground(buttonBg(0xFF14171C, 0xFF1F242C, 0xFF242933, 8));
        b.setStateListAnimator(null);
        b.setFocusable(false);
        b.setFocusableInTouchMode(false);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        b.setPadding(dp(12), dp(6), dp(12), dp(6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(8);
        b.setLayoutParams(lp);
        b.setOnClickListener(listener);
        return b;
    }

    private boolean isGCloudScreenshotChordActive() {
        if (!"GR0006".equalsIgnoreCase(Build.MODEL)) return false;
        return Settings.System.getInt(getContentResolver(), KEY_SCREENSHOT_SHORTCUT, 0) >= 0;
    }

    private void refreshScreenshotShortcutButton() {
        if (disableShotBtn != null) {
            disableShotBtn.setVisibility(isGCloudScreenshotChordActive() ? View.VISIBLE : View.GONE);
        }
    }

    private void disableGCloudScreenshotChord() {
        try {
            Settings.System.putInt(getContentResolver(), KEY_SCREENSHOT_SHORTCUT, -1);
            refreshScreenshotShortcutButton();
            if (hintText != null) {
                hintText.setText("Disabled G Cloud Start + Select screenshot shortcut");
            }
        } catch (Exception ignored) {
            refreshScreenshotShortcutButton();
        }
    }

    private void toggleBlackout(boolean dim) {
        screenDimmed = dim;
        blackoutOverlay.setVisibility(dim ? View.VISIBLE : View.GONE);
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = dim ? 0.01f : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        getWindow().setAttributes(lp);
    }

    private static boolean isGamepadEvent(int source) {
        return (source & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                || (source & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                || (source & InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        // Let Volume keys work normally if pressed
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) {
            return super.dispatchKeyEvent(event);
        }
        boolean down = (event.getAction() == KeyEvent.ACTION_DOWN);
        boolean up = (event.getAction() == KeyEvent.ACTION_UP);
        if (!down && !up) return super.dispatchKeyEvent(event);

        if (handleGamepadKey(code, down, event)) {
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private boolean handleGamepadKey(int keyCode, boolean down, KeyEvent event) {
        int source = event.getSource();
        switch (keyCode) {
            case KeyEvent.KEYCODE_BUTTON_A:
                setButton(XboxBleProtocol.BIT_A, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_B:
                setButton(XboxBleProtocol.BIT_B, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_X:
                setButton(XboxBleProtocol.BIT_X, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_Y:
                setButton(XboxBleProtocol.BIT_Y, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_L1:
                setButton(XboxBleProtocol.BIT_LB, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_R1:
                setButton(XboxBleProtocol.BIT_RB, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_L2:
                // Ignore digital L2 when hardware provides analog LTRIGGER/BRAKE to prevent 255 spikes
                if (!hasAnalogTrigger(event.getDevice(), MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE)) {
                    padState.lt = down ? 1f : 0f;
                    pushState();
                }
                return true;
            case KeyEvent.KEYCODE_BUTTON_R2:
                if (!hasAnalogTrigger(event.getDevice(), MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS)) {
                    padState.rt = down ? 1f : 0f;
                    pushState();
                }
                return true;
            case KeyEvent.KEYCODE_BUTTON_SELECT:
            case KeyEvent.KEYCODE_BACK:
                if (keyCode == KeyEvent.KEYCODE_BACK && !isGamepadEvent(source)) {
                    return false;
                }
                setButton(XboxBleProtocol.BIT_VIEW, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_START:
                setButton(XboxBleProtocol.BIT_MENU, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_MODE:
            case KeyEvent.KEYCODE_F10: // G Cloud Home button (key 68 -> F10 in Vendor_046d_Product_0af9.kl)
                setButton(XboxBleProtocol.BIT_GUIDE, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_THUMBL:
                setButton(XboxBleProtocol.BIT_LS, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_THUMBR:
                setButton(XboxBleProtocol.BIT_RS, down);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                setDpadBit(XboxBleProtocol.DPAD_UP, down);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                setDpadBit(XboxBleProtocol.DPAD_DOWN, down);
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                setDpadBit(XboxBleProtocol.DPAD_LEFT, down);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                setDpadBit(XboxBleProtocol.DPAD_RIGHT, down);
                return true;
            default:
                return false;
        }
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if ((event.getSource() & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                && event.getAction() == MotionEvent.ACTION_MOVE) {
            padState.lx = applyDeadzone(event.getAxisValue(MotionEvent.AXIS_X), STICK_DEADZONE);
            padState.ly = applyDeadzone(event.getAxisValue(MotionEvent.AXIS_Y), STICK_DEADZONE);
            padState.rx = applyDeadzone(event.getAxisValue(MotionEvent.AXIS_Z), STICK_DEADZONE);
            padState.ry = applyDeadzone(event.getAxisValue(MotionEvent.AXIS_RZ), STICK_DEADZONE);

            float lt = Math.max(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE));
            float rt = Math.max(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS));
            padState.lt = lt < TRIGGER_DEADZONE ? 0f : Math.min(1f, lt);
            padState.rt = rt < TRIGGER_DEADZONE ? 0f : Math.min(1f, rt);

            float hx = event.getAxisValue(MotionEvent.AXIS_HAT_X);
            float hy = event.getAxisValue(MotionEvent.AXIS_HAT_Y);
            int mask = 0;
            if (hy < -0.5f) mask |= XboxBleProtocol.DPAD_UP;
            else if (hy > 0.5f) mask |= XboxBleProtocol.DPAD_DOWN;
            if (hx < -0.5f) mask |= XboxBleProtocol.DPAD_LEFT;
            else if (hx > 0.5f) mask |= XboxBleProtocol.DPAD_RIGHT;
            padState.dpadMask = mask;

            pushState();
            return true;
        }
        return super.dispatchGenericMotionEvent(event);
    }

    private static boolean hasAnalogTrigger(InputDevice dev, int axis1, int axis2) {
        if (dev == null) return false;
        return dev.getMotionRange(axis1, InputDevice.SOURCE_JOYSTICK) != null
                || dev.getMotionRange(axis2, InputDevice.SOURCE_JOYSTICK) != null;
    }

    private static float applyDeadzone(float v, float dz) {
        if (Math.abs(v) < dz) return 0f;
        return Math.max(-1f, Math.min(1f, v));
    }

    private void setButton(int bit, boolean down) {
        int next = down ? (padState.buttons | bit) : (padState.buttons & ~bit);
        if (next != padState.buttons) {
            padState.buttons = next;
            pushState();
        }
    }

    private void setDpadBit(int bit, boolean down) {
        int next = down ? (padState.dpadMask | bit) : (padState.dpadMask & ~bit);
        if (next != padState.dpadMask) {
            padState.dpadMask = next;
            pushState();
        }
    }

    private void pushState() {
        if (bleService != null) {
            bleService.sendReport(XboxBleProtocol.encodeInput(padState));
        }
        if (!screenDimmed && visualizer != null) {
            visualizer.updateState(padState);
        }
    }

    @Override
    public void onServiceState(String status, String peerName, boolean connected, long sentCount, long rumbleCount) {
        if (connected) {
            String host = peerName != null ? peerName.split(" \\(")[0] : "PC";
            statusText.setText("Connected · " + host);
            statusText.setTextColor(0xFFF2F4F7);
            statusDot.setBackground(roundedBox(0xFF3FB950, 0, 999));
            hintText.setText("Active on Windows XInput · Tap Screen Off to dim display while playing (tap anywhere to wake)");
        } else {
            String shortStatus = status != null ? status.split("\n")[0] : "Ready";
            statusText.setText(shortStatus);
            statusText.setTextColor(0xFFD8DEE9);
            boolean isOff = shortStatus.contains("Stopped") || shortStatus.contains("OFF") || shortStatus.contains("failed");
            statusDot.setBackground(roundedBox(isOff ? 0xFF6B7280 : 0xFFD9A441, 0, 999));
            hintText.setText("Pair 'GR0006' in Windows Settings -> Bluetooth & devices -> Add device -> Bluetooth");
        }
        String repLabel = sentCount == 1 ? " report · " : " reports · ";
        statsText.setText(sentCount + repLabel + rumbleCount + " rumble");
    }

    @Override
    public void onServiceStopping() {
        finish();
    }
}
