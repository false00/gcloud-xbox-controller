package com.gcloud.xboxcontroller;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.media.AudioAttributes;
import android.os.Binder;
import android.os.IBinder;
import android.os.VibrationEffect;
import android.os.Vibrator;

/**
 * Foreground service hosting the BLE Xbox HID-over-GATT server so the GATT database
 * (0x180A / 0x180F / 0x1812) remains registered across app switches and brief backgrounding.
 */
public final class XboxBleService extends Service implements XboxBleHidServer.Listener {

    public static final String ACTION_STOP = "com.gcloud.xboxcontroller.ACTION_STOP";
    private static final String CHANNEL_ID = "gcloud_xbox_ble_channel";
    private static final int NOTIFICATION_ID = 1001;

    public interface UiCallback {
        void onServiceState(String status, String peerName, boolean connected, long sentCount, long rumbleCount);
        void onServiceStopping();
    }

    public final class LocalBinder extends Binder {
        public XboxBleService getService() {
            return XboxBleService.this;
        }
    }

    private final IBinder binder = new LocalBinder();
    private final AudioAttributes rumbleAudioAttrs = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build();

    private XboxBleHidServer bleServer;
    private Vibrator vibrator;
    private UiCallback uiCallback;

    private volatile boolean rumbleEnabled = true;
    private String lastStatus = "Starting BLE Xbox service...";
    private String lastPeer = null;
    private boolean lastConnected = false;
    private long lastSentCount = 0;
    private long lastRumbleCount = 0;

    @Override
    public void onCreate() {
        super.onCreate();
        vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        createNotificationChannel();
        startForeground(NOTIFICATION_ID, buildNotification("Starting BLE Xbox Controller..."));
        bleServer = new XboxBleHidServer(this, this);
        bleServer.start();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopControllerService();
            return START_NOT_STICKY;
        }
        if (bleServer != null) {
            bleServer.start();
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onDestroy() {
        if (vibrator != null) {
            try { vibrator.cancel(); } catch (Exception ignored) {}
        }
        if (bleServer != null) {
            bleServer.forceResendNeutral();
            bleServer.stop();
            bleServer = null;
        }
        super.onDestroy();
    }

    public void setUiCallback(UiCallback callback) {
        this.uiCallback = callback;
        if (callback != null) {
            callback.onServiceState(lastStatus, lastPeer, lastConnected, lastSentCount, lastRumbleCount);
        }
    }

    public void setRumbleEnabled(boolean enabled) {
        this.rumbleEnabled = enabled;
        if (!enabled && vibrator != null) {
            try { vibrator.cancel(); } catch (Exception ignored) {}
        }
    }

    public boolean isRumbleEnabled() {
        return rumbleEnabled;
    }

    public void sendReport(byte[] report) {
        if (bleServer != null) {
            bleServer.sendReport(report);
        }
    }

    public void sendNeutral() {
        if (bleServer != null) {
            bleServer.forceResendNeutral();
        }
    }

    public void restartAdvertising() {
        if (bleServer != null) {
            bleServer.start();
            bleServer.restartAdvertising();
        }
    }

    public void stopControllerService() {
        UiCallback cb = uiCallback;
        uiCallback = null;
        if (cb != null) {
            cb.onServiceStopping();
        }
        stopForeground(true);
        stopSelf();
    }

    @Override
    public void onStateChanged(String status, String peerName, boolean connected) {
        lastStatus = status;
        lastPeer = peerName;
        lastConnected = connected;
        String notifText = connected && peerName != null
                ? "Connected to " + peerName
                : status.replace('\n', ' ');
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIFICATION_ID, buildNotification(notifText));
        }
        UiCallback cb = uiCallback;
        if (cb != null) {
            cb.onServiceState(lastStatus, lastPeer, lastConnected, lastSentCount, lastRumbleCount);
        }
    }

    @Override
    public void onRumble(XboxBleProtocol.RumbleCommand command) {
        if (!rumbleEnabled || vibrator == null || !vibrator.hasVibrator()) return;
        int amp = command.amplitude255();
        if (amp <= 0) {
            vibrator.cancel();
            return;
        }
        int effectiveAmp = vibrator.hasAmplitudeControl() ? amp : VibrationEffect.DEFAULT_AMPLITUDE;
        vibrator.vibrate(VibrationEffect.createOneShot(command.durationMs(), effectiveAmp), rumbleAudioAttrs);
    }

    @Override
    public void onStats(long sentCount, long rumbleCount) {
        lastSentCount = sentCount;
        lastRumbleCount = rumbleCount;
        UiCallback cb = uiCallback;
        if (cb != null) {
            cb.onServiceState(lastStatus, lastPeer, lastConnected, lastSentCount, lastRumbleCount);
        }
    }

    private void createNotificationChannel() {
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID,
                "Xbox BLE Controller",
                NotificationManager.IMPORTANCE_LOW
        );
        ch.setDescription("Keeps the G Cloud wireless Xbox controller active");
        ch.setShowBadge(false);
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String text) {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT);

        Intent stopIntent = new Intent(this, XboxBleService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(
                this, 1, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT);

        return new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("G Cloud Controller")
                .setContentText(text)
                .setSmallIcon(R.drawable.ic_notif_gamepad)
                .setOngoing(true)
                .setContentIntent(openPi)
                .addAction(new Notification.Action.Builder(null, "Stop", stopPi).build())
                .build();
    }
}
