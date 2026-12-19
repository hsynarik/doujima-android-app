package com.ccg.doujima;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.ParcelUuid;

import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Native Android BLE GATT Hybrid Client for DOUJIMA1/2.
 * Provides:
 *  - Auto-discovery & cached MAC fast reconnect (~250 ms) to ESP32 NimBLE GATT Server
 *  - Zero-hotspot control commands (including remote wifi_on / wifi_off wake!)
 *  - 2-byte binary Music Sync streaming over WRITE_TYPE_NO_RESPONSE (~20 Hz)
 *  - Live BLE Notify telemetry stream for Screen-OFF Audio & Haptic Mirror without Wi-Fi!
 */
public final class DoujimaBleClient {

    public static final UUID SERVICE_UUID      = UUID.fromString("d0011a55-cc60-4a10-9c00-000000000001");
    public static final UUID CHAR_CMD_UUID     = UUID.fromString("d0011a55-cc60-4a10-9c00-000000000002");
    public static final UUID CHAR_STATE_UUID   = UUID.fromString("d0011a55-cc60-4a10-9c00-000000000003");
    public static final UUID CHAR_JSON_TX_UUID = UUID.fromString("d0011a55-cc60-4a10-9c00-000000000004");
    public static final UUID CHAR_JSON_RX_UUID = UUID.fromString("d0011a55-cc60-4a10-9c00-000000000005");
    private static final UUID CCCD_UUID        = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private static final String KEY_BLE_MAC    = "last_ble_mac";

    public interface TelemetryListener {
        void onBleStateJson(String json);
    }

    public interface JsonStreamListener {
        void onJsonMessage(String json);
        void onBleConnectionChanged(boolean connected);
    }

    private static final Object LOCK = new Object();
    private static final Object CMD_LOCK = new Object();
    private static BluetoothGatt sGatt;
    private static BluetoothGattCharacteristic sCmdChar;
    private static BluetoothGattCharacteristic sStateChar;
    private static BluetoothGattCharacteristic sJsonTxChar;
    private static BluetoothGattCharacteristic sJsonRxChar;
    private static volatile boolean sReady = false;
    private static volatile String sLatestStateJson = null;
    private static volatile String sFreshReplyJson = null;
    private static volatile TelemetryListener sListener = null;
    private static volatile JsonStreamListener sJsonListener = null;
    private static final ByteArrayOutputStream sJsonRxBytes = new ByteArrayOutputStream(2048);

    private static CountDownLatch sConnectLatch;
    private static CountDownLatch sCccdLatch;
    private static CountDownLatch sMtuLatch;
    private static CountDownLatch sWriteLatch;
    private static CountDownLatch sNotifyLatch;
    private static volatile int sNegotiatedMtu = 23;

    public static void setTelemetryListener(TelemetryListener listener) {
        sListener = listener;
    }

    public static boolean hasJsonTunnel() {
        return isConnected() && sJsonTxChar != null && sJsonRxChar != null;
    }

    public static boolean hasBlePermissions(Context ctx) {
        if (Build.VERSION.SDK_INT >= 31) {
            return ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                    && ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    public static boolean isConnected() {
        return sReady && sGatt != null && sCmdChar != null;
    }

    public static String getLatestStateJson() {
        return sLatestStateJson;
    }

    public static void disconnect() {
        synchronized (LOCK) {
            sReady = false;
            sNegotiatedMtu = 23;
            sCmdChar = null;
            sStateChar = null;
            sJsonTxChar = null;
            sJsonRxChar = null;
            synchronized (sJsonRxBytes) {
                sJsonRxBytes.reset();
            }
            if (sGatt != null) {
                try { sGatt.disconnect(); } catch (Exception ignored) {}
                try { sGatt.close(); } catch (Exception ignored) {}
                sGatt = null;
            }
        }
    }

    /**
     * Ensures a live GATT connection to DOUJIMA1/2 (uses cached MAC first, falls back to LE scan).
     * Serialized via CMD_LOCK so rapid taps never collide or tear down an in-flight connection.
     */
    public static boolean ensureConnected(Context ctx, int timeoutMs) {
        if (isConnected()) return true;
        synchronized (CMD_LOCK) {
            if (isConnected()) return true;
            if (!hasBlePermissions(ctx)) return false;

            BluetoothManager bm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
            if (bm == null) return false;
            BluetoothAdapter adapter = bm.getAdapter();
            if (adapter == null || !adapter.isEnabled()) return false;

            SharedPreferences sp = ctx.getSharedPreferences(DoujimaQuickApi.PREFS, Context.MODE_PRIVATE);
            String savedMac = sp.getString(KEY_BLE_MAC, null);

            // 1) Fast direct connect to cached BLE MAC
            if (savedMac != null && !savedMac.isEmpty()) {
                try {
                    BluetoothDevice dev = adapter.getRemoteDevice(savedMac);
                    if (connectDevice(ctx.getApplicationContext(), dev, Math.min(timeoutMs, 2500))) {
                        return true;
                    }
                } catch (Exception ignored) {
                }
            }

            // 2) Scan for DOUJIMA1/2 by Service UUID
            BluetoothDevice scanned = scanForDoujima(adapter, Math.min(timeoutMs, 3500));
            if (scanned == null) return false;

            sp.edit().putString(KEY_BLE_MAC, scanned.getAddress()).apply();
            return connectDevice(ctx.getApplicationContext(), scanned, 3000);
        }
    }

    private static BluetoothDevice scanForDoujima(BluetoothAdapter adapter, int scanMs) {
        BluetoothLeScanner scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) return null;

        AtomicReference<BluetoothDevice> found = new AtomicReference<>(null);
        CountDownLatch latch = new CountDownLatch(1);

        ScanCallback cb = new ScanCallback() {
            @Override
            public void onScanResult(int callbackType, ScanResult result) {
                if (result != null && result.getDevice() != null) {
                    found.compareAndSet(null, result.getDevice());
                    latch.countDown();
                }
            }
        };

        try {
            ScanFilter filter = new ScanFilter.Builder()
                    .setServiceUuid(new ParcelUuid(SERVICE_UUID))
                    .build();
            ScanSettings settings = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .build();
            scanner.startScan(Collections.singletonList(filter), settings, cb);
            latch.await(scanMs, TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {
        } finally {
            try { scanner.stopScan(cb); } catch (Exception ignored) {}
        }
        return found.get();
    }

    private static boolean connectDevice(Context appCtx, BluetoothDevice device, int timeoutMs) {
        disconnect();
        CountDownLatch latch = new CountDownLatch(1);
        sConnectLatch = latch;

        BluetoothGattCallback gattCb = new BluetoothGattCallback() {
            @Override
            public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    // Android 14-17 automatically negotiates max MTU (247 with NimBLE) and Samsung
                    // One UI can stall onMtuChanged if requestMtu is called before discoverServices().
                    // Always discoverServices() immediately for reliable ~200 ms connects!
                    try {
                        gatt.discoverServices();
                    } catch (Exception ignored) {
                    }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    synchronized (LOCK) {
                        sReady = false;
                        sCmdChar = null;
                        sStateChar = null;
                        sJsonTxChar = null;
                        sJsonRxChar = null;
                        synchronized (sJsonRxBytes) {
                            sJsonRxBytes.reset();
                        }
                        if (sGatt == gatt) {
                            try { gatt.close(); } catch (Exception ignored) {}
                            sGatt = null;
                        }
                    }
                    latch.countDown();
                    JsonStreamListener jl = sJsonListener;
                    if (jl != null) {
                        try { jl.onBleConnectionChanged(false); } catch (Exception ignored) {}
                    }
                }
            }

            @Override
            public void onMtuChanged(BluetoothGatt gatt, int mtu, int status) {
                if (status == BluetoothGatt.GATT_SUCCESS && mtu >= 23) {
                    sNegotiatedMtu = mtu;
                }
                Log.i("DoujimaBle", "onMtuChanged mtu=" + mtu + " status=" + status);
                CountDownLatch ml = sMtuLatch;
                if (ml != null) ml.countDown();
            }

            @Override
            public void onServicesDiscovered(BluetoothGatt gatt, int status) {
                boolean waitingForCccd = false;
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    BluetoothGattService svc = gatt.getService(SERVICE_UUID);
                    if (svc != null) {
                        synchronized (LOCK) {
                            sCmdChar    = svc.getCharacteristic(CHAR_CMD_UUID);
                            sStateChar  = svc.getCharacteristic(CHAR_STATE_UUID);
                            sJsonTxChar = svc.getCharacteristic(CHAR_JSON_TX_UUID);
                            sJsonRxChar = svc.getCharacteristic(CHAR_JSON_RX_UUID);
                            sReady = (sCmdChar != null && sStateChar != null);
                        }
                        if (sStateChar != null) {
                            waitingForCccd = setNotificationsEnabled(gatt, sStateChar, true);
                        }
                    }
                }
                if (!waitingForCccd) {
                    latch.countDown();
                }
            }

            @Override
            public void onDescriptorWrite(BluetoothGatt gatt, BluetoothGattDescriptor descriptor, int status) {
                // GATT queue is now 100% idle -> release connect or JSON-stream CCCD latch
                latch.countDown();
                CountDownLatch cl = sCccdLatch;
                if (cl != null) cl.countDown();
            }

            @Override
            public void onCharacteristicWrite(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
                CountDownLatch wl = sWriteLatch;
                if (wl != null) wl.countDown();
            }

            @Override
            public void onCharacteristicChanged(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic) {
                byte[] raw = characteristic.getValue();
                if (raw == null || raw.length == 0) return;
                if (CHAR_STATE_UUID.equals(characteristic.getUuid())) {
                    dispatchState(new String(raw, StandardCharsets.UTF_8));
                } else if (CHAR_JSON_RX_UUID.equals(characteristic.getUuid())) {
                    onJsonRxChunk(raw);
                }
            }

            @Override
            public void onCharacteristicChanged(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, byte[] value) {
                if (value == null || value.length == 0) return;
                if (CHAR_STATE_UUID.equals(characteristic.getUuid())) {
                    dispatchState(new String(value, StandardCharsets.UTF_8));
                } else if (CHAR_JSON_RX_UUID.equals(characteristic.getUuid())) {
                    onJsonRxChunk(value);
                }
            }

            @Override
            public void onCharacteristicRead(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
                if (status == BluetoothGatt.GATT_SUCCESS && CHAR_STATE_UUID.equals(characteristic.getUuid())) {
                    byte[] raw = characteristic.getValue();
                    if (raw != null && raw.length > 0) {
                        dispatchState(new String(raw, StandardCharsets.UTF_8));
                    }
                }
            }

            @Override
            public void onCharacteristicRead(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, byte[] value, int status) {
                if (status == BluetoothGatt.GATT_SUCCESS && CHAR_STATE_UUID.equals(characteristic.getUuid())
                        && value != null && value.length > 0) {
                    dispatchState(new String(value, StandardCharsets.UTF_8));
                }
            }
        };

        synchronized (LOCK) {
            try {
                sGatt = device.connectGatt(appCtx, false, gattCb, BluetoothDevice.TRANSPORT_LE);
            } catch (Exception e) {
                return false;
            }
        }

        try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
        }
        if (!isConnected()) {
            // Never leak a half-open zombie GATT handle blocking ESP32's single BLE slot!
            disconnect();
            return false;
        }
        // Services & STATE CCCD are done; now safely negotiate MTU 247 (bounded 900 ms, never stalls!)
        negotiateHighMtuLocked();
        return true;
    }

    private static void negotiateHighMtuLocked() {
        if (sNegotiatedMtu >= 200) return;
        BluetoothGatt g;
        synchronized (LOCK) { g = sGatt; }
        if (g == null) return;
        CountDownLatch ml = new CountDownLatch(1);
        sMtuLatch = ml;
        try {
            if (g.requestMtu(247)) {
                ml.await(900, TimeUnit.MILLISECONDS);
            }
        } catch (Exception ignored) {
        } finally {
            sMtuLatch = null;
        }
    }

    private static boolean setNotificationsEnabled(BluetoothGatt gatt, BluetoothGattCharacteristic ch, boolean enable) {
        try {
            gatt.setCharacteristicNotification(ch, enable);
            BluetoothGattDescriptor cccd = ch.getDescriptor(CCCD_UUID);
            if (cccd != null) {
                byte[] val = enable
                        ? BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                        : BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE;
                if (Build.VERSION.SDK_INT >= 33) {
                    return gatt.writeDescriptor(cccd, val) == 0;
                } else {
                    cccd.setValue(val);
                    return gatt.writeDescriptor(cccd);
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private static void onJsonRxChunk(byte[] chunk) {
        synchronized (sJsonRxBytes) {
            for (byte b : chunk) {
                if (b == '\n') {
                    if (sJsonRxBytes.size() > 0) {
                        String line = new String(sJsonRxBytes.toByteArray(), StandardCharsets.UTF_8);
                        sJsonRxBytes.reset();
                        JsonStreamListener jl = sJsonListener;
                        if (jl != null) {
                            try { jl.onJsonMessage(line); } catch (Exception ignored) {}
                        }
                    }
                } else if (b != '\r') {
                    if (sJsonRxBytes.size() < 8192) {
                        sJsonRxBytes.write(b);
                    } else {
                        sJsonRxBytes.reset();
                    }
                }
            }
        }
    }

    /**
     * Subscribes or unsubscribes the full Web HUD JSON stream (CHAR_JSON_RX_UUID).
     * When enabled, ESP32 immediately pushes full config + ~6.5 Hz live telemetry over Pure BLE!
     */
    public static boolean setJsonStreamEnabled(Context ctx, boolean enable, JsonStreamListener listener) {
        synchronized (CMD_LOCK) {
            sJsonListener = enable ? listener : null;
            if (enable) {
                if (!ensureConnected(ctx, 4000)) return false;
                negotiateHighMtuLocked();
            } else {
                if (!isConnected()) return true;
            }
            BluetoothGatt g;
            BluetoothGattCharacteristic rx;
            synchronized (LOCK) {
                g = sGatt;
                rx = sJsonRxChar;
                synchronized (sJsonRxBytes) {
                    sJsonRxBytes.reset();
                }
            }
            if (g == null || rx == null) return false;

            CountDownLatch cccdLatch = new CountDownLatch(1);
            sCccdLatch = cccdLatch;
            boolean ok = setNotificationsEnabled(g, rx, enable);
            if (ok) {
                try {
                    cccdLatch.await(1500, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ignored) {
                }
            }
            sCccdLatch = null;
            if (enable && ok && listener != null) {
                try { listener.onBleConnectionChanged(true); } catch (Exception ignored) {}
            }
            return ok;
        }
    }

    /**
     * Sends a full Web HUD WebSocket JSON command over BLE GATT JSON_TX in ordered 180-byte chunks.
     */
    public static boolean sendJsonMessage(Context ctx, String json) {
        if (json == null || json.isEmpty()) return false;
        synchronized (CMD_LOCK) {
            if (!ensureConnected(ctx, 3500)) return false;
            BluetoothGatt g;
            BluetoothGattCharacteristic tx;
            synchronized (LOCK) {
                g = sGatt;
                tx = sJsonTxChar;
            }
            if (g == null || tx == null) return false;

            byte[] all = (json + "\n").getBytes(StandardCharsets.UTF_8);
            final int maxChunk = Math.max(18, Math.min(180, sNegotiatedMtu - 5));
            for (int off = 0; off < all.length; off += maxChunk) {
                int len = Math.min(maxChunk, all.length - off);
                byte[] part = new byte[len];
                System.arraycopy(all, off, part, 0, len);

                CountDownLatch wl = new CountDownLatch(1);
                sWriteLatch = wl;
                boolean wrote = false;
                synchronized (LOCK) {
                    if (sGatt != null && sJsonTxChar != null) {
                        try {
                            int wt = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
                            if (Build.VERSION.SDK_INT >= 33) {
                                wrote = (sGatt.writeCharacteristic(sJsonTxChar, part, wt) == 0);
                            } else {
                                sJsonTxChar.setWriteType(wt);
                                sJsonTxChar.setValue(part);
                                wrote = sGatt.writeCharacteristic(sJsonTxChar);
                            }
                        } catch (Exception ignored) {
                        }
                    }
                }
                if (!wrote) {
                    sWriteLatch = null;
                    return false;
                }
                try {
                    wl.await(700, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ignored) {
                } finally {
                    sWriteLatch = null;
                }
            }
            return true;
        }
    }

    private static void dispatchState(String json) {
        sLatestStateJson = json;
        // Only treat notifications received AFTER the write started as the command's reply
        CountDownLatch wl = sWriteLatch;
        if (wl == null || wl.getCount() == 0) {
            sFreshReplyJson = json;
            CountDownLatch nl = sNotifyLatch;
            if (nl != null) nl.countDown();
        }
        TelemetryListener l = sListener;
        if (l != null) {
            try { l.onBleStateJson(json); } catch (Exception ignored) {}
        }
    }

    /**
     * Converts HTTP query ("cmd=preset&name=stage") into compact BLE command ("preset=stage")
     * and executes it over GATT, awaiting the ESP32's post-command STATE notification reply.
     */
    public static String sendCommandAndWaitState(Context ctx, String httpQuery, int timeoutMs) {
        synchronized (CMD_LOCK) {
            if (!ensureConnected(ctx, 3500)) return null;

            String bleCmd = normalizeQueryToBleCmd(httpQuery);
            CountDownLatch writeLatch = new CountDownLatch(1);
            CountDownLatch replyLatch = new CountDownLatch(1);
            sFreshReplyJson = null;
            sWriteLatch = writeLatch;
            sNotifyLatch = replyLatch;

            boolean wrote = writeCmdBytes(bleCmd.getBytes(StandardCharsets.UTF_8), false);
            if (!wrote) {
                sWriteLatch = null;
                sNotifyLatch = null;
                return null;
            }

            try {
                writeLatch.await(Math.min(timeoutMs, 900), TimeUnit.MILLISECONDS);
                sWriteLatch = null;
                if (sFreshReplyJson == null) {
                    replyLatch.await(Math.max(400, timeoutMs - 200), TimeUnit.MILLISECONDS);
                }
            } catch (InterruptedException ignored) {
            } finally {
                sWriteLatch = null;
                sNotifyLatch = null;
            }

            if (sFreshReplyJson != null && sFreshReplyJson.contains("\"ok\":true")) {
                return sFreshReplyJson;
            }
            // Fallback: explicit read of STATE characteristic
            synchronized (LOCK) {
                if (sGatt != null && sStateChar != null) {
                    try {
                        sFreshReplyJson = null;
                        sNotifyLatch = new CountDownLatch(1);
                        sGatt.readCharacteristic(sStateChar);
                        sNotifyLatch.await(700, TimeUnit.MILLISECONDS);
                    } catch (Exception ignored) {
                    } finally {
                        sNotifyLatch = null;
                    }
                }
            }
            return (sFreshReplyJson != null) ? sFreshReplyJson : sLatestStateJson;
        }
    }

    public static boolean sendBinaryMusicFrame(byte header, byte value) {
        if (!isConnected()) return false;
        return writeCmdBytes(new byte[]{header, value}, true);
    }

    private static boolean writeCmdBytes(byte[] payload, boolean noResponse) {
        synchronized (LOCK) {
            if (!sReady || sGatt == null || sCmdChar == null) return false;
            try {
                int writeType = noResponse
                        ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                        : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
                if (Build.VERSION.SDK_INT >= 33) {
                    return sGatt.writeCharacteristic(sCmdChar, payload, writeType) == 0;
                } else {
                    sCmdChar.setWriteType(writeType);
                    sCmdChar.setValue(payload);
                    return sGatt.writeCharacteristic(sCmdChar);
                }
            } catch (Exception e) {
                return false;
            }
        }
    }

    private static String normalizeQueryToBleCmd(String q) {
        if (q == null || q.isEmpty()) return "status";
        String cmd = "status";
        String arg = "";
        for (String part : q.split("&")) {
            int eq = part.indexOf('=');
            if (eq <= 0) continue;
            String k = part.substring(0, eq);
            String v = part.substring(eq + 1);
            if ("cmd".equals(k)) cmd = v;
            else if ("val".equals(k) || "name".equals(k) || "index".equals(k)) arg = v;
        }
        return arg.isEmpty() ? cmd : (cmd + "=" + arg);
    }
}
