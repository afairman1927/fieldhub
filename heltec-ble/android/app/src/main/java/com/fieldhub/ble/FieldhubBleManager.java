package com.fieldhub.ble;

import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.zip.CRC32;

/**
 * Central BLE + Phone-Local Logging manager for FIELDHUB standalone Heltec V4.3 R2.
 * - Manages serialized GATT operations across CMD, CTRL, CONSOLE, and DATA characteristics.
 * - Bidirectional OLED <-> Android UI state synchronization (@FH:UI, @FH:PORTALS, @FH:TARGETS, @FH:OUI).
 * - Keeps network scans and WiGLE 1.4 wardriving logs 100% local on the phone using phone GPS.
 * - Supports chunked base64 BLE uploads into /portals/*.html and /oui_db.csv.
 */
@SuppressLint("MissingPermission")
public final class FieldhubBleManager {

    public static final UUID SERVICE_UUID = UUID.fromString("7f1d0001-5b7a-4c2e-9a3e-2f6c1d8a4b10");
    public static final UUID CMD_UUID     = UUID.fromString("7f1d0002-5b7a-4c2e-9a3e-2f6c1d8a4b10");
    public static final UUID CTRL_UUID    = UUID.fromString("7f1d0003-5b7a-4c2e-9a3e-2f6c1d8a4b10");
    public static final UUID CONSOLE_UUID = UUID.fromString("7f1d0004-5b7a-4c2e-9a3e-2f6c1d8a4b10");
    public static final UUID DATA_UUID    = UUID.fromString("7f1d0005-5b7a-4c2e-9a3e-2f6c1d8a4b10");
    public static final UUID CCCD_UUID    = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    public enum ConnState { IDLE, SCANNING, CONNECTING, CONNECTED, WIFI_BRIDGE, BT_PAUSED, ERROR }

    public interface Listener {
        default void onConnectionChanged(ConnState state, String detail) {}
        default void onConsoleUpdated(String fullText) {}
        default void onStatusUpdated(FieldhubModels.DeviceStatus status) {}
        default void onNetUpdated(FieldhubModels.ReticulumState net) {}
        default void onFilesUpdated(List<FieldhubModels.CaptureFile> files) {}
        default void onMacrosUpdated(List<FieldhubModels.MacroSlot> macros) {}
        default void onDownloadUpdated(FieldhubModels.DownloadProgress progress) {}
        default void onPhoneGpsUpdated(FieldhubModels.PhoneGpsState gps) {}
        default void onLoggingUpdated(FieldhubModels.LoggingState logging) {}
        default void onLocalFilesUpdated(List<FieldhubModels.LocalLogFile> localFiles) {}
        default void onUiSynced(FieldhubModels.UiSyncState uiState) {}
        default void onPortalsUpdated(FieldhubModels.PortalState portals) {}
        default void onTargetsUpdated(FieldhubModels.TargetInventory targets) {}
        default void onScanResultsUpdated(FieldhubModels.ScanResults results) {}
        default void onFoxHuntUpdated(FieldhubModels.FoxHuntState fox) {}
        default void onCanUpdated(FieldhubModels.CanState can) {}
        default void onWatchlistUpdated(FieldhubModels.WatchlistState watchlist) {}
        default void onAlertEvent(FieldhubModels.AlertEvent alert) {}
        default void onBtCountdownTick(int remainingSec) {}
        default void onOuiLookupResult(FieldhubModels.OuiLookupResult result) {}
        default void onFlockHit(String kind, String radio, String mac, String label,
                                int rssi, int hits, int holdSec, boolean muted) {}
        default void onFlockClear() {}
        default void onRemoteWardriveRequested(boolean start) {}
        default void onAuthRequired(String errorMsg) {}
        default void onAuthUnlocked() {}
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

    private final PhoneLocationManager phoneLocation;
    private final LocalCaptureLogger localLogger;
    private final WifiBridgeTransport wifiBridge;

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

    // 4-digit OLED Pairing PIN authentication state + staggered sync scheduler
    private boolean sessionAuthed = false;
    private String sessionPin = "";
    private String sessionBootId = "";
    private String lastSavedScanJsonSig = "";
    private final List<Runnable> pendingSyncTasks = new ArrayList<>();
    private final Runnable authFallbackPing = () -> {
        if (connState == ConnState.CONNECTED && !sessionAuthed) {
            sendRawLine("fh ping");
        }
    };

    private final Runnable btCountdownTicker = new Runnable() {
        @Override
        public void run() {
            if (connState != ConnState.BT_PAUSED) return;
            long remMs = btPauseUntilMs - System.currentTimeMillis();
            if (remMs > 0) {
                int sec = (int) Math.max(1, (remMs + 999) / 1000);
                setConnState(ConnState.BT_PAUSED, "BT scan running (" + sec + "s left) · BLE auto-reconnect");
                for (Listener l : listeners) l.onBtCountdownTick(sec);
                ui.postDelayed(this, 1000);
            } else {
                for (Listener l : listeners) l.onBtCountdownTick(0);
                if (wantConnected && gatt == null && !scanning && !wifiBridge.isActive()) {
                    startScan();
                }
            }
        }
    };

    private final StringBuilder consoleBuf = new StringBuilder();
    private final StringBuilder consoleLineAccum = new StringBuilder();
    private final StringBuilder ctrlAccum = new StringBuilder();

    private FieldhubModels.DeviceStatus latestStatus = new FieldhubModels.DeviceStatus();
    private FieldhubModels.ReticulumState latestNet = new FieldhubModels.ReticulumState();
    private List<FieldhubModels.CaptureFile> latestFiles = new ArrayList<>();
    private List<FieldhubModels.MacroSlot> latestMacros = new ArrayList<>();
    private FieldhubModels.UiSyncState latestUi = new FieldhubModels.UiSyncState();
    private FieldhubModels.PortalState latestPortals = new FieldhubModels.PortalState();
    private FieldhubModels.TargetInventory latestTargets = new FieldhubModels.TargetInventory();
    private FieldhubModels.ScanResults latestScanResults = new FieldhubModels.ScanResults();
    private FieldhubModels.FoxHuntState latestFoxHunt = new FieldhubModels.FoxHuntState();
    private FieldhubModels.CanState latestCan = new FieldhubModels.CanState();
    private FieldhubModels.WatchlistState latestWatchlist = new FieldhubModels.WatchlistState();
    private final FieldhubModels.DownloadProgress dlProgress = new FieldhubModels.DownloadProgress();

    // Phone GPS manual keep-alive flag
    private boolean manualPhoneGps = false;
    private long lastWardriveNotifMs = 0;
    private long lastLogNotifyMs = 0;

    // Heltec temporary packet-capture RAM/flash buffer tracking
    private boolean activePacketCapture = false;
    private boolean pendingAutoPullPcap = false;
    private boolean activeDownloadShouldWipeRemote = false;
    private final Set<String> preCaptureRemotePaths = new HashSet<>();
    private final ArrayDeque<String> autoPullQueue = new ArrayDeque<>();

    // Active binary download buffers
    private ByteArrayOutputStream dlBytes;
    private CRC32 dlCrc;
    private long dlExpectedOffset = 0;

    private FieldhubBleManager(Context appContext) {
        this.appContext = appContext;
        LocalOuiDatabase.get(appContext).preloadAsync();
        this.phoneLocation = new PhoneLocationManager(appContext);
        this.localLogger = new LocalCaptureLogger(appContext);
        this.wifiBridge = new WifiBridgeTransport(appContext, new WifiBridgeTransport.Callback() {
            @Override
            public void onWifiBridgeConnected(String ssid) {
                ui.removeCallbacks(btCountdownTicker);
                cancelPendingSyncTasks();
                sessionAuthed = false;
                setConnState(ConnState.WIFI_BRIDGE, "WiFi BT Bridge: " + ssid + " (verifying PIN...)");
                appendConsole("[APP] Connected via Heltec SoftAP Wi-Fi bridge (" + ssid + ")\n");
                if (!sessionPin.isEmpty()) {
                    wifiBridge.sendLine("fh auth " + sessionPin);
                }
            }

            @Override
            public void onWifiBridgeLine(String line) {
                if (line.startsWith("@FH:")) {
                    handleCtrlLine(line);
                } else {
                    appendConsole(line + "\n");
                    feedConsoleLinesToLogger(line + "\n");
                }
            }

            @Override
            public void onWifiBridgeDisconnected(String reason) {
                cancelPendingSyncTasks();
                sessionAuthed = false;
                appendConsole("[APP] " + reason + " · returning to BLE\n");
                if (wantConnected && gatt == null) {
                    setConnState(ConnState.SCANNING, "Re-linking Heltec BLE...");
                    ui.removeCallbacks(rescanRunnable);
                    ui.postDelayed(rescanRunnable, 1000);
                }
            }
        });

        this.phoneLocation.addListener(gps -> {
            for (Listener l : listeners) l.onPhoneGpsUpdated(gps);
            maybeUpdateWardriveNotification(gps);
        });
    }

    public PhoneLocationManager getPhoneLocation() { return phoneLocation; }
    public LocalCaptureLogger getLocalLogger() { return localLogger; }

    public boolean isLinked() {
        return connState == ConnState.CONNECTED || connState == ConnState.WIFI_BRIDGE;
    }

    public boolean isSessionAuthed() {
        return sessionAuthed;
    }

    public void submitAuthPin(String pin) {
        if (pin == null) return;
        String clean = pin.trim();
        if (clean.length() != 4) return;
        sessionPin = clean;
        sendRawLine("fh auth " + clean);
    }

    private void cancelPendingSyncTasks() {
        ui.removeCallbacks(authFallbackPing);
        for (Runnable r : pendingSyncTasks) {
            ui.removeCallbacks(r);
        }
        pendingSyncTasks.clear();
    }

    private void scheduleStaggeredSync(boolean fullBleSync) {
        cancelPendingSyncTasks();
        List<String> cmds = new ArrayList<>();
        if (fullBleSync) {
            if (localLogger.isPhoneOnlyMode() && !activePacketCapture) {
                cmds.add("RAW:settings -s SavePCAP disable");
            }
            cmds.add("fh status");
            cmds.add("fh net");
            cmds.add("fh ui sync");
            cmds.add("fh portals");
            cmds.add("fh macros");
            cmds.add("fh targets");
            cmds.add("fh results");
            cmds.add("fh watchlist");
            cmds.add("fh can status");
            cmds.add("fh files");
        } else {
            cmds.add("fh status");
            cmds.add("fh ui sync");
            cmds.add("fh results");
        }
        long delayMs = 60L;
        for (final String item : cmds) {
            Runnable task = () -> {
                if (!isLinked() || !sessionAuthed) return;
                if (item.startsWith("RAW:")) {
                    sendRawLine(item.substring(4));
                } else {
                    sendControl(item);
                }
            };
            pendingSyncTasks.add(task);
            ui.postDelayed(task, delayMs);
            delayMs += 150L;
        }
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
        l.onPhoneGpsUpdated(phoneLocation.getSnapshot());
        l.onLoggingUpdated(localLogger.getStateSnapshot());
        l.onLocalFilesUpdated(localLogger.listLocalFiles());
        l.onUiSynced(latestUi);
        l.onPortalsUpdated(latestPortals);
        l.onTargetsUpdated(latestTargets);
        l.onScanResultsUpdated(latestScanResults);
        l.onFoxHuntUpdated(latestFoxHunt);
        l.onCanUpdated(latestCan);
        l.onWatchlistUpdated(latestWatchlist);
        if (isLinked() && !sessionAuthed && sessionPin.isEmpty()) {
            l.onAuthRequired("");
        }
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    public ConnState getConnState() { return connState; }
    public FieldhubModels.DeviceStatus getLatestStatus() { return latestStatus; }
    public FieldhubModels.ReticulumState getLatestNet() { return latestNet; }
    public List<FieldhubModels.CaptureFile> getLatestFiles() { return latestFiles; }
    public List<FieldhubModels.MacroSlot> getLatestMacros() { return latestMacros; }
    public FieldhubModels.UiSyncState getLatestUi() { return latestUi; }
    public FieldhubModels.PortalState getLatestPortals() { return latestPortals; }
    public FieldhubModels.TargetInventory getLatestTargets() { return latestTargets; }
    public FieldhubModels.ScanResults getLatestScanResults() { return latestScanResults; }
    public FieldhubModels.FoxHuntState getLatestFoxHunt() { return latestFoxHunt; }
    public FieldhubModels.CanState getLatestCan() { return latestCan; }
    public FieldhubModels.WatchlistState getLatestWatchlist() { return latestWatchlist; }
    public String getConsoleText() { return consoleBuf.toString(); }

    public void clearConsole() {
        ui.post(() -> {
            consoleBuf.setLength(0);
            for (Listener l : listeners) l.onConsoleUpdated("");
        });
    }

    public void refreshLocalFiles() {
        List<FieldhubModels.LocalLogFile> snap = localLogger.listLocalFiles();
        ui.post(() -> {
            for (Listener l : listeners) l.onLocalFilesUpdated(snap);
        });
    }

    public void sendUiNav(String catId, int subIdx) {
        if (!isLinked() || catId == null || catId.isEmpty()) return;
        if (subIdx >= 0) sendControl("fh ui nav " + catId + " " + subIdx);
        else sendControl("fh ui nav " + catId);
    }

    public void sendUiStep(int delta) {
        if (!isLinked()) return;
        sendControl("fh ui step " + (delta >= 0 ? "1" : "-1"));
    }

    public void sendUiSelect() {
        if (!isLinked()) return;
        sendControl("fh ui select");
    }

    public void sendUiBack() {
        if (!isLinked()) return;
        sendControl("fh ui back");
    }

    public void sendUiToast(String text) {
        if (!isLinked() || text == null || text.trim().isEmpty()) return;
        String clean = text.trim().replace("\n", " ").replace("\r", "");
        if (clean.length() > 21) clean = clean.substring(0, 21);
        sendControl("fh ui toast " + clean);
    }

    /** Stream a local byte buffer to Heltec LittleFS via chunked base64 BLE control commands. */
    public void uploadFileToHeltec(String remotePath, byte[] data) {
        if (connState != ConnState.CONNECTED) {
            notifyToast("Connect to FIELDHUB before uploading");
            return;
        }
        if (data == null || data.length == 0) {
            notifyToast("Selected file is empty");
            return;
        }
        notifyToast("Uploading " + remotePath + " (" + data.length + " B)...");
        sendControl("fh put_begin " + remotePath);
        final int rawChunk = 105; // 105 bytes -> 140 base64 chars -> fits safely in 180-byte BLE write
        for (int off = 0; off < data.length; off += rawChunk) {
            int len = Math.min(rawChunk, data.length - off);
            String b64 = Base64.encodeToString(data, off, len, Base64.NO_WRAP);
            sendControl("fh put_data " + b64);
        }
        sendControl("fh put_end");
    }

    public void setPhoneOnlyMode(boolean enabled) {
        localLogger.setPhoneOnlyMode(enabled);
        if (connState == ConnState.CONNECTED && !activePacketCapture) {
            sendRawLine(enabled ? "settings -s SavePCAP disable" : "settings -s SavePCAP enable");
            sendUiToast(enabled ? "Phone-Only Log ON" : "Heltec Flash Log ON");
        }
        notifyLoggingState();
    }

    public void setAutoPullPcap(boolean enabled) {
        localLogger.setAutoPullPcap(enabled);
        if (connState == ConnState.CONNECTED) {
            sendUiToast(enabled ? "Auto-Pull PCAP ON" : "Auto-Pull PCAP OFF");
        }
        notifyLoggingState();
    }

    public boolean setManualPhoneGps(boolean enabled) {
        manualPhoneGps = enabled;
        if (enabled) {
            boolean ok = phoneLocation.start();
            if (!ok) {
                manualPhoneGps = false;
                String err = phoneLocation.getSnapshot().error;
                if (!err.isEmpty()) notifyToast(err);
            } else if (connState == ConnState.CONNECTED) {
                sendUiToast("Phone GPS ON");
            }
            return ok;
        } else {
            if (!localLogger.isWardriveActive()) {
                phoneLocation.stop();
            }
            if (connState == ConnState.CONNECTED) {
                sendUiToast("Phone GPS OFF");
            }
            return true;
        }
    }

    /**
     * Start phone-GPS wardriving:
     * - Acquires phone GNSS via PhoneLocationManager + location foreground service.
     * - Opens a local WiGLE 1.4 CSV on the phone.
     * - Keeps Heltec SavePCAP disabled (zero Heltec flash writes) and starts `sniffbeacon`
     *   on Heltec so AP beacons stream live with RSSI & channel without filling Heltec RAM.
     */
    public boolean startPhoneWardrive() {
        if (connState != ConnState.CONNECTED) {
            notifyToast("Connect to FIELDHUB first");
            return false;
        }
        if (!phoneLocation.hasLocationPermission()) {
            notifyToast("Grant Location permission for Phone GPS wardriving");
            return false;
        }
        if (!phoneLocation.start()) {
            String err = phoneLocation.getSnapshot().error;
            notifyToast(err.isEmpty() ? "Enable Phone Location / GPS" : err);
            return false;
        }

        String csvName = localLogger.startWardriveSession();
        if (csvName == null) {
            notifyToast("Failed to create local wardrive CSV");
            if (!manualPhoneGps) phoneLocation.stop();
            return false;
        }

        WardriveForegroundService.startOrUpdate(appContext, "Phone GPS active · waiting for APs");

        // Ensure Heltec stays off flash and streams every beacon live over BLE CONSOLE.
        activePacketCapture = false;
        if (localLogger.isPhoneOnlyMode()) {
            sendRawLine("settings -s SavePCAP disable");
        }
        appendConsole("[APP] Phone-GPS Wardrive started -> " + csvName + "\n");
        appendConsole("> sniffbeacon (Phone GPS WiGLE logging)\n");
        sendControl("fh ui wd 1");
        sendRawLine("sniffbeacon");

        notifyLoggingState();
        refreshLocalFiles();

        // Optionally auto-start Non-Root Cell Guard alongside Phone Wardrive when permitted
        try {
            CellSentinelEngine cell = CellSentinelEngine.get(appContext);
            if (cell.isAutoStartWithWardrive() && !cell.isRunning()
                    && cell.isModemAvailable() && cell.hasRequiredPermissions()) {
                cell.start();
                appendConsole("[APP] Cell Guard auto-started with Phone Wardrive\n");
            }
        } catch (Exception ignored) {}
        return true;
    }

    /**
     * Instant MAC/OUI lookup: resolves immediately offline against the bundled 46.5k IEEE OUI DB,
     * and if linked to Heltec also queries fh oui so custom /oui_db.csv + Protected IoT status merge in.
     */
    public FieldhubModels.OuiLookupResult lookupMac(String rawMacOrOui) {
        String q = rawMacOrOui != null ? rawMacOrOui.trim() : "";
        LocalOuiDatabase db = LocalOuiDatabase.get(appContext);
        FieldhubModels.OuiLookupResult local = db.lookup(q);
        // Merge known Protected status from cached Heltec target inventory
        if (local.mac != null && !local.mac.isEmpty()) {
            for (FieldhubModels.ProtectedEntry pe : latestTargets.protectedList) {
                if (local.mac.equalsIgnoreCase(pe.mac)) {
                    local.isProtected = true;
                    break;
                }
            }
        }
        if (isLinked() && sessionAuthed) {
            sendControl("fh oui " + q);
        } else {
            appendConsole(String.format(Locale.US, "[OUI] %s -> %s · %s [%s]%s\n",
                    local.mac, local.vendor, local.model, local.category,
                    local.isProtected ? " [PROTECTED]" : ""));
        }
        for (Listener l : listeners) l.onOuiLookupResult(local);
        return local;
    }

    private void enrichTargetsWithLocalOui(FieldhubModels.TargetInventory inv) {
        if (inv == null) return;
        LocalOuiDatabase db = LocalOuiDatabase.get(appContext);
        enrichDeviceList(inv.aps, db);
        enrichDeviceList(inv.ble, db);
    }

    private static void enrichDeviceList(List<FieldhubModels.TargetDevice> list, LocalOuiDatabase db) {
        if (list == null) return;
        for (FieldhubModels.TargetDevice d : list) {
            if (d == null || d.mac == null || d.mac.isEmpty()) continue;
            boolean unknown = d.vendor == null || d.vendor.isEmpty()
                    || "Unknown".equalsIgnoreCase(d.vendor);
            if (!unknown) continue;
            FieldhubModels.OuiLookupResult local = db.lookup(d.mac);
            if (!"Unassigned IEEE OUI".equals(local.vendor) && !"Invalid MAC/OUI".equals(local.vendor)) {
                d.vendor = local.vendor;
                if (d.model == null || d.model.isEmpty() || d.model.startsWith("OUI ")) {
                    d.model = local.model;
                }
                if (d.category == null || d.category.isEmpty() || "Unknown".equalsIgnoreCase(d.category)) {
                    d.category = local.category;
                }
            }
        }
    }

    /** Stop active phone wardrive, local scan logs, and Heltec scan; auto-pull any temp PCAP. */
    public void stopAllScans() {
        for (Listener l : listeners) l.onFlockClear();
        boolean wasWardrive = localLogger.isWardriveActive();
        String wdSummary = wasWardrive ? localLogger.stopWardriveSession() : "";
        String scanSummary = localLogger.stopScanSession();

        if (wasWardrive) {
            WardriveForegroundService.stop(appContext);
            if (!manualPhoneGps) phoneLocation.stop();
            if (!wdSummary.isEmpty()) {
                appendConsole("[APP] " + wdSummary + "\n");
                notifyToast(wdSummary);
            }
        } else if (!scanSummary.isEmpty()) {
            appendConsole("[APP] " + scanSummary + "\n");
            notifyToast(scanSummary);
        }

        if (isLinked()) {
            if (wasWardrive) sendControl("fh ui wd 0");
            sendControl("fh stop");
            if (connState == ConnState.WIFI_BRIDGE) {
                ui.postDelayed(() -> wifiBridge.disconnect("BT scan stopped"), 220);
            } else if (activePacketCapture) {
                activePacketCapture = false;
                if (localLogger.isPhoneOnlyMode()) {
                    ui.postDelayed(() -> {
                        if (connState == ConnState.CONNECTED) {
                            sendRawLine("settings -s SavePCAP disable");
                        }
                    }, 250);
                }
                if (localLogger.isAutoPullPcap()) {
                    pendingAutoPullPcap = true;
                    appendConsole("[APP] Pulling temporary packet capture from Heltec...\n");
                    ui.postDelayed(() -> {
                        if (connState == ConnState.CONNECTED) {
                            sendControl("fh files");
                        }
                    }, 600);
                }
            }
        } else {
            activePacketCapture = false;
            if (wifiBridge.isActive()) wifiBridge.disconnect("Stopped");
        }

        notifyLoggingState();
        refreshLocalFiles();
    }

    public void start() {
        wantConnected = true;
        if (gatt == null && !scanning && !wifiBridge.isActive()) startScan();
    }

    public void forceReconnect() {
        wantConnected = true;
        btPauseUntilMs = 0;
        ui.removeCallbacks(btCountdownTicker);
        wifiBridge.disconnectSilent();
        disconnectInternal(false);
        startScan();
    }

    public void stop() {
        wantConnected = false;
        sessionPin = "";
        sessionAuthed = false;
        cancelPendingSyncTasks();
        ui.removeCallbacks(rescanRunnable);
        ui.removeCallbacks(btCountdownTicker);
        wifiBridge.disconnectSilent();
        stopScan();
        disconnectInternal(false);
        setConnState(ConnState.IDLE, "Disconnected");
    }

    private final Runnable rescanRunnable = this::startScan;

    private void startScan() {
        if (!wantConnected || scanning || gatt != null || wifiBridge.isActive()) return;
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
            int rem = (int) Math.max(1, (btPauseUntilMs - System.currentTimeMillis() + 999) / 1000);
            setConnState(ConnState.BT_PAUSED, "BT scan running (" + rem + "s left) · BLE auto-reconnect");
            ui.removeCallbacks(btCountdownTicker);
            ui.postDelayed(btCountdownTicker, 1000);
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
                if (gatt != null || !wantConnected || wifiBridge.isActive()) return;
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
                if (wantConnected && !wifiBridge.isActive()) {
                    ui.removeCallbacks(rescanRunnable);
                    ui.postDelayed(rescanRunnable, 3000);
                }
            });
        }
    };

    private void disconnectInternal(boolean scheduleRetry) {
        cancelPendingSyncTasks();
        sessionAuthed = false;
        ui.removeCallbacks(gattWatchdog);
        gattQueue.clear();
        gattBusy = false;
        ctrlAccum.setLength(0);
        consoleLineAccum.setLength(0);
        if (dlProgress.active) {
            dlProgress.active = false;
            dlProgress.message = "Download interrupted";
            activeDownloadShouldWipeRemote = false;
            notifyDownload();
        }
        if (gatt != null) {
            try { gatt.close(); } catch (Exception ignored) {}
            gatt = null;
        }
        cmdChar = null;
        if (wifiBridge.isActive()) {
            // Wi-Fi BT bridge is handling transport right now; don't overwrite state or restart BLE scan yet
            return;
        }
        if (scheduleRetry && wantConnected) {
            if (btPauseUntilMs > System.currentTimeMillis()) {
                int rem = (int) Math.max(1, (btPauseUntilMs - System.currentTimeMillis() + 999) / 1000);
                setConnState(ConnState.BT_PAUSED, "BT scan running (" + rem + "s left) · BLE auto-reconnect");
                ui.removeCallbacks(btCountdownTicker);
                ui.postDelayed(btCountdownTicker, 1000);
            } else {
                setConnState(ConnState.SCANNING, "Disconnected · retrying...");
            }
            ui.removeCallbacks(rescanRunnable);
            ui.postDelayed(rescanRunnable, 1800);
        }
    }

    /** Send a Marauder CLI command (with automatic phone-local logging and temp PCAP handling). */
    public void sendCliCommand(String command, boolean echoInConsole) {
        String trimmed = command == null ? "" : command.trim();
        if (trimmed.isEmpty()) return;

        String low = trimmed.toLowerCase(Locale.US);
        String verb = low.split("\\s+")[0];

        // Route plain "wardrive" to Phone-GPS wardriving (unless user explicitly passed "-b" for BT wardrive).
        if ("wardrive".equals(verb) && !low.contains(" -b")) {
            startPhoneWardrive();
            return;
        }

        if ("stopscan".equals(verb)) {
            stopAllScans();
            return;
        }

        if (isPacketCaptureCommand(verb)) {
            snapshotRemoteFiles();
            activePacketCapture = true;
            if (localLogger.isPhoneOnlyMode()) {
                sendRawLine("settings -s SavePCAP enable");
            }
            localLogger.startScanSession(verb);
            notifyLoggingState();
        } else if (isNetworkScanCommand(verb)) {
            if (localLogger.isPhoneOnlyMode()) {
                sendRawLine("settings -s SavePCAP disable");
            }
            localLogger.startScanSession(verb);
            notifyLoggingState();
        }

        if (echoInConsole) appendConsole("> " + trimmed + "\n");
        sendRawLine(trimmed);
    }

    private static boolean isPacketCaptureCommand(String verb) {
        return "sniffraw".equals(verb)
                || "sniffpmkid".equals(verb)
                || "sniffdeauth".equals(verb)
                || "sniffpwn".equals(verb)
                || "sniffsae".equals(verb);
    }

    private static boolean isNetworkScanCommand(String verb) {
        return "scanall".equals(verb)
                || "sniffbeacon".equals(verb)
                || "sniffprobe".equals(verb)
                || "remoteid".equals(verb)
                || "packetcount".equals(verb)
                || "recon".equals(verb)
                || "sniffpinescan".equals(verb)
                || "sniffmultissid".equals(verb)
                || "mactrack".equals(verb)
                || "csimotion".equals(verb)
                || "foxhunt".equals(verb)
                || "pingscan".equals(verb)
                || "arpscan".equals(verb)
                || "portscan".equals(verb);
    }

    private void snapshotRemoteFiles() {
        preCaptureRemotePaths.clear();
        for (FieldhubModels.CaptureFile cf : latestFiles) {
            preCaptureRemotePaths.add(cf.path);
        }
    }

    public void sendControl(String fhCmd) {
        if (fhCmd == null || fhCmd.trim().isEmpty()) return;
        String line = fhCmd.trim();
        String low = line.toLowerCase(Locale.US);
        if (low.startsWith("fh can start") || low.startsWith("fh can obd")) {
            localLogger.startScanSession("can");
            notifyLoggingState();
        } else if (low.startsWith("fh can stop")) {
            String sum = localLogger.stopScanSession();
            if (!sum.isEmpty()) appendConsole("[APP] " + sum + "\n");
            notifyLoggingState();
            refreshLocalFiles();
        }
        if (!line.startsWith("@fh ") && !line.startsWith("fh ")) line = "@fh " + line;
        sendRawLine(line);
    }

    private void sendRawLine(String line) {
        ui.post(() -> {
            if (connState == ConnState.WIFI_BRIDGE && wifiBridge.isConnected()) {
                wifiBridge.sendLine(line);
                return;
            }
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
                    sessionAuthed = false;
                    setConnState(ConnState.CONNECTED, "Connected · waiting for 4-digit PIN...");
                    appendConsole("[APP] Connected to FIELDHUB — waiting for 4-digit OLED Pairing PIN\n");
                    finishGattOp();
                    ui.removeCallbacks(authFallbackPing);
                    ui.postDelayed(authFallbackPing, 800);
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
            ui.post(() -> feedConsoleLinesToLogger(text));
        } else if (CTRL_UUID.equals(uuid)) {
            String chunk = new String(payload, StandardCharsets.UTF_8);
            ui.post(() -> processCtrlChunk(chunk));
        } else if (DATA_UUID.equals(uuid)) {
            ui.post(() -> processDataPacket(payload));
        }
    }

    private void feedConsoleLinesToLogger(String chunk) {
        consoleLineAccum.append(chunk);
        FieldhubModels.PhoneGpsState gps = phoneLocation.getSnapshot();
        boolean changed = false;
        int nl;
        while ((nl = consoleLineAccum.indexOf("\n")) >= 0) {
            String line = consoleLineAccum.substring(0, nl).replace("\r", "");
            consoleLineAccum.delete(0, nl + 1);
            if (localLogger.onConsoleLine(line, gps)) {
                changed = true;
            }
        }
        if (consoleLineAccum.length() > 4096) consoleLineAccum.setLength(0);

        long now = System.currentTimeMillis();
        if (changed || (localLogger.getStateSnapshot().scanLogActive && (now - lastLogNotifyMs) > 900)) {
            lastLogNotifyMs = now;
            notifyLoggingState();
            maybeUpdateWardriveNotification(gps);
        }
    }

    private void maybeUpdateWardriveNotification(FieldhubModels.PhoneGpsState gps) {
        if (!localLogger.isWardriveActive()) return;
        long now = System.currentTimeMillis();
        if (now - lastWardriveNotifMs < 2000) return;
        lastWardriveNotifMs = now;
        FieldhubModels.LoggingState ls = localLogger.getStateSnapshot();
        String gpsPart = gps.hasFix
                ? String.format(Locale.US, "GPS ±%.0fm (%d sat)", gps.accuracy, gps.satsUsed)
                : "GPS acquiring...";
        WardriveForegroundService.startOrUpdate(
                appContext,
                ls.wardriveLoggedAps + " APs logged · " + gpsPart);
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
            if (line.startsWith("@FH:AUTH_REQ:")) {
                JSONObject o = new JSONObject(line.substring(13));
                String boot = o.optString("boot", "");
                String msg = o.optString("msg", "");
                ui.removeCallbacks(authFallbackPing);
                sessionAuthed = false;
                if (!boot.isEmpty() && !boot.equals(sessionBootId)) {
                    sessionBootId = boot;
                    sessionPin = "";
                }
                if (!sessionPin.isEmpty()) {
                    // Same Heltec boot session (e.g. BLE <-> SoftAP Wi-Fi bridge handoff) -> auto-auth silently
                    sendRawLine("fh auth " + sessionPin);
                } else {
                    setConnState(connState, "PIN required (see Heltec OLED)");
                    for (Listener l : listeners) l.onAuthRequired(msg);
                }
            } else if (line.startsWith("@FH:AUTH_OK:")) {
                JSONObject o = new JSONObject(line.substring(12));
                String boot = o.optString("boot", "");
                if (!boot.isEmpty()) sessionBootId = boot;
                ui.removeCallbacks(authFallbackPing);
                boolean wasAuthed = sessionAuthed;
                sessionAuthed = true;
                if (connState == ConnState.WIFI_BRIDGE) {
                    setConnState(ConnState.WIFI_BRIDGE, "WiFi BT Bridge: " + wifiBridge.getSsid() + " (live)");
                } else if (connState == ConnState.CONNECTED) {
                    setConnState(ConnState.CONNECTED, "Connected (PIN unlocked)");
                }
                if (!wasAuthed) {
                    appendConsole("[APP] Pairing PIN verified — syncing telemetry\n");
                    for (Listener l : listeners) l.onAuthUnlocked();
                    scheduleStaggeredSync(connState == ConnState.CONNECTED);
                }
            } else if (line.startsWith("@FH:AUTH_ERR:")) {
                JSONObject o = new JSONObject(line.substring(13));
                String msg = o.optString("msg", "Invalid PIN");
                sessionAuthed = false;
                sessionPin = "";
                appendConsole("[APP] Pairing PIN rejected: " + msg + "\n");
                setConnState(connState, "PIN required: " + msg);
                for (Listener l : listeners) l.onAuthRequired(msg);
            } else if (line.startsWith("@FH:STATUS:")) {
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

                if (pendingAutoPullPcap) {
                    pendingAutoPullPcap = false;
                    enqueueNewPcapsForAutoPull(list);
                }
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
                dlProgress.message = "Pulling " + dlProgress.path + "...";
                notifyDownload();
            } else if (line.startsWith("@FH:DL_DONE:")) {
                JSONObject o = new JSONObject(line.substring(12));
                String remotePath = dlProgress.path;
                String expectedCrc = o.optString("crc32", "").toLowerCase(Locale.US);
                String actualCrc = dlCrc != null ? String.format(Locale.US, "%08x", dlCrc.getValue()) : "";
                boolean crcOk = expectedCrc.isEmpty() || expectedCrc.equals(actualCrc);
                dlProgress.active = false;
                boolean wipeRemote = activeDownloadShouldWipeRemote;
                activeDownloadShouldWipeRemote = false;

                if (crcOk && dlBytes != null) {
                    byte[] raw = dlBytes.toByteArray();
                    File localSaved = localLogger.savePulledCapture(remotePath, raw);
                    String exported = localSaved != null
                            ? localLogger.exportToDownloads(localSaved, "application/octet-stream")
                            : null;
                    dlProgress.savedUri = exported != null ? exported : "";
                    dlProgress.message = localSaved != null
                            ? "Saved locally: " + localSaved.getName() + " (" + raw.length + " B, CRC OK)"
                            : "CRC OK but failed to save file";
                    notifyToast(dlProgress.message);
                    refreshLocalFiles();

                    if (wipeRemote && localSaved != null && !remotePath.isEmpty()) {
                        sendControl("fh rm " + remotePath);
                        appendConsole("[APP] Pulled " + localSaved.getName() + " & cleared Heltec temp file\n");
                    }
                } else {
                    dlProgress.message = "CRC mismatch (" + actualCrc + " != " + expectedCrc + ")";
                    notifyToast(dlProgress.message);
                }
                dlBytes = null;
                dlCrc = null;
                notifyDownload();
                pumpAutoPullQueue();
            } else if (line.startsWith("@FH:UI:")) {
                latestUi = FieldhubModels.UiSyncState.fromJson(new JSONObject(line.substring(7)));
                for (Listener l : listeners) l.onUiSynced(latestUi);
            } else if (line.startsWith("@FH:PORTALS:")) {
                latestPortals = FieldhubModels.PortalState.fromJson(new JSONObject(line.substring(12)));
                for (Listener l : listeners) l.onPortalsUpdated(latestPortals);
            } else if (line.startsWith("@FH:TARGETS:")) {
                latestTargets = FieldhubModels.TargetInventory.fromJson(new JSONObject(line.substring(12)));
                enrichTargetsWithLocalOui(latestTargets);
                for (Listener l : listeners) l.onTargetsUpdated(latestTargets);
            } else if (line.startsWith("@FH:SCAN_RESULTS:")) {
                String rawJson = line.substring(17);
                latestScanResults = FieldhubModels.ScanResults.fromJson(new JSONObject(rawJson));
                for (Listener l : listeners) l.onScanResultsUpdated(latestScanResults);
                int totalItems = latestScanResults.aps.size()
                        + latestScanResults.stas.size()
                        + latestScanResults.ble.size()
                        + latestScanResults.ips.size();
                if (totalItems > 0 && !rawJson.equals(lastSavedScanJsonSig)) {
                    lastSavedScanJsonSig = rawJson;
                    File saved = localLogger.saveScanResultsJson(rawJson);
                    if (saved != null) {
                        appendConsole("[APP] Saved last-10 scan JSON -> " + saved.getName()
                                + " (" + totalItems + " targets)\n");
                        refreshLocalFiles();
                    }
                }
            } else if (line.startsWith("@FH:FOXHUNT:")) {
                latestFoxHunt = FieldhubModels.FoxHuntState.fromJson(new JSONObject(line.substring(12)));
                for (Listener l : listeners) l.onFoxHuntUpdated(latestFoxHunt);
            } else if (line.startsWith("@FH:CAN:")) {
                latestCan = FieldhubModels.CanState.fromJson(new JSONObject(line.substring(8)));
                for (Listener l : listeners) l.onCanUpdated(latestCan);
            } else if (line.startsWith("@FH:WATCHLIST:")) {
                latestWatchlist = FieldhubModels.WatchlistState.fromJson(new JSONObject(line.substring(14)));
                for (Listener l : listeners) l.onWatchlistUpdated(latestWatchlist);
            } else if (line.startsWith("@FH:OUI:")) {
                FieldhubModels.OuiLookupResult res =
                        FieldhubModels.OuiLookupResult.fromJson(new JSONObject(line.substring(8)));
                res = LocalOuiDatabase.get(appContext).enrich(res);
                appendConsole(String.format(Locale.US, "[OUI] %s -> %s · %s [%s]%s\n",
                        res.mac, res.vendor, res.model, res.category,
                        res.isProtected ? " [PROTECTED]" : ""));
                for (Listener l : listeners) l.onOuiLookupResult(res);
            } else if (line.startsWith("@FH:EVENT:")) {
                JSONObject o = new JSONObject(line.substring(10));
                String evType = o.optString("type", "");
                if ("flock_hit".equals(evType)) {
                    String kind = o.optString("kind", "FLOCK CAM");
                    String radio = o.optString("radio", "RF");
                    String mac = o.optString("mac", "");
                    String label = o.optString("label", "");
                    int rssi = o.optInt("rssi", -70);
                    int hits = o.optInt("hits", 1);
                    int holdSec = o.optInt("holdSec", 10);
                    boolean muted = o.optBoolean("muted", false);
                    for (Listener l : listeners) {
                        l.onFlockHit(kind, radio, mac, label, rssi, hits, holdSec, muted);
                    }
                } else if ("flock_clear".equals(evType)) {
                    for (Listener l : listeners) l.onFlockClear();
                } else if ("bt_pause".equals(evType)) {
                    int timeout = o.optInt("timeout", 60);
                    if (timeout > 0) {
                        btPauseUntilMs = System.currentTimeMillis() + timeout * 1000L;
                    }
                    setConnState(ConnState.BT_PAUSED, "BT scan running (" +
                            (timeout > 0 ? (timeout + "s left) · BLE auto-reconnect") : "hold PRG 5s to resume)"));
                    if (timeout > 0) {
                        for (Listener l : listeners) l.onBtCountdownTick(timeout);
                        ui.removeCallbacks(btCountdownTicker);
                        ui.postDelayed(btCountdownTicker, 1000);
                    }
                } else if ("wifi_bridge".equals(evType)) {
                    String ssid = o.optString("ssid", "");
                    String pass = o.optString("pass", "");
                    String ip = o.optString("ip", "192.168.4.1");
                    int port = o.optInt("port", 7337);
                    appendConsole("[APP] Long/untimed BT scan -> joining Heltec SoftAP " + ssid + "...\n");
                    setConnState(ConnState.CONNECTING, "Joining Wi-Fi BT Bridge (" + ssid + ")...");
                    wifiBridge.connect(ssid, pass, ip, port);
                } else if ("wifi_bridge_end".equals(evType)) {
                    wifiBridge.disconnect("Heltec returning to BLE");
                } else if ("auth_4of4".equals(evType)) {
                    String ssid = o.optString("ssid", "AP");
                    String bssid = o.optString("bssid", "");
                    int total = o.optInt("total", 1);
                    FieldhubModels.AlertEvent ae = new FieldhubModels.AlertEvent();
                    ae.type = "auth_4of4";
                    ae.title = "4/4 AUTH CAPTURED! (#" + total + ")";
                    ae.detail = ssid + (bssid.isEmpty() ? "" : (" · " + bssid));
                    for (Listener l : listeners) l.onAlertEvent(ae);
                } else if ("watch_hit".equals(evType)) {
                    String cat = o.optString("cat", "WATCH");
                    String key = o.optString("key", "");
                    String detail = o.optString("detail", "");
                    FieldhubModels.AlertEvent ae = new FieldhubModels.AlertEvent();
                    ae.type = "watch_hit";
                    ae.title = "[" + cat + "] " + key;
                    ae.detail = detail;
                    for (Listener l : listeners) l.onAlertEvent(ae);
                } else if ("low_bat".equals(evType)) {
                    int pct = o.optInt("pct", 0);
                    int mv = o.optInt("mv", 0);
                    FieldhubModels.AlertEvent ae = new FieldhubModels.AlertEvent();
                    ae.type = "low_bat";
                    ae.title = "LOW BATTERY SAFE FLUSH (" + pct + "%)";
                    ae.detail = String.format(Locale.US, "%.2fV — Active captures flushed safely", mv / 1000.0);
                    for (Listener l : listeners) l.onAlertEvent(ae);
                } else if ("wd_start".equals(evType)) {
                    for (Listener l : listeners) l.onRemoteWardriveRequested(true);
                } else if ("wd_stop".equals(evType)) {
                    for (Listener l : listeners) l.onRemoteWardriveRequested(false);
                }
            } else if (line.startsWith("@FH:ERR:")) {
                JSONObject o = new JSONObject(line.substring(8));
                String msg = o.optString("msg", "Error");
                notifyToast("FIELDHUB: " + msg);
                appendConsole("[ERR] " + msg + "\n");
            } else if (line.startsWith("@FH:ACK:")) {
                JSONObject o = new JSONObject(line.substring(8));
                String cmd = o.optString("cmd", "");
                String msg = o.optString("msg", "");
                if ("put_end".equals(cmd)) {
                    String saved = o.optString("path", "");
                    long sz = o.optLong("size", 0);
                    notifyToast("Uploaded " + saved + " (" + sz + " B)");
                } else if (!msg.isEmpty()) {
                    notifyToast(msg);
                }
            }
        } catch (Exception e) {
            appendConsole("[APP] JSON parse error: " + e.getMessage() + "\n");
        }
    }

    private void enqueueNewPcapsForAutoPull(List<FieldhubModels.CaptureFile> files) {
        autoPullQueue.clear();
        for (FieldhubModels.CaptureFile cf : files) {
            String low = cf.path.toLowerCase(Locale.US);
            if ((low.endsWith(".pcap") || low.endsWith(".log"))
                    && !preCaptureRemotePaths.contains(cf.path)
                    && cf.size > 0) {
                autoPullQueue.addLast(cf.path);
            }
        }
        if (autoPullQueue.isEmpty()) {
            appendConsole("[APP] No temporary PCAP file created on Heltec.\n");
        } else {
            pumpAutoPullQueue();
        }
    }

    private void pumpAutoPullQueue() {
        if (dlProgress.active || autoPullQueue.isEmpty() || connState != ConnState.CONNECTED) return;
        String nextPath = autoPullQueue.pollFirst();
        if (nextPath != null) {
            activeDownloadShouldWipeRemote = localLogger.isPhoneOnlyMode();
            sendControl("fh dl " + nextPath);
        }
    }

    private void processDataPacket(byte[] pkt) {
        if (!dlProgress.active || dlBytes == null || dlCrc == null || pkt.length <= 4) return;
        long offset = (pkt[0] & 0xFFL)
                | ((pkt[1] & 0xFFL) << 8)
                | ((pkt[2] & 0xFFL) << 16)
                | ((pkt[3] & 0xFFL) << 24);
        int dataLen = pkt.length - 4;
        if (offset < dlExpectedOffset) return;
        dlBytes.write(pkt, 4, dataLen);
        dlCrc.update(pkt, 4, dataLen);
        dlExpectedOffset = offset + dataLen;
        dlProgress.received = dlBytes.size();
        notifyDownload();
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

    private void notifyLoggingState() {
        FieldhubModels.LoggingState snap = localLogger.getStateSnapshot();
        ui.post(() -> {
            for (Listener l : listeners) l.onLoggingUpdated(snap);
        });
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
