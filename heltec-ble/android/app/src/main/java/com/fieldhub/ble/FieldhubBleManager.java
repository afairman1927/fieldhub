package com.fieldhub.ble;

import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.zip.CRC32;

/**
 * Central BLE manager for FIELDHUB standalone Heltec V4.3 R2 firmware.
 * Manages a serialized GATT operation queue, 4 characteristics (CMD, CTRL, CONSOLE, DATA),
 * BT-scan auto-reconnect, live telemetry state, and CRC32-verified binary capture downloads.
 */
@SuppressLint("MissingPermission")
public final class FieldhubBleManager {

    public static final UUID SERVICE_UUID = UUID.fromString("7f1d0001-5b7a-4c2e-9a3e-2f6c1d8a4b10");
    public static final UUID CMD_UUID     = UUID.fromString("7f1d0002-5b7a-4c2e-9a3e-2f6c1d8a4b10");
    public static final UUID CTRL_UUID    = UUID.fromString("7f1d0003-5b7a-4c2e-9a3e-2f6c1d8a4b10");
    public static final UUID CONSOLE_UUID = UUID.fromString("7f1d0004-5b7a-4c2e-9a3e-2f6c1d8a4b10");
    public static final UUID DATA_UUID    = UUID.fromString("7f1d0005-5b7a-4c2e-9a3e-2f6c1d8a4b10");
    public static final UUID CCCD_UUID    = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    public enum ConnState { IDLE, SCANNING, CONNECTING, CONNECTED, BT_PAUSED, ERROR }

    public interface Listener {
        default void onConnectionChanged(ConnState state, String detail) {}
        default void onConsoleUpdated(String fullText) {}
        default void onStatusUpdated(FieldhubModels.DeviceStatus status) {}
        default void onNetUpdated(FieldhubModels.ReticulumState net) {}
        default void onFilesUpdated(List<FieldhubModels.CaptureFile> files) {}
        default void onMacrosUpdated(List<FieldhubModels.MacroSlot> macros) {}
        default void onDownloadUpdated(FieldhubModels.DownloadProgress progress) {}
        default void onToast(String message) {}
    }

    private static volatile FieldhubBleManager instance;

    public static FieldhubBleManager get(Context ctx) {
        if (instance == null) {
            synchronized (FieldhubBleManager.class) {
                if (instance == null) {
                    instance = new FieldhubBleManager(ctx.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private final Context appContext;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    private final ArrayDeque<Runnable> gattQueue = new ArrayDeque<>();
    private boolean gattBusy = false;
    private final Runnable gattWatchdog = () -> {
        gattBusy = false;
        drainGattQueue();
    };

    private BluetoothLeScanner scanner;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic cmdChar;
    private boolean scanning = false;
    private boolean wantConnected = false;

    private ConnState connState = ConnState.IDLE;
    private String connDetail = "Idle";
    private long btPauseUntilMs = 0;

    private final StringBuilder consoleBuf = new StringBuilder();
    private final StringBuilder ctrlAccum = new StringBuilder();

    private FieldhubModels.DeviceStatus latestStatus = new FieldhubModels.DeviceStatus();
    private FieldhubModels.ReticulumState latestNet = new FieldhubModels.ReticulumState();
    private List<FieldhubModels.CaptureFile> latestFiles = new ArrayList<>();
    private List<FieldhubModels.MacroSlot> latestMacros = new ArrayList<>();
    private final FieldhubModels.DownloadProgress dlProgress = new FieldhubModels.DownloadProgress();

    // Active binary download buffers
    private ByteArrayOutputStream dlBytes;
    private CRC32 dlCrc;
    private long dlExpectedOffset = 0;

    private FieldhubBleManager(Context appContext) {
        this.appContext = appContext;
    }

    public void addListener(Listener l) {
        listeners.addIfAbsent(l);
        l.onConnectionChanged(connState, connDetail);
        l.onConsoleUpdated(consoleBuf.toString());
        l.onStatusUpdated(latestStatus);
        l.onNetUpdated(latestNet);
        l.onFilesUpdated(latestFiles);
        l.onMacrosUpdated(latestMacros);
        l.onDownloadUpdated(copyDownloadProgress());
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    public ConnState getConnState() { return connState; }
    public FieldhubModels.DeviceStatus getLatestStatus() { return latestStatus; }
    public FieldhubModels.ReticulumState getLatestNet() { return latestNet; }
    public List<FieldhubModels.CaptureFile> getLatestFiles() { return latestFiles; }
    public List<FieldhubModels.MacroSlot> getLatestMacros() { return latestMacros; }
    public String getConsoleText() { return consoleBuf.toString(); }

    public void clearConsole() {
        ui.post(() -> {
            consoleBuf.setLength(0);
            for (Listener l : listeners) l.onConsoleUpdated("");
        });
    }

    public void start() {
        wantConnected = true;
        if (gatt == null && !scanning) startScan();
    }

    public void forceReconnect() {
        wantConnected = true;
        btPauseUntilMs = 0;
        disconnectInternal(false);
        startScan();
    }

    public void stop() {
        wantConnected = false;
        ui.removeCallbacks(rescanRunnable);
        stopScan();
        disconnectInternal(false);
        setConnState(ConnState.IDLE, "Disconnected");
    }

    private final Runnable rescanRunnable = this::startScan;

    private void startScan() {
        if (!wantConnected || scanning || gatt != null) return;
        BluetoothManager bm = appContext.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bm != null ? bm.getAdapter() : null;
        if (adapter == null || !adapter.isEnabled()) {
            setConnState(ConnState.ERROR, "Turn Bluetooth on");
            ui.removeCallbacks(rescanRunnable);
            ui.postDelayed(rescanRunnable, 3000);
            return;
        }
        scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) {
            setConnState(ConnState.ERROR, "BLE scanner unavailable");
            return;
        }
        ScanFilter filter = new ScanFilter.Builder()
                .setServiceUuid(new ParcelUuid(SERVICE_UUID))
                .build();
        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build();
        scanner.startScan(Collections.singletonList(filter), settings, scanCallback);
        scanning = true;
        if (btPauseUntilMs > System.currentTimeMillis()) {
            long rem = Math.max(1, (btPauseUntilMs - System.currentTimeMillis()) / 1000);
            setConnState(ConnState.BT_PAUSED, "BT scan active (~" + rem + "s) · waiting to reconnect");
        } else {
            setConnState(ConnState.SCANNING, "Looking for FIELDHUB...");
        }
    }

    private void stopScan() {
        if (scanning && scanner != null) {
            try { scanner.stopScan(scanCallback); } catch (Exception ignored) {}
        }
        scanning = false;
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            ui.post(() -> {
                if (gatt != null || !wantConnected) return;
                stopScan();
                setConnState(ConnState.CONNECTING, "Connecting to " +
                        (result.getDevice().getName() != null ? result.getDevice().getName() : "FIELDHUB") + "...");
                gatt = result.getDevice().connectGatt(
                        appContext, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
            });
        }

        @Override
        public void onScanFailed(int errorCode) {
            ui.post(() -> {
                scanning = false;
                setConnState(ConnState.ERROR, "BLE scan failed (" + errorCode + ")");
                if (wantConnected) {
                    ui.removeCallbacks(rescanRunnable);
                    ui.postDelayed(rescanRunnable, 3000);
                }
            });
        }
    };

    private void disconnectInternal(boolean scheduleRetry) {
        ui.removeCallbacks(gattWatchdog);
        gattQueue.clear();
        gattBusy = false;
        ctrlAccum.setLength(0);
        if (dlProgress.active) {
            dlProgress.active = false;
            dlProgress.message = "Download interrupted";
            notifyDownload();
        }
        if (gatt != null) {
            try { gatt.close(); } catch (Exception ignored) {}
            gatt = null;
        }
        cmdChar = null;
        if (scheduleRetry && wantConnected) {
            if (btPauseUntilMs > System.currentTimeMillis()) {
                long rem = Math.max(1, (btPauseUntilMs - System.currentTimeMillis()) / 1000);
                setConnState(ConnState.BT_PAUSED, "BT scan running (~" + rem + "s) · auto-reconnecting");
            } else {
                setConnState(ConnState.SCANNING, "Disconnected · retrying...");
            }
            ui.removeCallbacks(rescanRunnable);
            ui.postDelayed(rescanRunnable, 1800);
        }
    }

    /** Send a Marauder CLI command (echoed to console) or an @fh control command. */
    public void sendCliCommand(String command, boolean echoInConsole) {
        String trimmed = command == null ? "" : command.trim();
        if (trimmed.isEmpty()) return;
        if (echoInConsole) appendConsole("> " + trimmed + "\n");
        sendRawLine(trimmed);
    }

    public void sendControl(String fhCmd) {
        if (fhCmd == null || fhCmd.trim().isEmpty()) return;
        String line = fhCmd.trim();
        if (!line.startsWith("@fh ") && !line.startsWith("fh ")) line = "@fh " + line;
        sendRawLine(line);
    }

    private void sendRawLine(String line) {
        ui.post(() -> {
            if (gatt == null || cmdChar == null || connState != ConnState.CONNECTED) {
                notifyToast("Not connected to FIELDHUB");
                return;
            }
            byte[] full = (line + "\n").getBytes(StandardCharsets.UTF_8);
            final int chunkMax = 180;
            for (int off = 0; off < full.length; off += chunkMax) {
                int len = Math.min(chunkMax, full.length - off);
                byte[] slice = new byte[len];
                System.arraycopy(full, off, slice, 0, len);
                enqueueGattOp(() -> writeCmdSlice(slice));
            }
        });
    }

    private void writeCmdSlice(byte[] slice) {
        if (gatt == null || cmdChar == null) {
            finishGattOp();
            return;
        }
        boolean ok;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            int res = gatt.writeCharacteristic(cmdChar, slice, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            ok = (res == BluetoothStatusCodes.SUCCESS);
        } else {
            cmdChar.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            cmdChar.setValue(slice);
            ok = gatt.writeCharacteristic(cmdChar);
        }
        if (!ok) {
            finishGattOp();
        }
    }

    private void enqueueGattOp(Runnable op) {
        gattQueue.addLast(op);
        if (!gattBusy) drainGattQueue();
    }

    private void drainGattQueue() {
        if (gattBusy || gattQueue.isEmpty()) return;
        gattBusy = true;
        ui.removeCallbacks(gattWatchdog);
        ui.postDelayed(gattWatchdog, 2000);
        Runnable next = gattQueue.pollFirst();
        if (next != null) next.run();
    }

    private void finishGattOp() {
        ui.removeCallbacks(gattWatchdog);
        gattBusy = false;
        drainGattQueue();
    }

    private void enableNotify(BluetoothGatt g, BluetoothGattCharacteristic ch) {
        if (ch == null) return;
        enqueueGattOp(() -> {
            g.setCharacteristicNotification(ch, true);
            BluetoothGattDescriptor cccd = ch.getDescriptor(CCCD_UUID);
            if (cccd == null) {
                finishGattOp();
                return;
            }
            boolean ok;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ok = (g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                        == BluetoothStatusCodes.SUCCESS);
            } else {
                cccd.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                ok = g.writeDescriptor(cccd);
            }
            if (!ok) finishGattOp();
        });
    }

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            ui.post(() -> {
                if (g != gatt) {
                    try { g.close(); } catch (Exception ignored) {}
                    return;
                }
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    btPauseUntilMs = 0;
                    g.requestMtu(247);
                } else {
                    disconnectInternal(true);
                }
            });
        }

        @Override
        public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
            ui.post(() -> {
                if (g == gatt) g.discoverServices();
            });
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            ui.post(() -> {
                if (g != gatt) return;
                BluetoothGattService svc = g.getService(SERVICE_UUID);
                if (svc == null) {
                    appendConsole("[APP] FIELDHUB GATT service not found\n");
                    g.disconnect();
                    return;
                }
                cmdChar = svc.getCharacteristic(CMD_UUID);
                BluetoothGattCharacteristic ctrlChar = svc.getCharacteristic(CTRL_UUID);
                BluetoothGattCharacteristic consoleChar = svc.getCharacteristic(CONSOLE_UUID);
                BluetoothGattCharacteristic dataChar = svc.getCharacteristic(DATA_UUID);

                if (cmdChar == null || consoleChar == null) {
                    appendConsole("[APP] Missing required FIELDHUB characteristics\n");
                    g.disconnect();
                    return;
                }

                enableNotify(g, ctrlChar);
                enableNotify(g, consoleChar);
                enableNotify(g, dataChar);
                enqueueGattOp(() -> {
                    setConnState(ConnState.CONNECTED, "Connected");
                    appendConsole("[APP] Connected to FIELDHUB\n");
                    finishGattOp();
                    sendControl("fh status");
                    sendControl("fh net");
                    sendControl("fh files");
                    sendControl("fh macros");
                });
            });
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            ui.post(FieldhubBleManager.this::finishGattOp);
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            ui.post(FieldhubBleManager.this::finishGattOp);
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            handleCharacteristicData(c.getUuid(), value);
        }

        @SuppressWarnings("deprecation")
        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                byte[] v = c.getValue();
                if (v != null) handleCharacteristicData(c.getUuid(), v.clone());
            }
        }
    };

    private void handleCharacteristicData(UUID uuid, byte[] payload) {
        if (payload == null || payload.length == 0) return;
        if (CONSOLE_UUID.equals(uuid)) {
            String text = new String(payload, StandardCharsets.UTF_8);
            appendConsole(text);
        } else if (CTRL_UUID.equals(uuid)) {
            String chunk = new String(payload, StandardCharsets.UTF_8);
            ui.post(() -> processCtrlChunk(chunk));
        } else if (DATA_UUID.equals(uuid)) {
            ui.post(() -> processDataPacket(payload));
        }
    }

    private void processCtrlChunk(String chunk) {
        ctrlAccum.append(chunk);
        int nl;
        while ((nl = ctrlAccum.indexOf("\n")) >= 0) {
            String line = ctrlAccum.substring(0, nl).trim();
            ctrlAccum.delete(0, nl + 1);
            if (!line.isEmpty()) handleCtrlLine(line);
        }
        if (ctrlAccum.length() > 32768) ctrlAccum.setLength(0);
    }

    private void handleCtrlLine(String line) {
        try {
            if (line.startsWith("@FH:STATUS:")) {
                latestStatus = FieldhubModels.DeviceStatus.fromJson(new JSONObject(line.substring(11)));
                for (Listener l : listeners) l.onStatusUpdated(latestStatus);
            } else if (line.startsWith("@FH:NET:")) {
                latestNet = FieldhubModels.ReticulumState.fromJson(new JSONObject(line.substring(8)));
                for (Listener l : listeners) l.onNetUpdated(latestNet);
            } else if (line.startsWith("@FH:FILES:")) {
                JSONArray arr = new JSONArray(line.substring(10));
                List<FieldhubModels.CaptureFile> list = new ArrayList<>();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    FieldhubModels.CaptureFile cf = new FieldhubModels.CaptureFile();
                    cf.path = o.optString("path", "");
                    cf.size = o.optLong("size", 0);
                    list.add(cf);
                }
                latestFiles = list;
                for (Listener l : listeners) l.onFilesUpdated(latestFiles);
            } else if (line.startsWith("@FH:MACROS:")) {
                JSONArray arr = new JSONArray(line.substring(11));
                List<FieldhubModels.MacroSlot> list = new ArrayList<>();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    FieldhubModels.MacroSlot m = new FieldhubModels.MacroSlot();
                    m.index = o.optInt("i", i);
                    m.name = o.optString("name", "");
                    m.cmds = o.optString("cmds", "");
                    list.add(m);
                }
                latestMacros = list;
                for (Listener l : listeners) l.onMacrosUpdated(latestMacros);
            } else if (line.startsWith("@FH:DL_META:")) {
                JSONObject o = new JSONObject(line.substring(12));
                dlBytes = new ByteArrayOutputStream();
                dlCrc = new CRC32();
                dlExpectedOffset = 0;
                dlProgress.active = true;
                dlProgress.path = o.optString("path", "");
                dlProgress.total = o.optLong("size", 0);
                dlProgress.received = 0;
                dlProgress.savedUri = "";
                dlProgress.message = "Downloading " + dlProgress.path + "...";
                notifyDownload();
            } else if (line.startsWith("@FH:DL_DONE:")) {
                JSONObject o = new JSONObject(line.substring(12));
                String expectedCrc = o.optString("crc32", "").toLowerCase(Locale.US);
                String actualCrc = dlCrc != null ? String.format(Locale.US, "%08x", dlCrc.getValue()) : "";
                boolean crcOk = expectedCrc.isEmpty() || expectedCrc.equals(actualCrc);
                dlProgress.active = false;
                if (crcOk && dlBytes != null) {
                    String saved = saveToDownloads(dlProgress.path, dlBytes.toByteArray());
                    dlProgress.savedUri = saved != null ? saved : "";
                    dlProgress.message = saved != null
                            ? "Saved to Downloads/FIELDHUB (" + dlBytes.size() + " B, CRC OK)"
                            : "CRC OK but failed to save file";
                    notifyToast(dlProgress.message);
                } else {
                    dlProgress.message = "CRC mismatch (" + actualCrc + " != " + expectedCrc + ")";
                    notifyToast(dlProgress.message);
                }
                dlBytes = null;
                dlCrc = null;
                notifyDownload();
            } else if (line.startsWith("@FH:EVENT:")) {
                JSONObject o = new JSONObject(line.substring(10));
                if ("bt_pause".equals(o.optString("type"))) {
                    int timeout = o.optInt("timeout", 45);
                    if (timeout > 0) {
                        btPauseUntilMs = System.currentTimeMillis() + timeout * 1000L;
                    }
                    setConnState(ConnState.BT_PAUSED, "BT scan started (" +
                            (timeout > 0 ? (timeout + "s auto-resume") : "hold PRG 5s to resume") + ")");
                }
            } else if (line.startsWith("@FH:ERR:")) {
                JSONObject o = new JSONObject(line.substring(8));
                String msg = o.optString("msg", "Error");
                notifyToast("FIELDHUB: " + msg);
                appendConsole("[ERR] " + msg + "\n");
            } else if (line.startsWith("@FH:ACK:")) {
                JSONObject o = new JSONObject(line.substring(8));
                String msg = o.optString("msg", "");
                if (!msg.isEmpty()) notifyToast(msg);
            }
        } catch (Exception e) {
            appendConsole("[APP] JSON parse error: " + e.getMessage() + "\n");
        }
    }

    private void processDataPacket(byte[] pkt) {
        if (!dlProgress.active || dlBytes == null || dlCrc == null || pkt.length <= 4) return;
        long offset = (pkt[0] & 0xFFL)
                | ((pkt[1] & 0xFFL) << 8)
                | ((pkt[2] & 0xFFL) << 16)
                | ((pkt[3] & 0xFFL) << 24);
        int dataLen = pkt.length - 4;
        if (offset != dlExpectedOffset) {
            // Skip duplicate packet if offset < expected; note gap otherwise
            if (offset < dlExpectedOffset) return;
        }
        dlBytes.write(pkt, 4, dataLen);
        dlCrc.update(pkt, 4, dataLen);
        dlExpectedOffset = offset + dataLen;
        dlProgress.received = dlBytes.size();
        notifyDownload();
    }

    private String saveToDownloads(String remotePath, byte[] data) {
        try {
            String baseName = remotePath;
            int slash = baseName.lastIndexOf('/');
            if (slash >= 0) baseName = baseName.substring(slash + 1);
            if (baseName.isEmpty()) baseName = "capture.bin";

            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, baseName);
            cv.put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream");
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/FIELDHUB");

            ContentResolver cr = appContext.getContentResolver();
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) return null;
            try (OutputStream os = cr.openOutputStream(uri)) {
                if (os == null) return null;
                os.write(data);
            }
            return uri.toString();
        } catch (Exception e) {
            appendConsole("[APP] Save error: " + e.getMessage() + "\n");
            return null;
        }
    }

    private void appendConsole(String text) {
        ui.post(() -> {
            consoleBuf.append(text);
            if (consoleBuf.length() > 36000) {
                consoleBuf.delete(0, consoleBuf.length() - 28000);
            }
            String snap = consoleBuf.toString();
            for (Listener l : listeners) l.onConsoleUpdated(snap);
        });
    }

    private void setConnState(ConnState state, String detail) {
        this.connState = state;
        this.connDetail = detail;
        for (Listener l : listeners) l.onConnectionChanged(state, detail);
    }

    private void notifyDownload() {
        FieldhubModels.DownloadProgress snap = copyDownloadProgress();
        for (Listener l : listeners) l.onDownloadUpdated(snap);
    }

    private FieldhubModels.DownloadProgress copyDownloadProgress() {
        FieldhubModels.DownloadProgress c = new FieldhubModels.DownloadProgress();
        c.active = dlProgress.active;
        c.path = dlProgress.path;
        c.received = dlProgress.received;
        c.total = dlProgress.total;
        c.message = dlProgress.message;
        c.savedUri = dlProgress.savedUri;
        return c;
    }

    private void notifyToast(String msg) {
        for (Listener l : listeners) l.onToast(msg);
    }
}
