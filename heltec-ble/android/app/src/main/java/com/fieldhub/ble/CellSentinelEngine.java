package com.fieldhub.ble;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.telephony.CellIdentityGsm;
import android.telephony.CellIdentityLte;
import android.telephony.CellIdentityNr;
import android.telephony.CellIdentityWcdma;
import android.telephony.CellInfo;
import android.telephony.CellInfoGsm;
import android.telephony.CellInfoLte;
import android.telephony.CellInfoNr;
import android.telephony.CellInfoWcdma;
import android.telephony.CellSignalStrengthGsm;
import android.telephony.CellSignalStrengthLte;
import android.telephony.CellSignalStrengthNr;
import android.telephony.CellSignalStrengthWcdma;
import android.telephony.ServiceState;
import android.telephony.TelephonyCallback;
import android.telephony.TelephonyDisplayInfo;
import android.telephony.TelephonyManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Non-Root Android Cell-Site Simulator / IMSI-Catcher Heuristic Anomaly Detector ("Cell Guard").
 *
 * Uses official Android 12-15 (API 31-35) TelephonyManager APIs passively (zero extra hardware,
 * zero root required) to observe serving + neighbor cells across 5G NR, 4G LTE, 3G WCDMA, and
 * 2G GSM, evaluate multi-factor anomaly heuristics against a persistent local tower baseline
 * (and optional offline OpenCelliD / BeaconDB CSV), fire background alerts & notifications,
 * and log GPS-tagged WiGLE-compatible CSV sessions for the FIELDHUB Map Atlas.
 */
public final class CellSentinelEngine {

    public interface Listener {
        void onCellGuardUpdated(Snapshot snapshot);
    }

    public static final class CellSample {
        public String rat = "UNKNOWN";       // "5G NR", "4G LTE", "3G WCDMA", "2G GSM"
        public String ratShort = "UNK";      // "NR", "LTE", "WCDMA", "GSM"
        public String mcc = "";
        public String mnc = "";
        public int tacOrLac = -1;
        public long cellId = -1;
        public int pciOrPsc = -1;
        public int arfcn = -1;
        public int dbm = -120;
        public int rsrq = Integer.MIN_VALUE;
        public int sinr = Integer.MIN_VALUE;
        public int timingAdvance = Integer.MIN_VALUE;
        public boolean registered = false;
        public String operatorName = "";
        public long timestampMs = 0L;

        public String towerKey() {
            return mcc + "-" + mnc + "-" + ratShort + "-" + tacOrLac + "-" + cellId;
        }

        public String openCellKey() {
            return mcc + ":" + mnc + ":" + tacOrLac + ":" + cellId;
        }

        public CellSample copy() {
            CellSample c = new CellSample();
            c.rat = rat;
            c.ratShort = ratShort;
            c.mcc = mcc;
            c.mnc = mnc;
            c.tacOrLac = tacOrLac;
            c.cellId = cellId;
            c.pciOrPsc = pciOrPsc;
            c.arfcn = arfcn;
            c.dbm = dbm;
            c.rsrq = rsrq;
            c.sinr = sinr;
            c.timingAdvance = timingAdvance;
            c.registered = registered;
            c.operatorName = operatorName;
            c.timestampMs = timestampMs;
            return c;
        }
    }

    public static final class RuleHit {
        public final String id;
        public final String label;
        public final int maxPoints;
        public final int points;
        public final boolean triggered;
        public final String detail;

        public RuleHit(String id, String label, int maxPoints, int points, boolean triggered, String detail) {
            this.id = id;
            this.label = label;
            this.maxPoints = maxPoints;
            this.points = points;
            this.triggered = triggered;
            this.detail = detail;
        }
    }

    public static final class AnomalyEvent {
        public long timestampMs;
        public int score;
        public String level = "ELEVATED";
        public String rat = "";
        public String towerKey = "";
        public int dbm = -120;
        public int neighbors = 0;
        public String summary = "";
        public boolean hasGps = false;
        public double lat = 0.0;
        public double lon = 0.0;
    }

    public static final class BaselineTower {
        public String key = "";
        public String rat = "";
        public String mcc = "";
        public String mnc = "";
        public int tac = -1;
        public long cellId = -1;
        public long firstSeenMs = 0L;
        public long lastSeenMs = 0L;
        public int seenCount = 0;
        public boolean trusted = false;
        public int bestDbm = -140;
        public int maxNeighbors = 0;
        public boolean hasGps = false;
        public double lat = 0.0;
        public double lon = 0.0;
        public int lastScore = 0;
        public String lastReason = "";
    }

    public static final class Snapshot {
        public boolean running = false;
        public boolean modemAvailable = true;
        public String permMissing = "";
        public boolean muted = false;
        public boolean autoStartWithWardrive = true;
        public boolean relayToOled = true;
        public boolean batteryUnrestricted = false;
        public String allow2gStatus = "Check in Android Mobile Settings";

        public int threatScore = 0;
        public String threatLevel = "IDLE"; // IDLE, CLEAR, ELEVATED, CRITICAL
        public String statusSummary = "Cell Guard standby";
        public String simOperator = "";
        public String simCarrier = "";
        public String netOperator = "";
        public String netCarrier = "";
        public boolean roaming = false;
        public String voiceRat = "--";
        public String dataRat = "--";

        @Nullable public CellSample serving = null;
        public final List<CellSample> neighbors = new ArrayList<>();
        public final List<RuleHit> rules = new ArrayList<>();
        public final List<AnomalyEvent> recentAnomalies = new ArrayList<>();

        public int baselineCount = 0;
        public int trustedCount = 0;
        public int openCellIdCount = 0;
        public boolean servingTrusted = false;
        public String activeCsvName = "";
        public int loggedRows = 0;

        public boolean alertActive = false;
        public boolean flashInverted = false;
        public int alertHoldRemSec = 0;
        public String alertHeadline = "";
        public String alertDetail = "";
    }

    private static final String PREFS = "fieldhub_cell_sentinel";
    private static final String KEY_AUTO_WD = "auto_with_wardrive";
    private static final String KEY_MUTED = "alert_muted";
    private static final String KEY_RELAY_OLED = "relay_oled";
    private static final String DB_FILE_NAME = "cell_sentinel_db.json";
    private static final String OPENCELLID_FILE_NAME = "cell_sentinel_opencellid.idx";

    private static final long POLL_INTERVAL_MS = 4000L;
    private static final long ALERT_HOLD_MS = 12_000L;
    private static final long FLIPFLOP_WINDOW_MS = 20_000L;
    private static final int MAX_BASELINE_TOWERS = 2500;
    private static final int MAX_ANOMALY_HISTORY = 120;

    private static volatile CellSentinelEngine instance;

    private final Context appContext;
    private final SharedPreferences prefs;
    private final TelephonyManager telephonyManager;
    private final LocationManager locationManager;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    private final SimpleDateFormat fileTsFmt = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);
    private final SimpleDateFormat utcIsoFmt;

    private final Map<String, BaselineTower> baseline = new LinkedHashMap<>();
    private final Set<String> openCellIdIndex = new HashSet<>();
    private final List<AnomalyEvent> anomalyHistory = new ArrayList<>();
    private final ArrayDeque<Long> recentSwitchTimes = new ArrayDeque<>();

    private TelephonyCallback activeCallback;
    private boolean running = false;
    private boolean modemAvailable = true;
    private String permMissing = "";
    private boolean muted = false;
    private boolean autoStartWithWardrive = true;
    private boolean relayToOled = true;

    private String simOperator = "";
    private String simCarrier = "";
    private String netOperator = "";
    private String netCarrier = "";
    private boolean roaming = false;
    private String voiceRat = "--";
    private String dataRat = "--";
    private int displayOverrideNetType = TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NONE;

    @Nullable private CellSample currentServing = null;
    private List<CellSample> currentNeighbors = new ArrayList<>();
    private List<RuleHit> currentRules = new ArrayList<>();
    private int currentScore = 0;
    private String currentLevel = "IDLE";
    private String currentSummary = "Cell Guard standby";

    // Tracking previous state for transition heuristics
    private String prevTowerKey = "";
    private String prevMccMnc = "";
    private int prevTac = -1;
    private long prevTacChangeRefMs = 0L;
    private double prevLat = 0.0;
    private double prevLon = 0.0;
    private boolean prevHasGps = false;
    private long lastStrong4g5gMs = 0L;
    private int recentMaxNeighbors = 0;

    // CSV logging state
    private File activeCsvFile = null;
    private BufferedWriter activeCsvWriter = null;
    private int loggedRows = 0;
    private String lastLoggedKey = "";
    private long lastLoggedMs = 0L;
    private long lastDbSaveMs = 0L;

    // Active alert banner / audio / haptic / OLED toast relay state
    private ToneGenerator toneGenerator;
    private boolean alertActive = false;
    private boolean flashInverted = false;
    private long lastCriticalAtMs = 0L;
    private long lastRadarPulseMs = 0L;
    private long lastNotifAtMs = 0L;
    private long lastOledRelayMs = 0L;
    private String alertHeadline = "";
    private String alertDetail = "";

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            requestFreshCellInfo();
            ui.postDelayed(this, POLL_INTERVAL_MS);
        }
    };

    private final Runnable alertTickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!alertActive) return;
            long now = System.currentTimeMillis();
            long elapsed = now - lastCriticalAtMs;
            if (elapsed >= ALERT_HOLD_MS) {
                clearAlert();
                return;
            }
            flashInverted = !flashInverted;
            if (!muted && (now - lastRadarPulseMs >= 1300L)) {
                lastRadarPulseMs = now;
                fireRadarAndHaptics();
            }
            notifyListeners();
            ui.postDelayed(this, 320L);
        }
    };

    public static CellSentinelEngine get(Context ctx) {
        if (instance == null) {
            synchronized (CellSentinelEngine.class) {
                if (instance == null) {
                    instance = new CellSentinelEngine(ctx.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private CellSentinelEngine(Context ctx) {
        this.appContext = ctx;
        this.prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.telephonyManager = (TelephonyManager) ctx.getSystemService(Context.TELEPHONY_SERVICE);
        this.locationManager = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        this.modemAvailable = telephonyManager != null
                && ctx.getPackageManager().hasSystemFeature(PackageManager.FEATURE_TELEPHONY);
        this.autoStartWithWardrive = prefs.getBoolean(KEY_AUTO_WD, true);
        this.muted = prefs.getBoolean(KEY_MUTED, false);
        this.relayToOled = prefs.getBoolean(KEY_RELAY_OLED, true);

        utcIsoFmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
        utcIsoFmt.setTimeZone(TimeZone.getTimeZone("UTC"));

        bg.execute(this::loadPersistedDatabases);
    }

    public void addListener(Listener l) {
        listeners.addIfAbsent(l);
        l.onCellGuardUpdated(getSnapshot());
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    public boolean isRunning() {
        return running;
    }

    public boolean isMuted() {
        return muted;
    }

    public boolean isAutoStartWithWardrive() {
        return autoStartWithWardrive;
    }

    public void setAutoStartWithWardrive(boolean enabled) {
        autoStartWithWardrive = enabled;
        prefs.edit().putBoolean(KEY_AUTO_WD, enabled).apply();
        notifyListeners();
    }

    public boolean isRelayToOled() {
        return relayToOled;
    }

    public void setRelayToOled(boolean enabled) {
        relayToOled = enabled;
        prefs.edit().putBoolean(KEY_RELAY_OLED, enabled).apply();
        notifyListeners();
    }

    public void setMuted(boolean m) {
        this.muted = m;
        prefs.edit().putBoolean(KEY_MUTED, m).apply();
        if (m) {
            stopToneAndVibe();
        } else if (alertActive) {
            lastRadarPulseMs = 0L;
        }
        notifyListeners();
    }

    public boolean hasRequiredPermissions() {
        boolean loc = ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        boolean phone = ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_PHONE_STATE)
                == PackageManager.PERMISSION_GRANTED;
        return loc && phone;
    }

    public boolean isModemAvailable() {
        return modemAvailable;
    }

    @SuppressLint("MissingPermission")
    public synchronized boolean start() {
        if (running) return true;
        if (!modemAvailable || telephonyManager == null) {
            permMissing = "No cellular modem detected on this device";
            currentLevel = "IDLE";
            currentSummary = permMissing;
            notifyListeners();
            return false;
        }
        if (!hasRequiredPermissions()) {
            permMissing = "Grant Fine Location + Phone State permissions";
            currentLevel = "IDLE";
            currentSummary = permMissing;
            notifyListeners();
            return false;
        }

        permMissing = "";
        running = true;
        currentLevel = "CLEAR";
        currentSummary = "Scanning cellular radio...";
        recentSwitchTimes.clear();

        readOperatorMetadata();
        openSessionCsv();

        try {
            activeCallback = new CellGuardTelephonyCallback();
            telephonyManager.registerTelephonyCallback(bg, activeCallback);
        } catch (Exception ignored) {}

        startLightweightBgLocation();
        WardriveForegroundService.updateCellGuard(appContext, true, "Scanning cellular radio...");

        ui.removeCallbacks(pollRunnable);
        ui.post(pollRunnable);
        notifyListeners();
        return true;
    }

    public synchronized void stop() {
        if (!running) return;
        running = false;
        ui.removeCallbacks(pollRunnable);
        stopLightweightBgLocation();

        if (telephonyManager != null && activeCallback != null) {
            try {
                telephonyManager.unregisterTelephonyCallback(activeCallback);
            } catch (Exception ignored) {}
            activeCallback = null;
        }

        clearAlert();
        closeSessionCsv(true);
        bg.execute(this::saveBaselineDb);

        currentLevel = "IDLE";
        currentScore = 0;
        currentSummary = "Cell Guard stopped";

        WardriveForegroundService.updateCellGuard(appContext, false, "");
        WardriveForegroundService.cancelCellAlert(appContext);
        notifyListeners();
    }

    public void trustCurrentTower() {
        CellSample s = currentServing;
        if (s == null) return;
        String key = s.towerKey();
        synchronized (baseline) {
            BaselineTower bt = baseline.get(key);
            if (bt == null) {
                bt = createBaselineFromSample(s);
                baseline.put(key, bt);
            }
            bt.trusted = true;
            bt.lastScore = 0;
            bt.lastReason = "Trusted by user";
        }
        clearAlert();
        WardriveForegroundService.cancelCellAlert(appContext);
        bg.execute(this::saveBaselineDb);
        // Re-evaluate immediately so score drops to 0
        if (currentServing != null) {
            processCellList(buildCurrentCellListSynthetic());
        } else {
            notifyListeners();
        }
    }

    public void untrustAllTowers() {
        synchronized (baseline) {
            for (BaselineTower bt : baseline.values()) bt.trusted = false;
        }
        bg.execute(this::saveBaselineDb);
        notifyListeners();
    }

    public void clearBaseline() {
        synchronized (baseline) {
            baseline.clear();
        }
        synchronized (anomalyHistory) {
            anomalyHistory.clear();
        }
        bg.execute(this::saveBaselineDb);
        notifyListeners();
    }

    /** Export current baseline + observed cells into a WiGLE CSV in Captures & Downloads/FIELDHUB. */
    @Nullable
    public File exportObservedCellsCsv() {
        try {
            FieldhubBleManager ble = FieldhubBleManager.get(appContext);
            File dir = ble.getLocalLogger().getStorageDir();
            List<ExportHelper.MapPoint> pts = getObservedMapPoints();
            if (pts.isEmpty() && activeCsvFile != null && activeCsvFile.exists()) {
                ble.getLocalLogger().exportToDownloads(activeCsvFile, "text/csv");
                ble.refreshLocalFiles();
                return activeCsvFile;
            }
            File out = ExportHelper.exportWigleCsv(dir, "cell_guard_towers", pts);
            ble.getLocalLogger().exportToDownloads(out, "text/csv");
            ble.refreshLocalFiles();
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    /** Return GPS-tagged observed cell towers & anomalies as MapPoints for MapFragment / KML / GPX. */
    public List<ExportHelper.MapPoint> getObservedMapPoints() {
        List<ExportHelper.MapPoint> pts = new ArrayList<>();
        synchronized (baseline) {
            for (BaselineTower bt : baseline.values()) {
                if (!bt.hasGps || (bt.lat == 0.0 && bt.lon == 0.0)) continue;
                ExportHelper.MapPoint p = new ExportHelper.MapPoint();
                p.mac = bt.key;
                boolean flagged = bt.lastScore >= 30 && !bt.trusted;
                p.ssid = (flagged ? "CELL ALERT (" + bt.lastScore + ") " : "CELL ")
                        + bt.rat + " " + bt.mcc + "-" + bt.mnc + " TAC:" + bt.tac;
                p.auth = (bt.trusted ? "[TRUSTED]" : (flagged ? "[" + bt.lastReason + "]" : "[BASELINE]"))
                        + " CID:" + bt.cellId + " NB:" + bt.maxNeighbors;
                p.firstSeen = utcIsoFmt.format(new Date(bt.firstSeenMs > 0 ? bt.firstSeenMs : System.currentTimeMillis()));
                p.channel = Math.max(0, bt.tac);
                p.rssi = bt.bestDbm;
                p.lat = bt.lat;
                p.lon = bt.lon;
                p.alt = 0.0;
                p.seen = Math.max(1, bt.seenCount);
                p.type = flagged ? "CELL_ALERT" : "CELL";
                p.category = flagged ? "CellAlert" : "Cell";
                p.vendor = bt.rat + " · MCC " + bt.mcc + " MNC " + bt.mnc;
                pts.add(p);
            }
        }
        return pts;
    }

    /**
     * Import an offline OpenCelliD / BeaconDB CSV (radio,mcc,net,area,cell,...).
     * Runs on caller's background thread and returns count of indexed towers.
     */
    public int importOpenCellIdCsv(InputStream is) throws Exception {
        Set<String> imported = new HashSet<>();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            int idxMcc = 1, idxMnc = 2, idxArea = 3, idxCell = 4;
            boolean headerChecked = false;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) continue;
                String[] cols = line.split(",");
                if (cols.length < 5) continue;
                if (!headerChecked) {
                    headerChecked = true;
                    String low0 = cols[0].trim().toLowerCase(Locale.US);
                    if ("radio".equals(low0) || "mcc".equals(low0)) {
                        for (int i = 0; i < cols.length; i++) {
                            String h = cols[i].trim().toLowerCase(Locale.US);
                            if ("mcc".equals(h)) idxMcc = i;
                            else if ("net".equals(h) || "mnc".equals(h)) idxMnc = i;
                            else if ("area".equals(h) || "lac".equals(h) || "tac".equals(h)) idxArea = i;
                            else if ("cell".equals(h) || "cid".equals(h) || "cellid".equals(h)) idxCell = i;
                        }
                        continue;
                    }
                }
                if (idxCell >= cols.length || idxArea >= cols.length) continue;
                String mcc = cols[idxMcc].trim();
                String mnc = cols[idxMnc].trim();
                String area = cols[idxArea].trim();
                String cell = cols[idxCell].trim();
                if (mcc.isEmpty() || cell.isEmpty()) continue;
                imported.add(mcc + ":" + normalizeMnc(mnc) + ":" + area + ":" + cell);
                if (imported.size() >= 250_000) break;
            }
        }
        synchronized (openCellIdIndex) {
            openCellIdIndex.addAll(imported);
        }
        saveOpenCellIdIndex();
        notifyListeners();
        return imported.size();
    }

    public Snapshot getSnapshot() {
        Snapshot s = new Snapshot();
        s.running = running;
        s.modemAvailable = modemAvailable;
        s.permMissing = permMissing;
        s.muted = muted;
        s.autoStartWithWardrive = autoStartWithWardrive;
        s.relayToOled = relayToOled;
        s.batteryUnrestricted = checkBatteryUnrestricted();
        s.allow2gStatus = checkAllow2gStatus();

        s.threatScore = currentScore;
        s.threatLevel = currentLevel;
        s.statusSummary = currentSummary;
        s.simOperator = simOperator;
        s.simCarrier = simCarrier;
        s.netOperator = netOperator;
        s.netCarrier = netCarrier;
        s.roaming = roaming;
        s.voiceRat = voiceRat;
        s.dataRat = dataRat;

        s.serving = currentServing != null ? currentServing.copy() : null;
        for (CellSample n : currentNeighbors) s.neighbors.add(n.copy());
        s.rules.addAll(currentRules);
        synchronized (anomalyHistory) {
            s.recentAnomalies.addAll(anomalyHistory);
        }
        synchronized (baseline) {
            s.baselineCount = baseline.size();
            int tr = 0;
            for (BaselineTower bt : baseline.values()) if (bt.trusted) tr++;
            s.trustedCount = tr;
            if (currentServing != null) {
                BaselineTower bt = baseline.get(currentServing.towerKey());
                s.servingTrusted = bt != null && bt.trusted;
            }
        }
        synchronized (openCellIdIndex) {
            s.openCellIdCount = openCellIdIndex.size();
        }
        s.activeCsvName = activeCsvFile != null ? activeCsvFile.getName() : "";
        s.loggedRows = loggedRows;

        s.alertActive = alertActive;
        s.flashInverted = flashInverted;
        if (alertActive) {
            long rem = Math.max(0L, ALERT_HOLD_MS - (System.currentTimeMillis() - lastCriticalAtMs));
            s.alertHoldRemSec = (int) ((rem + 999L) / 1000L);
        }
        s.alertHeadline = alertHeadline;
        s.alertDetail = alertDetail;
        return s;
    }

    // ---------- Telephony Callbacks & Polling ----------

    private final class CellGuardTelephonyCallback extends TelephonyCallback
            implements TelephonyCallback.CellInfoListener,
            TelephonyCallback.DisplayInfoListener,
            TelephonyCallback.ServiceStateListener {

        @Override
        public void onCellInfoChanged(@NonNull List<CellInfo> cellInfo) {
            if (!running) return;
            processCellList(parseCellInfos(cellInfo));
        }

        @Override
        public void onDisplayInfoChanged(@NonNull TelephonyDisplayInfo displayInfo) {
            if (!running) return;
            displayOverrideNetType = displayInfo.getOverrideNetworkType();
            dataRat = formatNetworkType(displayInfo.getNetworkType(), displayOverrideNetType);
            notifyListeners();
        }

        @Override
        public void onServiceStateChanged(@NonNull ServiceState serviceState) {
            if (!running) return;
            roaming = serviceState.getRoaming();
            if (serviceState.getOperatorAlphaLong() != null && !serviceState.getOperatorAlphaLong().isEmpty()) {
                netCarrier = serviceState.getOperatorAlphaLong();
            }
            if (serviceState.getOperatorNumeric() != null && !serviceState.getOperatorNumeric().isEmpty()) {
                netOperator = serviceState.getOperatorNumeric();
            }
            notifyListeners();
        }
    }

    @SuppressLint("MissingPermission")
    private void requestFreshCellInfo() {
        if (!running || telephonyManager == null || !hasRequiredPermissions()) return;
        readOperatorMetadata();
        try {
            telephonyManager.requestCellInfoUpdate(bg, new TelephonyManager.CellInfoCallback() {
                @Override
                public void onCellInfo(@NonNull List<CellInfo> cellInfo) {
                    if (!running) return;
                    if (!cellInfo.isEmpty()) {
                        processCellList(parseCellInfos(cellInfo));
                    } else {
                        fallbackReadAllCellInfo();
                    }
                }

                @Override
                public void onError(int errorCode, @Nullable Throwable detail) {
                    fallbackReadAllCellInfo();
                }
            });
        } catch (Exception e) {
            bg.execute(this::fallbackReadAllCellInfo);
        }
    }

    @SuppressLint("MissingPermission")
    private void fallbackReadAllCellInfo() {
        if (!running || telephonyManager == null || !hasRequiredPermissions()) return;
        try {
            List<CellInfo> list = telephonyManager.getAllCellInfo();
            if (list != null) {
                processCellList(parseCellInfos(list));
            }
        } catch (Exception ignored) {}
    }

    @SuppressLint("MissingPermission")
    private void readOperatorMetadata() {
        if (telephonyManager == null || !hasRequiredPermissions()) return;
        try {
            String so = telephonyManager.getSimOperator();
            if (so != null) simOperator = so.trim();
            String scn = telephonyManager.getSimOperatorName();
            if (scn != null) simCarrier = scn.trim();
            String no = telephonyManager.getNetworkOperator();
            if (no != null) netOperator = no.trim();
            String ncn = telephonyManager.getNetworkOperatorName();
            if (ncn != null) netCarrier = ncn.trim();
            voiceRat = formatNetworkType(telephonyManager.getVoiceNetworkType(), TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NONE);
            dataRat = formatNetworkType(telephonyManager.getDataNetworkType(), displayOverrideNetType);
        } catch (Exception ignored) {}
    }

    private List<CellSample> parseCellInfos(List<CellInfo> raw) {
        List<CellSample> out = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (CellInfo ci : raw) {
            if (ci == null) continue;
            CellSample s = new CellSample();
            s.registered = ci.isRegistered();
            s.timestampMs = now;
            if (ci instanceof CellInfoNr) {
                CellInfoNr nr = (CellInfoNr) ci;
                CellIdentityNr id = (CellIdentityNr) nr.getCellIdentity();
                CellSignalStrengthNr sig = (CellSignalStrengthNr) nr.getCellSignalStrength();
                s.rat = "5G NR";
                s.ratShort = "NR";
                s.mcc = nonNull(id.getMccString());
                s.mnc = normalizeMnc(nonNull(id.getMncString()));
                s.tacOrLac = sanitizeInt(id.getTac());
                s.cellId = sanitizeLong(id.getNci());
                s.pciOrPsc = sanitizeInt(id.getPci());
                s.arfcn = sanitizeInt(id.getNrarfcn());
                s.dbm = sig.getDbm();
                s.rsrq = sanitizeInt(sig.getSsRsrq());
                s.sinr = sanitizeInt(sig.getSsSinr());
                s.operatorName = id.getOperatorAlphaLong() != null ? id.getOperatorAlphaLong().toString() : netCarrier;
                out.add(s);
            } else if (ci instanceof CellInfoLte) {
                CellInfoLte lte = (CellInfoLte) ci;
                CellIdentityLte id = lte.getCellIdentity();
                CellSignalStrengthLte sig = lte.getCellSignalStrength();
                boolean is5gNsa = s.registered && (displayOverrideNetType == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA
                        || displayOverrideNetType == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED);
                s.rat = is5gNsa ? "5G NSA (LTE)" : "4G LTE";
                s.ratShort = "LTE";
                s.mcc = nonNull(id.getMccString());
                s.mnc = normalizeMnc(nonNull(id.getMncString()));
                s.tacOrLac = sanitizeInt(id.getTac());
                s.cellId = sanitizeInt(id.getCi());
                s.pciOrPsc = sanitizeInt(id.getPci());
                s.arfcn = sanitizeInt(id.getEarfcn());
                s.dbm = sig.getDbm();
                s.rsrq = sanitizeInt(sig.getRsrq());
                s.sinr = sanitizeInt(sig.getRssnr());
                s.timingAdvance = sanitizeInt(sig.getTimingAdvance());
                s.operatorName = id.getOperatorAlphaLong() != null ? id.getOperatorAlphaLong().toString() : netCarrier;
                out.add(s);
            } else if (ci instanceof CellInfoWcdma) {
                CellInfoWcdma w = (CellInfoWcdma) ci;
                CellIdentityWcdma id = w.getCellIdentity();
                CellSignalStrengthWcdma sig = w.getCellSignalStrength();
                s.rat = "3G WCDMA";
                s.ratShort = "WCDMA";
                s.mcc = nonNull(id.getMccString());
                s.mnc = normalizeMnc(nonNull(id.getMncString()));
                s.tacOrLac = sanitizeInt(id.getLac());
                s.cellId = sanitizeInt(id.getCid());
                s.pciOrPsc = sanitizeInt(id.getPsc());
                s.arfcn = sanitizeInt(id.getUarfcn());
                s.dbm = sig.getDbm();
                s.operatorName = id.getOperatorAlphaLong() != null ? id.getOperatorAlphaLong().toString() : netCarrier;
                out.add(s);
            } else if (ci instanceof CellInfoGsm) {
                CellInfoGsm g = (CellInfoGsm) ci;
                CellIdentityGsm id = g.getCellIdentity();
                CellSignalStrengthGsm sig = g.getCellSignalStrength();
                s.rat = "2G GSM";
                s.ratShort = "GSM";
                s.mcc = nonNull(id.getMccString());
                s.mnc = normalizeMnc(nonNull(id.getMncString()));
                s.tacOrLac = sanitizeInt(id.getLac());
                s.cellId = sanitizeInt(id.getCid());
                s.pciOrPsc = sanitizeInt(id.getBsic());
                s.arfcn = sanitizeInt(id.getArfcn());
                s.dbm = sig.getDbm();
                s.timingAdvance = sanitizeInt(sig.getTimingAdvance());
                s.operatorName = id.getOperatorAlphaLong() != null ? id.getOperatorAlphaLong().toString() : netCarrier;
                out.add(s);
            }
        }
        return out;
    }

    private List<CellSample> buildCurrentCellListSynthetic() {
        List<CellSample> list = new ArrayList<>();
        if (currentServing != null) list.add(currentServing.copy());
        for (CellSample n : currentNeighbors) list.add(n.copy());
        return list;
    }

    // ---------- Multi-Factor Heuristic Analysis ----------

    private void processCellList(List<CellSample> samples) {
        if (samples == null || samples.isEmpty()) {
            currentSummary = "No cellular towers reported (airplane mode or no service)";
            notifyListeners();
            return;
        }

        CellSample serving = null;
        List<CellSample> neighbors = new ArrayList<>();
        for (CellSample s : samples) {
            if (s.registered && serving == null) {
                serving = s;
            } else {
                neighbors.add(s);
            }
        }
        if (serving == null) {
            serving = samples.get(0);
            neighbors = new ArrayList<>(samples.subList(1, samples.size()));
        }

        // Fill MCC/MNC fallback from networkOperator when modem omits string fields
        if (serving.mcc.isEmpty() && netOperator.length() >= 5) {
            serving.mcc = netOperator.substring(0, 3);
            serving.mnc = normalizeMnc(netOperator.substring(3));
        }

        // Sort neighbors strongest first
        Collections.sort(neighbors, (a, b) -> Integer.compare(b.dbm, a.dbm));

        LocationFix fix = obtainBestLocation();
        long now = System.currentTimeMillis();
        String key = serving.towerKey();
        String mccMnc = serving.mcc + serving.mnc;

        // Track high-generation baseline & neighbor counts
        if ("NR".equals(serving.ratShort) || "LTE".equals(serving.ratShort)) {
            if (serving.dbm > -112) {
                lastStrong4g5gMs = now;
            }
        }
        if (neighbors.size() > recentMaxNeighbors) {
            recentMaxNeighbors = neighbors.size();
        }

        // Track serving tower switches for flip-flop detection
        boolean towerChanged = !prevTowerKey.isEmpty() && !prevTowerKey.equals(key);
        if (towerChanged) {
            recentSwitchTimes.addLast(now);
        }
        while (!recentSwitchTimes.isEmpty() && (now - recentSwitchTimes.peekFirst()) > FLIPFLOP_WINDOW_MS) {
            recentSwitchTimes.removeFirst();
        }

        // Check movement since previous serving tower observation
        boolean stationary = false;
        double movedMeters = -1.0;
        if (fix.valid && prevHasGps) {
            movedMeters = haversineMeters(prevLat, prevLon, fix.lat, fix.lon);
            stationary = movedMeters < 250.0;
        } else if (fix.valid && fix.speedMps >= 0f && fix.speedMps < 1.5f) {
            stationary = true;
        }

        // Lookup existing baseline record (before mutating)
        BaselineTower existing;
        boolean knownInBaseline;
        boolean isTrusted;
        int priorSeenCount;
        int priorMaxNeighbors;
        synchronized (baseline) {
            existing = baseline.get(key);
            knownInBaseline = existing != null;
            isTrusted = existing != null && existing.trusted;
            priorSeenCount = existing != null ? existing.seenCount : 0;
            priorMaxNeighbors = existing != null ? existing.maxNeighbors : 0;
        }
        boolean hasOpenCellDb;
        boolean inOpenCellDb;
        synchronized (openCellIdIndex) {
            hasOpenCellDb = !openCellIdIndex.isEmpty();
            inOpenCellDb = hasOpenCellDb && openCellIdIndex.contains(serving.openCellKey());
        }

        List<RuleHit> rules = new ArrayList<>();
        int score = 0;
        List<String> triggeredReasons = new ArrayList<>();

        if (isTrusted) {
            rules.add(new RuleHit("trusted", "Trusted Tower Whitelist", 0, 0, false,
                    "Whitelisted by user — alerts suppressed for " + key));
        } else {
            // 1. Forced 2G Downgrade (+65)
            boolean is2g = "GSM".equals(serving.ratShort)
                    || voiceRat.startsWith("2G") || dataRat.startsWith("2G");
            boolean usMcc = serving.mcc.startsWith("310") || serving.mcc.startsWith("311")
                    || serving.mcc.startsWith("312") || serving.mcc.startsWith("313")
                    || serving.mcc.startsWith("316");
            boolean recent4g5g = lastStrong4g5gMs > 0 && (now - lastStrong4g5gMs) < 15 * 60_000L;
            if (is2g) {
                int pts = (recent4g5g || usMcc) ? 65 : 50;
                score += pts;
                String d = recent4g5g
                        ? "Dropped from 4G/5G to 2G GSM (classic downgrade vector)"
                        : (usMcc ? "2G GSM active on US MCC (2G largely sunset)" : "2G GSM detected");
                rules.add(new RuleHit("downgrade_2g", "2G Forced Downgrade", 65, pts, true, d));
                triggeredReasons.add("2G DOWNGRADE (+" + pts + ")");
            } else {
                rules.add(new RuleHit("downgrade_2g", "2G Forced Downgrade", 65, 0, false, "OK (" + serving.rat + ")"));
            }

            // 2. Legacy 3G Downgrade (+35)
            boolean is3g = "WCDMA".equals(serving.ratShort);
            if (is3g) {
                int pts = (recent4g5g || usMcc) ? 35 : 20;
                score += pts;
                String d = usMcc
                        ? "3G WCDMA active on US MCC (3G sunset — verify tower)"
                        : "Dropped from 4G/5G to 3G WCDMA";
                rules.add(new RuleHit("downgrade_3g", "Legacy 3G Downgrade", 35, pts, true, d));
                triggeredReasons.add("3G DOWNGRADE (+" + pts + ")");
            } else {
                rules.add(new RuleHit("downgrade_3g", "Legacy 3G Downgrade", 35, 0, false, "OK"));
            }

            // 3. Zero-Neighbor Strong Tower (+35)
            boolean strongPower = ("GSM".equals(serving.ratShort) || "WCDMA".equals(serving.ratShort))
                    ? (serving.dbm > -68 && serving.dbm < 0)
                    : (serving.dbm > -78 && serving.dbm < 0);
            boolean zeroNb = neighbors.isEmpty();
            boolean areaNormallyHasNeighbors = recentMaxNeighbors >= 2 || priorMaxNeighbors >= 2;
            if (strongPower && zeroNb && (!knownInBaseline || areaNormallyHasNeighbors)) {
                int pts = (priorSeenCount >= 5) ? 10 : 35;
                score += pts;
                rules.add(new RuleHit("zero_neighbors", "Zero-Neighbor Strong Tower", 35, pts, true,
                        "Strong " + serving.dbm + " dBm serving tower reports 0 neighbors"));
                triggeredReasons.add("0-NEIGHBOR STRONG (+" + pts + ")");
            } else {
                rules.add(new RuleHit("zero_neighbors", "Zero-Neighbor Strong Tower", 35, 0, false,
                        neighbors.size() + " neighbor(s) · " + serving.dbm + " dBm"));
            }

            // 4. Stationary TAC/LAC Jump (+30)
            boolean tacChanged = prevTac > 0 && serving.tacOrLac > 0
                    && prevTac != serving.tacOrLac
                    && !prevMccMnc.isEmpty() && prevMccMnc.equals(mccMnc)
                    && (now - prevTacChangeRefMs) < 90_000L;
            if (tacChanged && stationary) {
                score += 30;
                rules.add(new RuleHit("tac_jump", "Stationary TAC/LAC Jump", 30, 30, true,
                        String.format(Locale.US, "TAC/LAC %d -> %d while moved %.0fm",
                                prevTac, serving.tacOrLac, Math.max(0.0, movedMeters))));
                triggeredReasons.add("TAC JUMP (+" + 30 + ")");
            } else {
                rules.add(new RuleHit("tac_jump", "Stationary TAC/LAC Jump", 30, 0, false,
                        "TAC/LAC " + (serving.tacOrLac >= 0 ? serving.tacOrLac : "--")));
            }

            // 5. Foreign / Test MCC-MNC Mismatch (+40 / +55)
            boolean testMcc = "001".equals(serving.mcc) || "901".equals(serving.mcc) || "999".equals(serving.mcc);
            boolean opMismatch = !simOperator.isEmpty() && !mccMnc.isEmpty()
                    && !simOperator.equals(mccMnc) && !roaming;
            if (testMcc) {
                score += 55;
                rules.add(new RuleHit("op_mismatch", "MCC/MNC Operator Check", 55, 55, true,
                        "Test/lab MCC " + serving.mcc + "-" + serving.mnc + " detected on air!"));
                triggeredReasons.add("TEST MCC " + serving.mcc + " (+55)");
            } else if (opMismatch) {
                score += 40;
                rules.add(new RuleHit("op_mismatch", "MCC/MNC Operator Check", 40, 40, true,
                        "Serving " + mccMnc + " != SIM " + simOperator + " (not roaming)"));
                triggeredReasons.add("MCC/MNC MISMATCH (+40)");
            } else {
                rules.add(new RuleHit("op_mismatch", "MCC/MNC Operator Check", 40, 0, false,
                        "Match " + (mccMnc.isEmpty() ? "--" : mccMnc) + (roaming ? " (roaming)" : "")));
            }

            // 6. Unseen High-Power / Close-Range Tower (+25 / +20)
            boolean veryStrong = serving.dbm > -72 && serving.dbm < 0;
            boolean unseenEverywhere = !knownInBaseline && !inOpenCellDb;
            boolean taZeroClose = "LTE".equals(serving.ratShort)
                    && serving.timingAdvance >= 0 && serving.timingAdvance == 0
                    && zeroNb && unseenEverywhere;
            if (taZeroClose) {
                score += 45;
                rules.add(new RuleHit("unseen_strong", "Unseen Close-Range Tower", 45, 45, true,
                        "Unseen LTE tower at TA=0 (<78m) with 0 neighbors (" + serving.dbm + " dBm)"));
                triggeredReasons.add("TA=0 UNSEEN (+45)");
            } else if (unseenEverywhere && veryStrong && stationary && baseline.size() >= 3) {
                int pts = hasOpenCellDb ? 30 : 25;
                score += pts;
                rules.add(new RuleHit("unseen_strong", "Unseen Close-Range Tower", 30, pts, true,
                        "Unseen tower appeared at " + serving.dbm + " dBm while stationary"
                                + (hasOpenCellDb ? " (not in OpenCelliD DB)" : "")));
                triggeredReasons.add("UNSEEN HIGH-PWR (+" + pts + ")");
            } else {
                String d = knownInBaseline
                        ? ("Known baseline (" + priorSeenCount + "x)")
                        : (inOpenCellDb ? "Verified in OpenCelliD DB" : "Learning new tower");
                rules.add(new RuleHit("unseen_strong", "Unseen Close-Range Tower", 30, 0, false, d));
            }

            // 7. Rapid Cell / PCI Flip-Flop (+25)
            int swCount = recentSwitchTimes.size();
            if (swCount >= 4 && stationary) {
                score += 25;
                rules.add(new RuleHit("flipflop", "Rapid Cell Flip-Flop", 25, 25, true,
                        swCount + " tower switches in 20s while stationary"));
                triggeredReasons.add("CELL FLIP-FLOP (+25)");
            } else {
                rules.add(new RuleHit("flipflop", "Rapid Cell Flip-Flop", 25, 0, false,
                        swCount + " switch(es) in 20s"));
            }
        }

        score = Math.max(0, Math.min(100, score));
        String level = score >= 65 ? "CRITICAL" : (score >= 30 ? "ELEVATED" : "CLEAR");
        String reasonStr = triggeredReasons.isEmpty() ? "Normal cellular behavior" : joinStrings(triggeredReasons, " · ");

        // Update baseline tower store
        synchronized (baseline) {
            BaselineTower bt = baseline.get(key);
            if (bt == null) {
                bt = createBaselineFromSample(serving);
                baseline.put(key, bt);
                trimBaselineLocked();
            }
            bt.lastSeenMs = now;
            bt.seenCount++;
            if (serving.dbm > bt.bestDbm && serving.dbm < 0) bt.bestDbm = serving.dbm;
            if (neighbors.size() > bt.maxNeighbors) bt.maxNeighbors = neighbors.size();
            if (fix.valid) {
                bt.hasGps = true;
                bt.lat = fix.lat;
                bt.lon = fix.lon;
            }
            bt.lastScore = score;
            bt.lastReason = reasonStr;
        }

        // Update previous-sample state
        prevTowerKey = key;
        prevMccMnc = mccMnc;
        if (serving.tacOrLac > 0) {
            prevTac = serving.tacOrLac;
            prevTacChangeRefMs = now;
        }
        if (fix.valid) {
            prevHasGps = true;
            prevLat = fix.lat;
            prevLon = fix.lon;
        }

        currentServing = serving;
        currentNeighbors = neighbors;
        currentRules = rules;
        currentScore = score;
        currentLevel = level;
        currentSummary = isTrusted
                ? ("Trusted · " + serving.rat + " · " + serving.dbm + " dBm")
                : (level + " (" + score + "/100) · " + reasonStr);

        // Log anomaly history & WiGLE-compatible CSV
        if (score >= 30) {
            recordAnomaly(serving, neighbors.size(), score, level, reasonStr, fix, now);
        }
        maybeWriteCsvRow(serving, neighbors.size(), score, reasonStr, fix, now);

        // Persist baseline periodically (every 30 s)
        if (now - lastDbSaveMs > 30_000L) {
            lastDbSaveMs = now;
            bg.execute(this::saveBaselineDb);
        }

        // Update foreground status notification
        String fgSummary = String.format(Locale.US, "%s · %s · %d dBm · %d nb · %s (%d)",
                serving.rat, serving.mcc + "-" + serving.mnc, serving.dbm, neighbors.size(), level, score);
        WardriveForegroundService.updateCellGuard(appContext, true, fgSummary);

        // Trigger critical alert banner + high-priority notification + optional Heltec OLED toast
        if (score >= 65) {
            triggerCriticalAlert(serving, neighbors.size(), score, reasonStr, now);
        }

        notifyListeners();
    }

    private void triggerCriticalAlert(CellSample s, int nbCount, int score, String reason, long now) {
        boolean wasActive = alertActive;
        alertActive = true;
        lastCriticalAtMs = now;
        alertHeadline = "!! CELL ANOMALY [" + score + "/100] · " + s.rat + " !!";
        alertDetail = reason + " · " + s.mcc + "-" + s.mnc + " TAC:" + s.tacOrLac
                + " CID:" + s.cellId + " (" + s.dbm + " dBm, " + nbCount + " nb)";

        if (!wasActive) {
            flashInverted = true;
            lastRadarPulseMs = 0L;
            ui.removeCallbacks(alertTickRunnable);
            ui.post(alertTickRunnable);
        }

        // High-priority Android heads-up notification (throttled to 12s to avoid spam while still repeating)
        if (now - lastNotifAtMs >= 12_000L) {
            lastNotifAtMs = now;
            WardriveForegroundService.postCellAlert(appContext, alertHeadline, alertDetail, muted);
        }

        // Optional read-only BLE toast relay to physical Heltec OLED (zero firmware changes required)
        if (relayToOled && (now - lastOledRelayMs >= 8_000L)) {
            lastOledRelayMs = now;
            try {
                FieldhubBleManager ble = FieldhubBleManager.get(appContext);
                if (ble.isLinked() && ble.isSessionAuthed()) {
                    ble.sendUiToast("CELL ALERT " + s.ratShort + " " + score);
                }
            } catch (Exception ignored) {}
        }
    }

    private void clearAlert() {
        boolean was = alertActive;
        alertActive = false;
        flashInverted = false;
        ui.removeCallbacks(alertTickRunnable);
        stopToneAndVibe();
        if (was) notifyListeners();
    }

    private void recordAnomaly(CellSample s, int nbCount, int score, String level,
                               String reason, LocationFix fix, long now) {
        synchronized (anomalyHistory) {
            // Avoid duplicate identical entries within 10s
            if (!anomalyHistory.isEmpty()) {
                AnomalyEvent top = anomalyHistory.get(0);
                if (top.towerKey.equals(s.towerKey()) && top.score == score && (now - top.timestampMs) < 10_000L) {
                    return;
                }
            }
            AnomalyEvent ev = new AnomalyEvent();
            ev.timestampMs = now;
            ev.score = score;
            ev.level = level;
            ev.rat = s.rat;
            ev.towerKey = s.towerKey();
            ev.dbm = s.dbm;
            ev.neighbors = nbCount;
            ev.summary = reason;
            ev.hasGps = fix.valid;
            ev.lat = fix.lat;
            ev.lon = fix.lon;
            anomalyHistory.add(0, ev);
            while (anomalyHistory.size() > MAX_ANOMALY_HISTORY) {
                anomalyHistory.remove(anomalyHistory.size() - 1);
            }
        }
    }

    // ---------- CSV Session Logging ----------

    private void openSessionCsv() {
        closeSessionCsv(false);
        try {
            File dir = FieldhubBleManager.get(appContext).getLocalLogger().getStorageDir();
            String name = "cell_sentinel_" + fileTsFmt.format(new Date()) + ".csv";
            activeCsvFile = new File(dir, name);
            activeCsvWriter = new BufferedWriter(new OutputStreamWriter(
                    new FileOutputStream(activeCsvFile), StandardCharsets.UTF_8));
            activeCsvWriter.write("WigleWifi-1.4,appRelease=FIELDHUB-3.1.2,model=Android-CellGuard,"
                    + "release=Android,device=FIELDHUB,display=CellGuard,board=NonRoot,brand=FIELDHUB\n");
            activeCsvWriter.write("MAC,SSID,AuthMode,FirstSeen,Channel,Frequency,RSSI,"
                    + "CurrentLatitude,CurrentLongitude,AltitudeMeters,AccuracyMeters,RCOIs,MfgrId,Type\n");
            activeCsvWriter.flush();
            loggedRows = 0;
            lastLoggedKey = "";
            lastLoggedMs = 0L;
        } catch (Exception e) {
            activeCsvFile = null;
            activeCsvWriter = null;
        }
    }

    private void maybeWriteCsvRow(CellSample s, int nbCount, int score, String reason, LocationFix fix, long now) {
        if (activeCsvWriter == null) return;
        String key = s.towerKey() + ":" + (score >= 30 ? "A" : "N");
        if (key.equals(lastLoggedKey) && (now - lastLoggedMs) < 15_000L && score < 65) return;
        lastLoggedKey = key;
        lastLoggedMs = now;
        try {
            String ssidLabel = (score >= 30 ? "CELL ALERT(" + score + ") " : "CELL ")
                    + s.rat + " " + (s.operatorName.isEmpty() ? (s.mcc + "-" + s.mnc) : s.operatorName)
                    + (score >= 30 ? (" [" + reason + "]") : "");
            String authTag = String.format(Locale.US, "[%s][TAC:%d][PCI:%d][TA:%d][NB:%d][SCORE:%d]",
                    s.ratShort, s.tacOrLac, s.pciOrPsc,
                    s.timingAdvance == Integer.MIN_VALUE ? -1 : s.timingAdvance,
                    nbCount, score);
            String type = score >= 30 ? "CELL_ALERT" : s.ratShort;
            String line = csvEsc(s.towerKey()) + ","
                    + csvEsc(ssidLabel) + ","
                    + csvEsc(authTag) + ","
                    + csvEsc(utcIsoFmt.format(new Date(now))) + ","
                    + Math.max(0, s.arfcn) + ","
                    + "0,"
                    + s.dbm + ","
                    + String.format(Locale.US, "%.7f,%.7f,%.1f,%.1f,,,",
                    fix.valid ? fix.lat : 0.0,
                    fix.valid ? fix.lon : 0.0,
                    fix.valid ? fix.alt : 0.0,
                    fix.valid ? fix.acc : 0.0f)
                    + csvEsc(type) + "\n";
            activeCsvWriter.write(line);
            activeCsvWriter.flush();
            loggedRows++;
        } catch (Exception ignored) {}
    }

    private void closeSessionCsv(boolean exportIfNonEmpty) {
        if (activeCsvWriter != null) {
            try { activeCsvWriter.flush(); } catch (Exception ignored) {}
            try { activeCsvWriter.close(); } catch (Exception ignored) {}
            activeCsvWriter = null;
        }
        if (exportIfNonEmpty && activeCsvFile != null && activeCsvFile.exists()) {
            if (loggedRows > 0) {
                try {
                    FieldhubBleManager ble = FieldhubBleManager.get(appContext);
                    ble.getLocalLogger().exportToDownloads(activeCsvFile, "text/csv");
                    ble.refreshLocalFiles();
                } catch (Exception ignored) {}
            } else {
                activeCsvFile.delete();
            }
        }
        activeCsvFile = null;
    }

    // ---------- Persistence (Baseline & OpenCelliD Index) ----------

    private void loadPersistedDatabases() {
        File dbFile = new File(appContext.getFilesDir(), DB_FILE_NAME);
        if (dbFile.isFile()) {
            try (FileInputStream fis = new FileInputStream(dbFile)) {
                byte[] buf = new byte[(int) Math.min(dbFile.length(), 4 * 1024 * 1024)];
                int n = fis.read(buf);
                if (n > 0) {
                    JSONObject root = new JSONObject(new String(buf, 0, n, StandardCharsets.UTF_8));
                    JSONArray arr = root.optJSONArray("towers");
                    if (arr != null) {
                        synchronized (baseline) {
                            baseline.clear();
                            for (int i = 0; i < arr.length(); i++) {
                                JSONObject o = arr.optJSONObject(i);
                                if (o == null) continue;
                                BaselineTower bt = new BaselineTower();
                                bt.key = o.optString("k", "");
                                if (bt.key.isEmpty()) continue;
                                bt.rat = o.optString("rat", "");
                                bt.mcc = o.optString("mcc", "");
                                bt.mnc = o.optString("mnc", "");
                                bt.tac = o.optInt("tac", -1);
                                bt.cellId = o.optLong("cid", -1);
                                bt.firstSeenMs = o.optLong("fs", 0);
                                bt.lastSeenMs = o.optLong("ls", 0);
                                bt.seenCount = o.optInt("cnt", 1);
                                bt.trusted = o.optBoolean("tr", false);
                                bt.bestDbm = o.optInt("dbm", -120);
                                bt.maxNeighbors = o.optInt("nb", 0);
                                bt.hasGps = o.optBoolean("hg", false);
                                bt.lat = o.optDouble("lat", 0.0);
                                bt.lon = o.optDouble("lon", 0.0);
                                bt.lastScore = o.optInt("sc", 0);
                                bt.lastReason = o.optString("rs", "");
                                baseline.put(bt.key, bt);
                            }
                        }
                    }
                }
            } catch (Exception ignored) {}
        }

        File ocFile = new File(appContext.getFilesDir(), OPENCELLID_FILE_NAME);
        if (ocFile.isFile()) {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(
                    new FileInputStream(ocFile), StandardCharsets.UTF_8))) {
                Set<String> loaded = new HashSet<>();
                String line;
                while ((line = br.readLine()) != null) {
                    line = line.trim();
                    if (!line.isEmpty()) loaded.add(line);
                }
                synchronized (openCellIdIndex) {
                    openCellIdIndex.clear();
                    openCellIdIndex.addAll(loaded);
                }
            } catch (Exception ignored) {}
        }
        notifyListeners();
    }

    private void saveBaselineDb() {
        try {
            JSONArray arr = new JSONArray();
            synchronized (baseline) {
                for (BaselineTower bt : baseline.values()) {
                    JSONObject o = new JSONObject();
                    o.put("k", bt.key);
                    o.put("rat", bt.rat);
                    o.put("mcc", bt.mcc);
                    o.put("mnc", bt.mnc);
                    o.put("tac", bt.tac);
                    o.put("cid", bt.cellId);
                    o.put("fs", bt.firstSeenMs);
                    o.put("ls", bt.lastSeenMs);
                    o.put("cnt", bt.seenCount);
                    o.put("tr", bt.trusted);
                    o.put("dbm", bt.bestDbm);
                    o.put("nb", bt.maxNeighbors);
                    o.put("hg", bt.hasGps);
                    o.put("lat", bt.lat);
                    o.put("lon", bt.lon);
                    o.put("sc", bt.lastScore);
                    o.put("rs", bt.lastReason);
                    arr.put(o);
                }
            }
            JSONObject root = new JSONObject();
            root.put("version", 1);
            root.put("towers", arr);
            File dbFile = new File(appContext.getFilesDir(), DB_FILE_NAME);
            try (FileOutputStream fos = new FileOutputStream(dbFile)) {
                fos.write(root.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {}
    }

    private void saveOpenCellIdIndex() {
        try {
            File ocFile = new File(appContext.getFilesDir(), OPENCELLID_FILE_NAME);
            List<String> copy;
            synchronized (openCellIdIndex) {
                copy = new ArrayList<>(openCellIdIndex);
            }
            try (BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(
                    new FileOutputStream(ocFile), StandardCharsets.UTF_8))) {
                for (String s : copy) {
                    bw.write(s);
                    bw.newLine();
                }
            }
        } catch (Exception ignored) {}
    }

    private void trimBaselineLocked() {
        if (baseline.size() <= MAX_BASELINE_TOWERS) return;
        // Evict oldest non-trusted entries first
        List<String> toRemove = new ArrayList<>();
        for (Map.Entry<String, BaselineTower> e : baseline.entrySet()) {
            if (!e.getValue().trusted) {
                toRemove.add(e.getKey());
                if (baseline.size() - toRemove.size() <= MAX_BASELINE_TOWERS) break;
            }
        }
        for (String k : toRemove) baseline.remove(k);
    }

    private static BaselineTower createBaselineFromSample(CellSample s) {
        BaselineTower bt = new BaselineTower();
        bt.key = s.towerKey();
        bt.rat = s.rat;
        bt.mcc = s.mcc;
        bt.mnc = s.mnc;
        bt.tac = s.tacOrLac;
        bt.cellId = s.cellId;
        bt.firstSeenMs = s.timestampMs;
        bt.lastSeenMs = s.timestampMs;
        bt.bestDbm = s.dbm;
        return bt;
    }

    // ---------- Location, OS Checks & Audio/Haptics ----------

    private volatile Location lastBgLocation = null;
    private boolean bgLocRegistered = false;
    private final LocationListener bgLocationListener = location -> lastBgLocation = location;

    @SuppressLint("MissingPermission")
    private void startLightweightBgLocation() {
        if (bgLocRegistered || locationManager == null) return;
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        String provider = null;
        try {
            if (locationManager.isProviderEnabled(LocationManager.FUSED_PROVIDER)) {
                provider = LocationManager.FUSED_PROVIDER;
            } else if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                provider = LocationManager.NETWORK_PROVIDER;
            } else if (locationManager.isProviderEnabled(LocationManager.PASSIVE_PROVIDER)) {
                provider = LocationManager.PASSIVE_PROVIDER;
            }
            if (provider != null) {
                locationManager.requestLocationUpdates(
                        provider, 30_000L, 50f, bgLocationListener, Looper.getMainLooper());
                bgLocRegistered = true;
            }
        } catch (Exception ignored) {}
    }

    private void stopLightweightBgLocation() {
        if (!bgLocRegistered || locationManager == null) return;
        try {
            locationManager.removeUpdates(bgLocationListener);
        } catch (Exception ignored) {}
        bgLocRegistered = false;
    }

    private static final class LocationFix {
        boolean valid = false;
        double lat = 0.0;
        double lon = 0.0;
        double alt = 0.0;
        float acc = 0.0f;
        float speedMps = -1.0f;
    }

    @SuppressLint("MissingPermission")
    private LocationFix obtainBestLocation() {
        LocationFix fix = new LocationFix();
        try {
            FieldhubModels.PhoneGpsState gps = FieldhubBleManager.get(appContext).getPhoneLocation().getSnapshot();
            if (gps.hasFix) {
                fix.valid = true;
                fix.lat = gps.latitude;
                fix.lon = gps.longitude;
                fix.alt = gps.altitude;
                fix.acc = gps.accuracy;
                fix.speedMps = gps.speedMps;
                return fix;
            }
        } catch (Exception ignored) {}

        Location best = lastBgLocation;
        if (locationManager != null && ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED) {
            try {
                for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
                    try {
                        Location l = locationManager.getLastKnownLocation(p);
                        if (l != null && (best == null || l.getTime() > best.getTime())) {
                            best = l;
                        }
                    } catch (Exception ignored) {}
                }
            } catch (Exception ignored) {}
        }
        if (best != null && (System.currentTimeMillis() - best.getTime()) < 5 * 60_000L) {
            fix.valid = true;
            fix.lat = best.getLatitude();
            fix.lon = best.getLongitude();
            fix.alt = best.hasAltitude() ? best.getAltitude() : 0.0;
            fix.acc = best.hasAccuracy() ? best.getAccuracy() : 0.0f;
            fix.speedMps = best.hasSpeed() ? best.getSpeed() : -1.0f;
        }
        return fix;
    }

    private boolean checkBatteryUnrestricted() {
        try {
            PowerManager pm = (PowerManager) appContext.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(appContext.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    private String checkAllow2gStatus() {
        if (telephonyManager == null) return "No modem";
        try {
            Method m = TelephonyManager.class.getMethod("getAllowedNetworkTypesForReason", int.class);
            // ALLOWED_NETWORK_TYPES_REASON_ENABLE_2G == 3 in AOSP
            Object res = m.invoke(telephonyManager, 3);
            if (res instanceof Long) {
                long bitmask = (Long) res;
                long gsmMask = TelephonyManager.NETWORK_TYPE_BITMASK_GSM
                        | TelephonyManager.NETWORK_TYPE_BITMASK_GPRS
                        | TelephonyManager.NETWORK_TYPE_BITMASK_EDGE;
                return (bitmask & gsmMask) == 0
                        ? "2G Disabled (OS Hardened)"
                        : "2G Allowed (Recommend turning OFF in Mobile Settings)";
            }
        } catch (Throwable ignored) {}
        return "Verify 'Allow 2G = OFF' in Android Mobile Settings";
    }

    private void fireRadarAndHaptics() {
        try {
            if (toneGenerator == null) {
                toneGenerator = new ToneGenerator(AudioManager.STREAM_MUSIC, 90);
            }
            toneGenerator.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 260);
        } catch (Exception ignored) {}
        try {
            Vibrator vib = getVibrator();
            if (vib != null && vib.hasVibrator()) {
                long[] timings = {0, 140, 80, 140, 80, 220};
                int[] amps = {0, 255, 0, 255, 0, 255};
                vib.vibrate(VibrationEffect.createWaveform(timings, amps, -1));
            }
        } catch (Exception ignored) {}
    }

    private void stopToneAndVibe() {
        try { if (toneGenerator != null) toneGenerator.stopTone(); } catch (Exception ignored) {}
        try {
            Vibrator vib = getVibrator();
            if (vib != null) vib.cancel();
        } catch (Exception ignored) {}
    }

    private Vibrator getVibrator() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager vm = (VibratorManager) appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            return vm != null ? vm.getDefaultVibrator() : null;
        }
        return (Vibrator) appContext.getSystemService(Context.VIBRATOR_SERVICE);
    }

    private void notifyListeners() {
        Snapshot snap = getSnapshot();
        ui.post(() -> {
            for (Listener l : listeners) l.onCellGuardUpdated(snap);
        });
    }

    // ---------- Static Helpers ----------

    private static String formatNetworkType(int netType, int overrideType) {
        if (overrideType == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA) return "5G NSA";
        if (overrideType == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED) return "5G+ / UW";
        switch (netType) {
            case TelephonyManager.NETWORK_TYPE_NR: return "5G NR";
            case TelephonyManager.NETWORK_TYPE_LTE: return "4G LTE";
            case TelephonyManager.NETWORK_TYPE_HSPAP:
            case TelephonyManager.NETWORK_TYPE_HSPA:
            case TelephonyManager.NETWORK_TYPE_HSDPA:
            case TelephonyManager.NETWORK_TYPE_HSUPA:
            case TelephonyManager.NETWORK_TYPE_UMTS: return "3G WCDMA";
            case TelephonyManager.NETWORK_TYPE_EDGE: return "2G EDGE";
            case TelephonyManager.NETWORK_TYPE_GPRS: return "2G GPRS";
            case TelephonyManager.NETWORK_TYPE_GSM: return "2G GSM";
            case TelephonyManager.NETWORK_TYPE_CDMA:
            case TelephonyManager.NETWORK_TYPE_1xRTT: return "2G CDMA";
            case TelephonyManager.NETWORK_TYPE_EVDO_0:
            case TelephonyManager.NETWORK_TYPE_EVDO_A:
            case TelephonyManager.NETWORK_TYPE_EVDO_B: return "3G EVDO";
            case TelephonyManager.NETWORK_TYPE_IWLAN: return "Wi-Fi Calling";
            default: return "Unknown";
        }
    }

    private static int sanitizeInt(int v) {
        return (v == Integer.MAX_VALUE || v == Integer.MIN_VALUE) ? -1 : v;
    }

    private static long sanitizeLong(long v) {
        return (v == Long.MAX_VALUE || v == Long.MIN_VALUE) ? -1L : v;
    }

    private static String nonNull(@Nullable String s) {
        return s != null ? s.trim() : "";
    }

    private static String normalizeMnc(String mnc) {
        if (mnc == null) return "";
        String t = mnc.trim();
        if (t.length() == 1) return "0" + t;
        return t;
    }

    private static double haversineMeters(double lat1, double lon1, double lat2, double lon2) {
        double r = 6371000.0;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * r * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    private static String joinStrings(List<String> list, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(list.get(i));
        }
        return sb.toString();
    }

    private static String csvEsc(String s) {
        if (s == null) return "";
        if (s.contains(",") || s.contains("\"") || s.contains("\n")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }
}
