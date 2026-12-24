package com.gcloud.xboxcontroller;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.util.Log;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * BLE HID-over-GATT (HOGP) server presenting as an Xbox Wireless Controller (045E:0B13).
 * Uses latest-wins coalescing with no artificial throttling and requests CONNECTION_PRIORITY_HIGH
 * once subscribed so Windows 11 receives responsive, low-latency XInput reports.
 */
@SuppressLint("MissingPermission")
public final class XboxBleHidServer {

    private static final String TAG = "GCloudXboxBLE";
    private static final String PREFS_NAME = "gcloud_xbox_ble";

    public interface Listener {
        void onStateChanged(String status, String peerName, boolean connected);
        void onRumble(XboxBleProtocol.RumbleCommand command);
        void onStats(long sentCount, long rumbleCount);
    }

    private static UUID uuid16(int id) {
        return UUID.fromString(String.format("0000%04x-0000-1000-8000-00805f9b34fb", id));
    }

    private static final UUID UUID_DIS = uuid16(0x180A);
    private static final UUID UUID_PNP_ID = uuid16(0x2A50);
    private static final UUID UUID_MANUFACTURER = uuid16(0x2A29);
    private static final UUID UUID_MODEL = uuid16(0x2A24);

    private static final UUID UUID_BATTERY = uuid16(0x180F);
    private static final UUID UUID_BATTERY_LEVEL = uuid16(0x2A19);

    private static final UUID UUID_HID = uuid16(0x1812);
    private static final UUID UUID_HID_INFO = uuid16(0x2A4A);
    private static final UUID UUID_REPORT_MAP = uuid16(0x2A4B);
    private static final UUID UUID_HID_CONTROL_POINT = uuid16(0x2A4C);
    private static final UUID UUID_REPORT = uuid16(0x2A4D);
    private static final UUID UUID_PROTOCOL_MODE = uuid16(0x2A4E);

    private static final UUID UUID_CCCD = uuid16(0x2902);
    private static final UUID UUID_REPORT_REF = uuid16(0x2908);

    private final Context context;
    private final BluetoothManager btManager;
    private final BluetoothAdapter adapter;
    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final SharedPreferences prefs;

    private final Object lock = new Object();
    private final ArrayDeque<BluetoothGattService> pendingServices = new ArrayDeque<>();

    private BluetoothGattServer gattServer;
    private BluetoothLeAdvertiser advertiser;
    private BluetoothGatt priorityClient;
    private BluetoothGattCharacteristic inputChar;
    private BluetoothGattCharacteristic outputChar;
    private BluetoothGattCharacteristic batteryChar;
    private BluetoothGattDescriptor inputCccd;

    private BluetoothDevice connectedDevice;
    private CountDownLatch disconnectLatch = null;
    private boolean started = false;
    private boolean servicesReady = false;
    private boolean advertising = false;
    private boolean notifyEnabled = false;
    private boolean suspended = false;
    private boolean inFlight = false;
    private byte[] queuedReport = null;
    private byte[] lastReport = XboxBleProtocol.neutralReport();
    private byte[] lastRumbleBytes = new byte[XboxBleProtocol.OUTPUT_REPORT_SIZE];
    private byte protocolMode = 1; // Report Protocol Mode
    private long sentCount = 0;
    private long rumbleCount = 0;
    private boolean bondReceiverRegistered = false;

    private final Runnable inFlightWatchdog = new Runnable() {
        @Override
        public void run() {
            synchronized (lock) {
                if (inFlight) {
                    Log.w(TAG, "Notification callback watchdog fired; resetting inFlight");
                    inFlight = false;
                    if (queuedReport != null && notifyEnabled && !suspended && connectedDevice != null) {
                        byte[] next = queuedReport;
                        queuedReport = null;
                        pushLocked(next);
                    }
                }
            }
        }
    };

    private final BroadcastReceiver bondReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context ctx, Intent intent) {
            if (!BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(intent.getAction())) return;
            BluetoothDevice dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            int bondState = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR);
            if (dev == null) return;
            Log.i(TAG, "Bond state changed for " + dev.getAddress() + " -> " + bondState);
            if (bondState == BluetoothDevice.BOND_NONE) {
                prefs.edit().remove(subKey(dev.getAddress())).apply();
            } else if (bondState == BluetoothDevice.BOND_BONDED) {
                synchronized (lock) {
                    if (connectedDevice != null && connectedDevice.getAddress().equals(dev.getAddress())) {
                        maybeRestoreSubscriptionLocked(dev);
                    }
                }
            }
        }
    };

    public XboxBleHidServer(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.btManager = (BluetoothManager) this.context.getSystemService(Context.BLUETOOTH_SERVICE);
        this.adapter = btManager != null ? btManager.getAdapter() : null;
        this.listener = listener;
        this.prefs = this.context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public boolean start() {
        synchronized (lock) {
            if (started) return true;
            if (adapter == null || !adapter.isEnabled()) {
                emitState("Bluetooth is OFF", null, false);
                return false;
            }
            advertiser = adapter.getBluetoothLeAdvertiser();
            if (advertiser == null) {
                emitState("BLE advertising unsupported", null, false);
                return false;
            }

            gattServer = btManager.openGattServer(context, gattCallback);
            if (gattServer == null) {
                emitState("Failed to open GATT server", null, false);
                return false;
            }

            if (!bondReceiverRegistered) {
                context.registerReceiver(bondReceiver, new IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED));
                bondReceiverRegistered = true;
            }

            started = true;
            servicesReady = false;
            pendingServices.clear();
            pendingServices.add(buildDeviceInfoService());
            pendingServices.add(buildBatteryService());
            pendingServices.add(buildHidService());

            emitState("Starting BLE Xbox service...", null, false);
            BluetoothGattService first = pendingServices.pollFirst();
            if (first == null || !gattServer.addService(first)) {
                stop();
                emitState("Failed to register GATT services", null, false);
                return false;
            }
            return true;
        }
    }

    public void stop() {
        BluetoothGattServer srv;
        BluetoothLeAdvertiser adv;
        BluetoothDevice dev;
        BluetoothGatt pClient;
        CountDownLatch latch = null;
        synchronized (lock) {
            started = false;
            servicesReady = false;
            notifyEnabled = false;
            suspended = false;
            inFlight = false;
            queuedReport = null;
            pendingServices.clear();
            srv = gattServer;
            adv = advertiser;
            dev = connectedDevice;
            pClient = priorityClient;
            gattServer = null;
            advertiser = null;
            connectedDevice = null;
            priorityClient = null;
            advertising = false;
            if (srv != null && dev != null) {
                latch = new CountDownLatch(1);
                disconnectLatch = latch;
            }
        }
        mainHandler.removeCallbacks(inFlightWatchdog);
        if (bondReceiverRegistered) {
            try {
                context.unregisterReceiver(bondReceiver);
            } catch (Exception ignored) {}
            bondReceiverRegistered = false;
        }
        if (adv != null) {
            try { adv.stopAdvertising(advertiseCallback); } catch (Exception ignored) {}
        }
        // Release priorityClient BEFORE cancelConnection so the shared BLE ACL drops cleanly
        // before gattServer.close() removes 0x1812 (preventing Windows from unloading hidbthle.sys).
        if (pClient != null) {
            try { pClient.disconnect(); } catch (Exception ignored) {}
            try { pClient.close(); } catch (Exception ignored) {}
        }
        if (srv != null) {
            if (dev != null) {
                try { srv.cancelConnection(dev); } catch (Exception ignored) {}
                if (latch != null) {
                    try {
                        latch.await(1500, TimeUnit.MILLISECONDS);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    synchronized (lock) {
                        if (disconnectLatch == latch) disconnectLatch = null;
                    }
                }
            }
            try { srv.close(); } catch (Exception ignored) {}
        }
        emitState("Stopped", null, false);
    }

    public void sendReport(byte[] report) {
        if (report == null || report.length != XboxBleProtocol.INPUT_REPORT_SIZE) return;
        synchronized (lock) {
            if (Arrays.equals(lastReport, report) && queuedReport == null) {
                return;
            }
            lastReport = report;
            if (!notifyEnabled || suspended || connectedDevice == null || gattServer == null) {
                return;
            }
            if (inFlight) {
                queuedReport = report;
                return;
            }
            pushLocked(report);
        }
    }

    public void forceResendNeutral() {
        byte[] neutral = XboxBleProtocol.neutralReport();
        synchronized (lock) {
            lastReport = neutral;
            if (!notifyEnabled || suspended || connectedDevice == null || gattServer == null) return;
            if (inFlight) {
                queuedReport = neutral;
            } else {
                pushLocked(neutral);
            }
        }
    }

    public void restartAdvertising() {
        synchronized (lock) {
            if (!started) return;
            stopAdvertisingLocked();
            startAdvertisingLocked();
        }
    }

    public void disconnectHost() {
        BluetoothGattServer srv;
        BluetoothDevice dev;
        synchronized (lock) {
            srv = gattServer;
            dev = connectedDevice;
        }
        if (srv != null && dev != null) {
            try { srv.cancelConnection(dev); } catch (Exception ignored) {}
        }
    }

    private BluetoothGattService buildDeviceInfoService() {
        BluetoothGattService dis = new BluetoothGattService(UUID_DIS, BluetoothGattService.SERVICE_TYPE_PRIMARY);
        dis.addCharacteristic(makeChar(
                UUID_PNP_ID,
                BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ,
                XboxBleProtocol.PNP_ID
        ));
        dis.addCharacteristic(makeChar(
                UUID_MANUFACTURER,
                BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ,
                "Microsoft".getBytes()
        ));
        dis.addCharacteristic(makeChar(
                UUID_MODEL,
                BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ,
                "Xbox Wireless Controller".getBytes()
        ));
        return dis;
    }

    private BluetoothGattService buildBatteryService() {
        BluetoothGattService bat = new BluetoothGattService(UUID_BATTERY, BluetoothGattService.SERVICE_TYPE_PRIMARY);
        batteryChar = makeChar(
                UUID_BATTERY_LEVEL,
                BluetoothGattCharacteristic.PROPERTY_READ | BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_READ,
                new byte[] { readBatteryLevel() }
        );
        BluetoothGattDescriptor batCccd = new BluetoothGattDescriptor(
                UUID_CCCD,
                BluetoothGattDescriptor.PERMISSION_READ | BluetoothGattDescriptor.PERMISSION_WRITE
        );
        batCccd.setValue(BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE);
        batteryChar.addDescriptor(batCccd);
        bat.addCharacteristic(batteryChar);
        return bat;
    }

    private BluetoothGattService buildHidService() {
        final int rEnc = BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED;
        final int wEnc = BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED;
        final int rwEnc = rEnc | wEnc;

        BluetoothGattService hid = new BluetoothGattService(UUID_HID, BluetoothGattService.SERVICE_TYPE_PRIMARY);

        hid.addCharacteristic(makeChar(
                UUID_HID_INFO,
                BluetoothGattCharacteristic.PROPERTY_READ,
                rEnc,
                XboxBleProtocol.HID_INFO
        ));
        hid.addCharacteristic(makeChar(
                UUID_REPORT_MAP,
                BluetoothGattCharacteristic.PROPERTY_READ,
                rEnc,
                XboxBleProtocol.REPORT_MAP
        ));
        hid.addCharacteristic(makeChar(
                UUID_HID_CONTROL_POINT,
                BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                wEnc,
                new byte[] { 0 }
        ));
        hid.addCharacteristic(makeChar(
                UUID_PROTOCOL_MODE,
                BluetoothGattCharacteristic.PROPERTY_READ | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                rwEnc,
                new byte[] { 1 }
        ));

        inputChar = makeChar(
                UUID_REPORT,
                BluetoothGattCharacteristic.PROPERTY_READ | BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                rEnc,
                XboxBleProtocol.neutralReport()
        );
        inputCccd = new BluetoothGattDescriptor(
                UUID_CCCD,
                BluetoothGattDescriptor.PERMISSION_READ_ENCRYPTED | BluetoothGattDescriptor.PERMISSION_WRITE_ENCRYPTED
        );
        inputCccd.setValue(BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE);
        inputChar.addDescriptor(inputCccd);
        inputChar.addDescriptor(makeReportRef(XboxBleProtocol.INPUT_REPORT_ID, 1));
        hid.addCharacteristic(inputChar);

        outputChar = makeChar(
                UUID_REPORT,
                BluetoothGattCharacteristic.PROPERTY_READ
                        | BluetoothGattCharacteristic.PROPERTY_WRITE
                        | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                rwEnc,
                new byte[XboxBleProtocol.OUTPUT_REPORT_SIZE]
        );
        outputChar.addDescriptor(makeReportRef(XboxBleProtocol.OUTPUT_REPORT_ID, 2));
        hid.addCharacteristic(outputChar);

        return hid;
    }

    private static BluetoothGattCharacteristic makeChar(UUID uuid, int props, int perms, byte[] val) {
        BluetoothGattCharacteristic c = new BluetoothGattCharacteristic(uuid, props, perms);
        c.setValue(val);
        return c;
    }

    private static BluetoothGattDescriptor makeReportRef(int reportId, int reportType) {
        BluetoothGattDescriptor d = new BluetoothGattDescriptor(
                UUID_REPORT_REF,
                BluetoothGattDescriptor.PERMISSION_READ_ENCRYPTED
        );
        d.setValue(new byte[] { (byte) reportId, (byte) reportType });
        return d;
    }

    private byte readBatteryLevel() {
        BatteryManager bm = (BatteryManager) context.getSystemService(Context.BATTERY_SERVICE);
        if (bm != null) {
            int pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            if (pct >= 0 && pct <= 100) return (byte) pct;
        }
        return 100;
    }

    private static String subKey(String address) {
        return "cccd_" + address;
    }

    private void startAdvertisingLocked() {
        if (!started || advertiser == null || advertising) return;
        AdvertiseSettings settings = new AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                .setConnectable(true)
                .setTimeout(0)
                .build();
        AdvertiseData advData = new AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .addServiceUuid(new ParcelUuid(UUID_HID))
                .build();
        AdvertiseData scanResp = new AdvertiseData.Builder()
                .setIncludeDeviceName(true)
                .build();
        try {
            advertiser.startAdvertising(settings, advData, scanResp, advertiseCallback);
            advertising = true;
        } catch (Exception e) {
            Log.e(TAG, "startAdvertising exception", e);
            emitState("Advertise error: " + e.getMessage(), null, false);
        }
    }

    private void stopAdvertisingLocked() {
        if (advertiser != null && advertising) {
            try { advertiser.stopAdvertising(advertiseCallback); } catch (Exception ignored) {}
            advertising = false;
        }
    }

    private final AdvertiseCallback advertiseCallback = new AdvertiseCallback() {
        @Override
        public void onStartSuccess(AdvertiseSettings settingsInEffect) {
            Log.i(TAG, "BLE HOGP advertising started");
            synchronized (lock) {
                if (connectedDevice == null) {
                    emitState("Advertising as BLE Xbox Controller\nPair '" + safeAdapterName() + "' in Windows Bluetooth settings", null, false);
                }
            }
        }

        @Override
        public void onStartFailure(int errorCode) {
            Log.e(TAG, "BLE advertise failed: " + errorCode);
            synchronized (lock) {
                advertising = false;
            }
            emitState("BLE advertising failed (code " + errorCode + ")", null, false);
        }
    };

    private String safeAdapterName() {
        try {
            String n = adapter != null ? adapter.getName() : null;
            return (n != null && !n.isEmpty()) ? n : "GR0006";
        } catch (Exception e) {
            return "GR0006";
        }
    }

    private void pushLocked(byte[] report) {
        if (gattServer == null || inputChar == null || connectedDevice == null) return;
        inFlight = true;
        inputChar.setValue(report);
        boolean ok = gattServer.notifyCharacteristicChanged(connectedDevice, inputChar, false);
        if (ok) {
            mainHandler.removeCallbacks(inFlightWatchdog);
            mainHandler.postDelayed(inFlightWatchdog, 1000);
        } else {
            inFlight = false;
        }
    }

    private void maybeRestoreSubscriptionLocked(BluetoothDevice device) {
        if (notifyEnabled) return;
        if (device.getBondState() == BluetoothDevice.BOND_BONDED
                && prefs.getBoolean(subKey(device.getAddress()), false)) {
            Log.i(TAG, "Restoring cached CCCD subscription for bonded host " + device.getAddress());
            notifyEnabled = true;
            suspended = false;
            inputCccd.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            emitState("Connected (XInput active)", peerLabel(device), true);
            requestHighPriority(device);
            pushLocked(lastReport);
        }
    }

    private void requestHighPriority(BluetoothDevice device) {
        mainHandler.post(() -> {
            synchronized (lock) {
                if (!started || connectedDevice == null || !connectedDevice.getAddress().equals(device.getAddress())) {
                    return;
                }
                if (priorityClient != null) {
                    try { priorityClient.close(); } catch (Exception ignored) {}
                    priorityClient = null;
                }
                try {
                    priorityClient = device.connectGatt(context, false, new BluetoothGattCallback() {
                        @Override
                        public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
                            if (newState == BluetoothProfile.STATE_CONNECTED) {
                                boolean ok = gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH);
                                Log.i(TAG, "requestConnectionPriority(HIGH) -> " + ok);
                            }
                        }
                    }, BluetoothDevice.TRANSPORT_LE);
                } catch (Exception e) {
                    Log.w(TAG, "Priority client failed: " + e.getMessage());
                }
            }
        });
    }

    private String peerLabel(BluetoothDevice dev) {
        if (dev == null) return "";
        String name = dev.getName();
        return (name != null && !name.isEmpty()) ? name + " (" + dev.getAddress() + ")" : dev.getAddress();
    }

    private final BluetoothGattServerCallback gattCallback = new BluetoothGattServerCallback() {
        @Override
        public void onServiceAdded(int status, BluetoothGattService service) {
            Log.i(TAG, "onServiceAdded uuid=" + service.getUuid() + " status=" + status);
            synchronized (lock) {
                if (!started || gattServer == null) return;
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    emitState("GATT service error (" + status + ") on " + service.getUuid(), null, false);
                    return;
                }
                BluetoothGattService next = pendingServices.pollFirst();
                if (next != null) {
                    gattServer.addService(next);
                } else {
                    servicesReady = true;
                    if (connectedDevice != null) {
                        maybeRestoreSubscriptionLocked(connectedDevice);
                    }
                    startAdvertisingLocked();
                }
            }
        }

        @Override
        public void onConnectionStateChange(BluetoothDevice device, int status, int newState) {
            Log.i(TAG, "onConnectionStateChange dev=" + device.getAddress() + " status=" + status + " state=" + newState + " bond=" + device.getBondState());
            synchronized (lock) {
                if (newState == BluetoothProfile.STATE_DISCONNECTED && disconnectLatch != null) {
                    disconnectLatch.countDown();
                }
                if (!started) return;
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    connectedDevice = device;
                    inFlight = false;
                    queuedReport = null;
                    suspended = false;
                    if (!notifyEnabled) {
                        emitState("Host connected — waiting for Windows XInput...", peerLabel(device), false);
                        if (servicesReady) {
                            maybeRestoreSubscriptionLocked(device);
                        }
                    }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    if (connectedDevice != null && connectedDevice.getAddress().equals(device.getAddress())) {
                        connectedDevice = null;
                    }
                    notifyEnabled = false;
                    suspended = false;
                    inFlight = false;
                    queuedReport = null;
                    mainHandler.removeCallbacks(inFlightWatchdog);
                    if (priorityClient != null) {
                        try { priorityClient.close(); } catch (Exception ignored) {}
                        priorityClient = null;
                    }
                    emitState("Disconnected — advertising for reconnect...", null, false);
                    stopAdvertisingLocked();
                    startAdvertisingLocked();
                }
            }
        }

        @Override
        public void onCharacteristicReadRequest(BluetoothDevice device, int requestId, int offset, BluetoothGattCharacteristic c) {
            byte[] val;
            synchronized (lock) {
                if (c == inputChar) {
                    val = lastReport;
                } else if (c == outputChar) {
                    val = lastRumbleBytes;
                } else if (c == batteryChar) {
                    val = new byte[] { readBatteryLevel() };
                } else if (UUID_PROTOCOL_MODE.equals(c.getUuid())) {
                    val = new byte[] { protocolMode };
                } else {
                    val = c.getValue() != null ? c.getValue() : new byte[0];
                }
            }
            byte[] slice = (offset >= 0 && offset <= val.length)
                    ? Arrays.copyOfRange(val, offset, val.length)
                    : new byte[0];
            BluetoothGattServer srv = gattServer;
            if (srv != null) {
                srv.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice);
            }
        }

        @Override
        public void onDescriptorReadRequest(BluetoothDevice device, int requestId, int offset, BluetoothGattDescriptor d) {
            byte[] val = d.getValue() != null ? d.getValue() : new byte[] { 0, 0 };
            byte[] slice = (offset >= 0 && offset <= val.length)
                    ? Arrays.copyOfRange(val, offset, val.length)
                    : new byte[0];
            BluetoothGattServer srv = gattServer;
            if (srv != null) {
                srv.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice);
            }
        }

        @Override
        public void onDescriptorWriteRequest(
                BluetoothDevice device,
                int requestId,
                BluetoothGattDescriptor d,
                boolean preparedWrite,
                boolean responseNeeded,
                int offset,
                byte[] value
        ) {
            if (value == null) value = new byte[0];
            d.setValue(value);
            BluetoothGattServer srv = gattServer;
            if (responseNeeded && srv != null) {
                srv.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value);
            }
            if (d == inputCccd) {
                boolean enabled = value.length > 0 && (value[0] & 0x01) != 0;
                Log.i(TAG, "Input CCCD write from " + device.getAddress() + " enabled=" + enabled);
                synchronized (lock) {
                    connectedDevice = device;
                    notifyEnabled = enabled;
                    suspended = false;
                    if (enabled) {
                        prefs.edit()
                                .putBoolean(subKey(device.getAddress()), true)
                                .putString("last_host_addr", device.getAddress())
                                .apply();
                        emitState("Connected (XInput active)", peerLabel(device), true);
                        requestHighPriority(device);
                        if (!inFlight) pushLocked(lastReport);
                    } else {
                        prefs.edit().remove(subKey(device.getAddress())).apply();
                        emitState("Host unsubscribed", peerLabel(device), false);
                    }
                }
            }
        }

        @Override
        public void onCharacteristicWriteRequest(
                BluetoothDevice device,
                int requestId,
                BluetoothGattCharacteristic c,
                boolean preparedWrite,
                boolean responseNeeded,
                int offset,
                byte[] value
        ) {
            if (value == null) value = new byte[0];
            BluetoothGattServer srv = gattServer;
            if (responseNeeded && srv != null) {
                srv.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value);
            }
            if (c == outputChar) {
                XboxBleProtocol.RumbleCommand cmd = XboxBleProtocol.parseRumble(value);
                long sc, rc;
                synchronized (lock) {
                    if (value.length == lastRumbleBytes.length) {
                        System.arraycopy(value, 0, lastRumbleBytes, 0, value.length);
                    }
                    // Receiving an encrypted rumble write confirms host is actively linked.
                    if (!notifyEnabled) maybeRestoreSubscriptionLocked(device);
                    rumbleCount++;
                    sc = sentCount;
                    rc = rumbleCount;
                }
                if (cmd != null) {
                    mainHandler.post(() -> {
                        listener.onRumble(cmd);
                        listener.onStats(sc, rc);
                    });
                }
            } else if (UUID_HID_CONTROL_POINT.equals(c.getUuid()) && value.length >= 1) {
                boolean suspend = (value[0] == 0);
                Log.i(TAG, "HID Control Point write: suspend=" + suspend);
                synchronized (lock) {
                    suspended = suspend;
                    if (!suspend && !notifyEnabled) {
                        maybeRestoreSubscriptionLocked(device);
                    } else if (!suspend && notifyEnabled && !inFlight) {
                        pushLocked(lastReport);
                    }
                }
            } else if (UUID_PROTOCOL_MODE.equals(c.getUuid()) && value.length >= 1) {
                synchronized (lock) {
                    protocolMode = value[0];
                }
            }
        }

        @Override
        public void onNotificationSent(BluetoothDevice device, int status) {
            long sc, rc;
            boolean reportStats = false;
            synchronized (lock) {
                mainHandler.removeCallbacks(inFlightWatchdog);
                inFlight = false;
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    sentCount++;
                    if ((sentCount & 0x0F) == 1) {
                        reportStats = true;
                    }
                }
                sc = sentCount;
                rc = rumbleCount;
                if (queuedReport != null && notifyEnabled && !suspended && connectedDevice != null) {
                    byte[] next = queuedReport;
                    queuedReport = null;
                    pushLocked(next);
                }
            }
            if (reportStats) {
                mainHandler.post(() -> listener.onStats(sc, rc));
            }
        }
    };

    private void emitState(String status, String peerName, boolean connected) {
        mainHandler.post(() -> listener.onStateChanged(status, peerName, connected));
    }
}
