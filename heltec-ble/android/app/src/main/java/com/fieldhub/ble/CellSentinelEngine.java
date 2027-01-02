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
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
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
 * Non-Root Android Cell-Site Simulator / IMSI-Catcher Heuristic Anomaly Detector ("Cell Guard", v3.1.4).
 *
 * Features:
 * - Armed Learned Zones (LEARNING -> ARMED): passively maps every legitimate macro tower sector,
 *   5G NR / 4G LTE band, and neighbor PCI/ARFCN in an area (e.g., Home/Work), then arms the zone
 *   to alert instantly whenever a brand-new unseen CID or strong neighbor PCI appears.
 * - Transient Drive-By Cell Escalation: detects unapproved cells that appear strongly (> -82 dBm
 *   or briefly capture the phone) and vanish within 5 minutes while stationary, logging GPS pins.
 * - LOCK TOWER Watchdog (Non-Root): pins your current trusted tower and immediately fires a
 *   CRITICAL breach alarm + 1-tap Airplane Mode radio cutoff shortcut if the baseband switches away
 *   (honest non-root watchdog; hardware baseband handover blocking requires root/RIL privileges).
 * - US multi-PLMN/MVNO carrier-group awareness, RRC-idle & 5G NSA stabilization, and 5-minute
 *   per-incident notification deduplication.
 */
public final class CellSentinelEngine {

    public interface Listener {
        void onCellGuardUpdated(Snapshot snapshot);
    }

    public static final class CellSample {
        public String rat = "UNKNOWN";       // "5G NR", "5G NSA (LTE)", "4G LTE", "3G WCDMA", "2G GSM"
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

        public String pciArfcnKey() {
            return ratShort + ":" + pciOrPsc + ":" + arfcn;
        }

        public String plmn() {
            return mcc + mnc;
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

    public static final class SafeZone {
        public String label = "Home Zone";
        public boolean hasGps = false;
        public double lat = 0.0;
        public double lon = 0.0;
        public float radiusMeters = 500f;
        public long createdMs = 0L;
        public boolean armed = false;
        public long learnUntilMs = 0L;
        public final Set<String> knownCellKeys = new HashSet<>();
        public final Set<String> knownPciArfcns = new HashSet<>();
    }

    private static final class TransientCell {
        String idKey = "";
        String displayLabel = "";
        String rat = "";
        String ratShort = "";
        String mcc = "";
        String mnc = "";
        int tac = -1;
        long cellId = -1;
        int pci = -1;
        int arfcn = -1;
        long firstSeenMs = 0L;
        long lastSeenMs = 0L;
        int peakDbm = -120;
        boolean wasServing = false;
        boolean alertedDriveBy = false;
        boolean hasGps = false;
        double lat = 0.0;
        double lon = 0.0;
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

        public boolean learningActive = false;
        public int learningRemSec = 0;
        public boolean inSafeZone = false;
        public boolean zoneArmed = false;
        public String safeZoneLabel = "";
        public int zoneKnownCells = 0;
        public int zoneKnownPcis = 0;

        // LOCK TOWER Watchdog state
        public boolean towerLockActive = false;
        public boolean strictTowerLock = true;
        public boolean towerLockBreached = false;
        public String lockedTowerSummary = "";

        // Pending unseen/flagged cell info for 1-tap Approve Cell
        public boolean hasPendingUnapprovedCell = false;
        public String pendingUnapprovedLabel = "";

        public int threatScore = 0;
        public String threatLevel = "IDLE"; // IDLE, LEARNING, ARMED, CLEAR, ELEVATED, CRITICAL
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
        public int safeZoneCount = 0;
        public int trustedPlmnCount = 0;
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
    private static final String KEY_STRICT_LOCK = "strict_tower_lock";
    private static final String DB_FILE_NAME = "cell_sentinel_db.json";
    private static final String OPENCELLID_FILE_NAME = "cell_sentinel_opencellid.idx";

    private static final long POLL_INTERVAL_MS = 4000L;
    private static final long ALERT_HOLD_MS = 14_000L;
    private static final long SAME_INCIDENT_NOTIF_COOLDOWN_MS = 5 * 60_000L; // 5m per incident
    private static final long MIN_ANY_NOTIF_GAP_MS = 25_000L;                // 25s anti-storm floor
    private static final long DEFAULT_LEARN_DURATION_MS = 15 * 60_000L;      // 15-minute area calibration
    private static final long AUTO_INITIAL_LEARN_MS = 2 * 60_000L;           // 2m quick learn on fresh start
    private static final long FLIPFLOP_WINDOW_MS = 30_000L;
    private static final long DRIVEBY_VANISH_MS = 20_000L;                   // gone >= 20s -> vanished
    private static final long DRIVEBY_MAX_DWELL_MS = 5 * 60_000L;            // appeared & vanished in < 5m
    private static final int MAX_BASELINE_TOWERS = 2500;
    private static final int MAX_ANOMALY_HISTORY = 120;

    // Legitimate US sibling-PLMN carrier groups
    private static final Set<String> GROUP_TMO = new HashSet<>(Arrays.asList(
            "310260", "310240", "310160", "310200", "310210", "310220", "310230",
            "310250", "310270", "310310", "310490", "310660", "310800",
            "311490", "311882", "312250", "312530", "313340"
    ));
    private static final Set<String> GROUP_ATT = new HashSet<>(Arrays.asList(
            "310410", "310070", "310090", "310150", "310170", "310280", "310380",
            "310560", "310680", "310950", "311180", "312670",
            "313100", "313110", "313120", "313130", "313140", "313340"
    ));
    private static final Set<String> GROUP_VZW = new HashSet<>(Arrays.asList(
            "311480", "311481", "311482", "311483", "311484", "311485", "311486", "311487", "311488", "311489",
            "310004", "310005", "310010", "310012", "310013",
            "311110", "311270", "311271", "311272", "311273", "311274", "311275", "311276", "311277", "311278", "311279",
            "311280", "311281", "311282", "311283", "311284", "311285", "311286", "311287", "311288", "311289", "311390"
    ));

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
    private final Set<String> trustedPlmns = new HashSet<>();
    private final List<SafeZone> safeZones = new ArrayList<>();
    private final Set<String> openCellIdIndex = new HashSet<>();
    private final List<AnomalyEvent> anomalyHistory = new ArrayList<>();
    private final ArrayDeque<Long> recentNovelSwitchTimes = new ArrayDeque<>();
    private final Map<String, Long> recentSeenTowerTimes = new HashMap<>();
    private final Map<String, Long> recentSeenTacTimes = new HashMap<>();
    private final Map<String, TransientCell> transientWatchMap = new HashMap<>();

    private TelephonyCallback activeCallback;
    private boolean running = false;
    private boolean modemAvailable = true;
    private String permMissing = "";
    private boolean muted = false;
    private boolean autoStartWithWardrive = true;
    private boolean relayToOled = true;
    private boolean strictTowerLock = true;
    private long globalLearningUntilMs = 0L;

    // LOCK TOWER Watchdog state
    private boolean towerLockActive = false;
    private boolean towerLockBreached = false;
    private String lockedTowerKey = "";
    private String lockedRatShort = "";
    private long lockedCellId = -1L;
    private int lockedPci = -1;
    private int lockedTac = -1;
    private String lockedTowerSummary = "";

    // Pending unseen cell (serving or strong neighbor) for 1-tap Approve Cell
    @Nullable private CellSample pendingUnapprovedServing = null;
    @Nullable private CellSample pendingUnapprovedNeighbor = null;
    private String pendingUnapprovedLabel = "";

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
    private boolean currentInSafeZone = false;
    private boolean currentZoneArmed = false;
    private String currentSafeZoneLabel = "";
    private int currentZoneKnownCells = 0;
    private int currentZoneKnownPcis = 0;
    private long currentZoneLearnUntilMs = 0L;

    // Previous same-RAT state
    private String prevTowerKey = "";
    private String prevRatShort = "";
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

    // Active alert banner / deduplicated notification / audio / haptic / OLED relay state
    private ToneGenerator toneGenerator;
    private boolean alertActive = false;
    private boolean flashInverted = false;
    private long lastCriticalAtMs = 0L;
    private long lastRadarPulseMs = 0L;
    private long lastNotifAtMs = 0L;
    private String lastNotifIncidentKey = "";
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
            if (!muted && (now - lastRadarPulseMs >= 1600L)) {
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
        this.strictTowerLock = prefs.getBoolean(KEY_STRICT_LOCK, true);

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

    public boolean isRunning() { return running; }
    public boolean isMuted() { return muted; }
    public boolean isAutoStartWithWardrive() { return autoStartWithWardrive; }
    public boolean isRelayToOled() { return relayToOled; }
    public boolean isTowerLockActive() { return towerLockActive; }
    public boolean isStrictTowerLock() { return strictTowerLock; }

    public void setAutoStartWithWardrive(boolean enabled) {
        autoStartWithWardrive = enabled;
        prefs.edit().putBoolean(KEY_AUTO_WD, enabled).apply();
        notifyListeners();
    }

    public void setRelayToOled(boolean enabled) {
        relayToOled = enabled;
        prefs.edit().putBoolean(KEY_RELAY_OLED, enabled).apply();
        notifyListeners();
    }

    public void setStrictTowerLock(boolean strict) {
        strictTowerLock = strict;
        prefs.edit().putBoolean(KEY_STRICT_LOCK, strict).apply();
        if (running && currentServing != null) {
            processCellList(buildCurrentCellListSynthetic());
        } else {
            notifyListeners();
        }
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

    // ---------- LOCK TOWER Watchdog Controls ----------

    /** Pin the currently connected serving tower; fires CRITICAL breach alarm if modem switches away. */
    public String lockCurrentTower() {
        CellSample s = currentServing;
        if (s == null) {
            return "Wait for serving cell telemetry before locking";
        }
        towerLockActive = true;
        towerLockBreached = false;
        lockedTowerKey = s.towerKey();
        lockedRatShort = s.ratShort;
        lockedCellId = s.cellId;
        lockedPci = s.pciOrPsc;
        lockedTac = s.tacOrLac;
        lockedTowerSummary = String.format(Locale.US, "%s · CID:%d · PCI:%d · TAC:%d",
                s.rat, s.cellId, s.pciOrPsc, s.tacOrLac);

        // Ensure pinned tower is trusted in baseline & current zone
        synchronized (baseline) {
            markTrustedLocked(s);
        }
        synchronized (trustedPlmns) {
            if (!s.plmn().isEmpty()) trustedPlmns.add(s.plmn());
        }
        clearAlert();
        lastNotifIncidentKey = "";
        WardriveForegroundService.cancelCellAlert(appContext);
        bg.execute(this::saveBaselineDb);

        if (running) {
            processCellList(buildCurrentCellListSynthetic());
        } else {
            notifyListeners();
        }
        return "LOCKED Watchdog to " + lockedTowerSummary;
    }

    public void unlockTower() {
        towerLockActive = false;
        towerLockBreached = false;
        lockedTowerKey = "";
        lockedRatShort = "";
        lockedCellId = -1L;
        lockedPci = -1;
        lockedTac = -1;
        lockedTowerSummary = "";
        clearAlert();
        lastNotifIncidentKey = "";
        WardriveForegroundService.cancelCellAlert(appContext);
        if (running && currentServing != null) {
            processCellList(buildCurrentCellListSynthetic());
        } else {
            notifyListeners();
        }
    }

    // ---------- Armed Learned Zone Controls ----------

    /**
     * Start learning the current physical area (e.g., Home/Work) for `minutes` (default 15m).
     * Quietly records every serving & neighbor (CID, PCI, ARFCN) + carrier PLMN, then auto-arms!
     */
    public String startZoneLearning(int minutes) {
        long durMs = Math.max(2, Math.min(720, minutes)) * 60_000L;
        long now = System.currentTimeMillis();
        LocationFix fix = obtainBestLocation();
        SafeZone z = getOrCreateCurrentZone(fix);
        synchronized (safeZones) {
            z.armed = false;
            z.learnUntilMs = now + durMs;
            seedZoneWithCurrentCellsLocked(z);
        }
        globalLearningUntilMs = now + durMs;
        clearAlert();
        transientWatchMap.clear();
        WardriveForegroundService.cancelCellAlert(appContext);
        bg.execute(this::saveBaselineDb);

        if (running && currentServing != null) {
            processCellList(buildCurrentCellListSynthetic());
        } else {
            notifyListeners();
        }
        return String.format(Locale.US, "Learning %s for %d min (auto-arms when done)", z.label, minutes);
    }

    /** Immediately lock & ARM the current area so any brand-new unseen CID or strong PCI alerts! */
    public String armCurrentZone() {
        LocationFix fix = obtainBestLocation();
        SafeZone z = getOrCreateCurrentZone(fix);
        int cells;
        int pcis;
        synchronized (safeZones) {
            seedZoneWithCurrentCellsLocked(z);
            // Also include any baseline towers previously recorded within 500 m of this zone
            synchronized (baseline) {
                for (BaselineTower bt : baseline.values()) {
                    if (bt.lastScore >= 65 && !bt.trusted) continue;
                    boolean near = !z.hasGps || !bt.hasGps
                            || haversineMeters(z.lat, z.lon, bt.lat, bt.lon) <= z.radiusMeters;
                    if (near) {
                        z.knownCellKeys.add(bt.key);
                    }
                }
            }
            z.armed = true;
            z.learnUntilMs = 0L;
            cells = z.knownCellKeys.size();
            pcis = z.knownPciArfcns.size();
        }
        globalLearningUntilMs = 0L;
        clearAlert();
        lastNotifIncidentKey = "";
        transientWatchMap.clear();
        WardriveForegroundService.cancelCellAlert(appContext);
        bg.execute(this::saveBaselineDb);

        if (running && currentServing != null) {
            processCellList(buildCurrentCellListSynthetic());
        } else {
            notifyListeners();
        }
        return String.format(Locale.US, "ARMED %s (%d cell IDs · %d PCIs locked — alerts on any new cell)",
                z.label, cells, pcis);
    }

    /** Backwards-compatible alias — arms current area with all visible cells & carrier PLMNs. */
    public String trustCurrentArea() {
        return armCurrentZone();
    }

    /**
     * 1-tap Approve Cell: adds the current serving cell AND any flagged unseen neighbor cell
     * into the current Armed Zone's known roster + trusted baseline, clearing any active alert.
     */
    public String approveFlaggedCells() {
        LocationFix fix = obtainBestLocation();
        SafeZone z = findSafeZone(fix);
        int added = 0;
        synchronized (safeZones) {
            if (z == null && !safeZones.isEmpty()) z = safeZones.get(0);
            if (pendingUnapprovedServing != null) {
                if (z != null) addSampleToZoneLocked(z, pendingUnapprovedServing);
                synchronized (baseline) { markTrustedLocked(pendingUnapprovedServing); }
                synchronized (trustedPlmns) {
                    if (!pendingUnapprovedServing.plmn().isEmpty()) trustedPlmns.add(pendingUnapprovedServing.plmn());
                }
                transientWatchMap.remove(pendingUnapprovedServing.towerKey());
                transientWatchMap.remove(pendingUnapprovedServing.pciArfcnKey());
                added++;
            }
            if (pendingUnapprovedNeighbor != null) {
                if (z != null) addSampleToZoneLocked(z, pendingUnapprovedNeighbor);
                transientWatchMap.remove(pendingUnapprovedNeighbor.pciArfcnKey());
                added++;
            }
            if (added == 0 && currentServing != null) {
                if (z != null) addSampleToZoneLocked(z, currentServing);
                synchronized (baseline) { markTrustedLocked(currentServing); }
                synchronized (trustedPlmns) {
                    if (!currentServing.plmn().isEmpty()) trustedPlmns.add(currentServing.plmn());
                }
                added++;
            }
        }
        pendingUnapprovedServing = null;
        pendingUnapprovedNeighbor = null;
        pendingUnapprovedLabel = "";
        clearAlert();
        lastNotifIncidentKey = "";
        WardriveForegroundService.cancelCellAlert(appContext);
        bg.execute(this::saveBaselineDb);

        if (running && currentServing != null) {
            processCellList(buildCurrentCellListSynthetic());
        } else {
            notifyListeners();
        }
        return "Approved " + added + " cell(s) into known roster";
    }

    public void startAreaLearningWindow() {
        startZoneLearning(15);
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
        recentNovelSwitchTimes.clear();
        recentSeenTowerTimes.clear();
        recentSeenTacTimes.clear();
        transientWatchMap.clear();
        lastNotifIncidentKey = "";

        readOperatorMetadata();
        seedOperatorPlmns();

        boolean freshBaseline;
        synchronized (baseline) {
            freshBaseline = baseline.size() < 4;
        }
        if (freshBaseline) {
            globalLearningUntilMs = System.currentTimeMillis() + AUTO_INITIAL_LEARN_MS;
            currentLevel = "LEARNING";
            currentSummary = "Calibrating local towers & carrier PLMNs (2m)...";
        } else {
            currentLevel = "CLEAR";
            currentSummary = "Scanning cellular radio...";
        }

        openSessionCsv();

        try {
            activeCallback = new CellGuardTelephonyCallback();
            telephonyManager.registerTelephonyCallback(bg, activeCallback);
        } catch (Exception ignored) {}

        startLightweightBgLocation();
        WardriveForegroundService.updateCellGuard(appContext, true, currentSummary);

        ui.removeCallbacks(pollRunnable);
        ui.post(pollRunnable);
        notifyListeners();
        return true;
    }

    public synchronized void stop() {
        if (!running) return;
        running = false;
        globalLearningUntilMs = 0L;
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

    public void clearBaseline() {
        synchronized (baseline) { baseline.clear(); }
        synchronized (safeZones) { safeZones.clear(); }
        synchronized (trustedPlmns) { trustedPlmns.clear(); }
        synchronized (anomalyHistory) { anomalyHistory.clear(); }
        recentNovelSwitchTimes.clear();
        recentSeenTowerTimes.clear();
        recentSeenTacTimes.clear();
        transientWatchMap.clear();
        pendingUnapprovedServing = null;
        pendingUnapprovedNeighbor = null;
        pendingUnapprovedLabel = "";
        towerLockActive = false;
        towerLockBreached = false;
        lockedTowerKey = "";
        lockedTowerSummary = "";
        lastNotifIncidentKey = "";
        seedOperatorPlmns();
        clearAlert();
        WardriveForegroundService.cancelCellAlert(appContext);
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

    /** Import an offline OpenCelliD / BeaconDB CSV (radio,mcc,net,area,cell,...). */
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
                String mnc = normalizeMncForKey(cols[idxMnc].trim());
                String area = cols[idxArea].trim();
                String cell = cols[idxCell].trim();
                if (mcc.isEmpty() || cell.isEmpty()) continue;
                imported.add(mcc + ":" + mnc + ":" + area + ":" + cell);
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
        long now = System.currentTimeMillis();
        Snapshot s = new Snapshot();
        s.running = running;
        s.modemAvailable = modemAvailable;
        s.permMissing = permMissing;
        s.muted = muted;
        s.autoStartWithWardrive = autoStartWithWardrive;
        s.relayToOled = relayToOled;
        s.batteryUnrestricted = checkBatteryUnrestricted();
        s.allow2gStatus = checkAllow2gStatus();

        long activeLearnUntil = Math.max(globalLearningUntilMs, currentZoneLearnUntilMs);
        s.learningActive = running && activeLearnUntil > now;
        s.learningRemSec = s.learningActive ? (int) ((activeLearnUntil - now + 999L) / 1000L) : 0;
        s.inSafeZone = currentInSafeZone;
        s.zoneArmed = currentZoneArmed;
        s.safeZoneLabel = currentSafeZoneLabel;
        s.zoneKnownCells = currentZoneKnownCells;
        s.zoneKnownPcis = currentZoneKnownPcis;

        s.towerLockActive = towerLockActive;
        s.strictTowerLock = strictTowerLock;
        s.towerLockBreached = towerLockBreached;
        s.lockedTowerSummary = lockedTowerSummary;

        s.hasPendingUnapprovedCell = (pendingUnapprovedServing != null || pendingUnapprovedNeighbor != null);
        s.pendingUnapprovedLabel = pendingUnapprovedLabel;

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
        synchronized (safeZones) { s.safeZoneCount = safeZones.size(); }
        synchronized (trustedPlmns) { s.trustedPlmnCount = trustedPlmns.size(); }
        synchronized (openCellIdIndex) { s.openCellIdCount = openCellIdIndex.size(); }
        s.activeCsvName = activeCsvFile != null ? activeCsvFile.getName() : "";
        s.loggedRows = loggedRows;

        s.alertActive = alertActive;
        s.flashInverted = flashInverted;
        if (alertActive) {
            long rem = Math.max(0L, ALERT_HOLD_MS - (now - lastCriticalAtMs));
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
                netOperator = serviceState.getOperatorNumeric().trim();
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

    private void seedOperatorPlmns() {
        synchronized (trustedPlmns) {
            if (!simOperator.isEmpty()) trustedPlmns.add(simOperator);
            if (!netOperator.isEmpty() && !isTestMcc(extractMcc(netOperator))) {
                trustedPlmns.add(netOperator);
            }
        }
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
                s.mnc = nonNull(id.getMncString());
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
                s.mnc = nonNull(id.getMncString());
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
                s.mnc = nonNull(id.getMncString());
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
                s.mnc = nonNull(id.getMncString());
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

    // ---------- Multi-Factor Heuristic, Armed Zone, Drive-By & LOCK TOWER Engine ----------

    private void processCellList(List<CellSample> samples) {
        if (samples == null || samples.isEmpty()) {
            currentSummary = "No cellular towers reported (airplane mode or no service)";
            notifyListeners();
            return;
        }

        List<CellSample> registeredList = new ArrayList<>();
        List<CellSample> neighbors = new ArrayList<>();
        for (CellSample s : samples) {
            if (s.registered) registeredList.add(s);
            else neighbors.add(s);
        }

        CellSample serving;
        if (!registeredList.isEmpty()) {
            Collections.sort(registeredList, (a, b) -> {
                int pa = ratSortPriority(a.ratShort);
                int pb = ratSortPriority(b.ratShort);
                if (pa != pb) return Integer.compare(pa, pb);
                return Long.compare(a.cellId, b.cellId);
            });
            serving = registeredList.get(0);
            for (int i = 1; i < registeredList.size(); i++) {
                neighbors.add(registeredList.get(i));
            }
        } else {
            serving = samples.get(0);
            neighbors = new ArrayList<>(samples.subList(1, samples.size()));
        }

        if ((serving.mcc.isEmpty() || serving.mnc.isEmpty()) && netOperator.length() >= 5) {
            if (serving.mcc.isEmpty()) serving.mcc = netOperator.substring(0, 3);
            if (serving.mnc.isEmpty()) serving.mnc = netOperator.substring(3);
        }

        Collections.sort(neighbors, (a, b) -> Integer.compare(b.dbm, a.dbm));

        LocationFix fix = obtainBestLocation();
        long now = System.currentTimeMillis();
        String key = serving.towerKey();
        String mccMnc = serving.plmn();

        // Check movement since previous observation
        boolean stationary = false;
        double movedMeters = -1.0;
        if (fix.valid && prevHasGps) {
            movedMeters = haversineMeters(prevLat, prevLon, fix.lat, fix.lon);
            stationary = movedMeters < 200.0;
            if (movedMeters > 250.0) {
                // User is driving/moving — clear stationary transient drive-by tracker
                transientWatchMap.clear();
            }
        } else if (fix.valid && fix.speedMps >= 0f && fix.speedMps < 1.5f) {
            stationary = true;
        }

        // Check active Learned / Armed Zone at current position
        SafeZone matchedZone = findSafeZone(fix);
        boolean zoneLearning = false;
        boolean zoneArmed = false;
        if (matchedZone != null) {
            synchronized (safeZones) {
                // Auto-arm zone when its scheduled Learn window finishes!
                if (!matchedZone.armed && matchedZone.learnUntilMs > 0L && now >= matchedZone.learnUntilMs) {
                    matchedZone.armed = true;
                    matchedZone.learnUntilMs = 0L;
                    bg.execute(this::saveBaselineDb);
                }
                zoneArmed = matchedZone.armed;
                zoneLearning = !matchedZone.armed && matchedZone.learnUntilMs > now;
                currentZoneLearnUntilMs = zoneLearning ? matchedZone.learnUntilMs : 0L;

                // While zone is learning, silently add serving + ALL visible neighbors + carrier PLMN
                if (zoneLearning && !isTestMcc(serving.mcc)) {
                    addSampleToZoneLocked(matchedZone, serving);
                    for (CellSample nb : neighbors) addSampleToZoneLocked(matchedZone, nb);
                    synchronized (trustedPlmns) {
                        if (!mccMnc.isEmpty()) trustedPlmns.add(mccMnc);
                        if (!netOperator.isEmpty()) trustedPlmns.add(netOperator);
                    }
                }
                currentZoneKnownCells = matchedZone.knownCellKeys.size();
                currentZoneKnownPcis = matchedZone.knownPciArfcns.size();
            }
            currentInSafeZone = true;
            currentZoneArmed = zoneArmed;
            currentSafeZoneLabel = matchedZone.label;
        } else {
            currentInSafeZone = false;
            currentZoneArmed = false;
            currentSafeZoneLabel = "";
            currentZoneKnownCells = 0;
            currentZoneKnownPcis = 0;
            currentZoneLearnUntilMs = 0L;
        }

        boolean isLearning = zoneLearning || (globalLearningUntilMs > now);
        if (isLearning && !mccMnc.isEmpty() && !isTestMcc(serving.mcc)) {
            synchronized (trustedPlmns) {
                trustedPlmns.add(mccMnc);
                if (!netOperator.isEmpty()) trustedPlmns.add(netOperator);
            }
        }

        if ("NR".equals(serving.ratShort) || "LTE".equals(serving.ratShort)) {
            if (serving.dbm > -115) lastStrong4g5gMs = now;
        }
        if (neighbors.size() > recentMaxNeighbors) recentMaxNeighbors = neighbors.size();

        // Track ONLY novel same-RAT switches
        boolean seenRecently = recentSeenTowerTimes.containsKey(key)
                && (now - recentSeenTowerTimes.get(key)) < 180_000L;
        boolean sameRatSwitch = !prevTowerKey.isEmpty()
                && !prevTowerKey.equals(key)
                && prevRatShort.equals(serving.ratShort);
        if (sameRatSwitch && !seenRecently) {
            recentNovelSwitchTimes.addLast(now);
        }
        recentSeenTowerTimes.put(key, now);
        while (!recentNovelSwitchTimes.isEmpty() && (now - recentNovelSwitchTimes.peekFirst()) > FLIPFLOP_WINDOW_MS) {
            recentNovelSwitchTimes.removeFirst();
        }

        String tacKey = serving.ratShort + ":" + mccMnc + ":" + serving.tacOrLac;
        boolean tacSeenRecently = recentSeenTacTimes.containsKey(tacKey)
                && (now - recentSeenTacTimes.get(tacKey)) < 300_000L;
        if (serving.tacOrLac > 0) recentSeenTacTimes.put(tacKey, now);

        BaselineTower existing;
        boolean knownInBaseline;
        boolean isTrusted;
        int priorSeenCount;
        synchronized (baseline) {
            existing = baseline.get(key);
            knownInBaseline = existing != null;
            isTrusted = existing != null && existing.trusted;
            priorSeenCount = existing != null ? existing.seenCount : 0;
        }
        boolean hasOpenCellDb;
        boolean inOpenCellDb;
        synchronized (openCellIdIndex) {
            hasOpenCellDb = !openCellIdIndex.isEmpty();
            inOpenCellDb = hasOpenCellDb && openCellIdIndex.contains(
                    serving.mcc + ":" + normalizeMncForKey(serving.mnc) + ":" + serving.tacOrLac + ":" + serving.cellId);
        }

        List<RuleHit> rules = new ArrayList<>();
        int score = 0;
        List<String> triggeredReasons = new ArrayList<>();
        boolean hardDangerTriggered = false;
        pendingUnapprovedServing = null;
        pendingUnapprovedNeighbor = null;
        pendingUnapprovedLabel = "";

        // 0. LOCK TOWER Watchdog Check (+80 CRITICAL if modem switches off pinned tower!)
        towerLockBreached = false;
        if (towerLockActive) {
            boolean matchesLocked = key.equals(lockedTowerKey)
                    || (lockedCellId > 0 && serving.cellId == lockedCellId && lockedRatShort.equals(serving.ratShort));
            boolean allowedByNonStrictZone = !strictTowerLock && zoneArmed && matchedZone != null
                    && isSampleKnownInZone(matchedZone, serving);
            if (!matchesLocked && !allowedByNonStrictZone) {
                towerLockBreached = true;
                hardDangerTriggered = true;
                score += 80;
                pendingUnapprovedServing = serving.copy();
                pendingUnapprovedLabel = serving.rat + " CID:" + serving.cellId + " PCI:" + serving.pciOrPsc;
                rules.add(new RuleHit("tower_lock", "LOCK TOWER Watchdog", 80, 80, true,
                        "BREACH! Left " + lockedTowerSummary + " -> " + serving.rat
                                + " CID:" + serving.cellId + " PCI:" + serving.pciOrPsc + " (" + serving.dbm + " dBm)"));
                triggeredReasons.add("LOCKED TOWER BREACH (+80)");
            } else {
                rules.add(new RuleHit("tower_lock", "LOCK TOWER Watchdog", 80, 0, false,
                        matchesLocked ? ("LOCKED ON " + lockedTowerSummary)
                                : ("Allowed same-zone learned band (" + serving.rat + " CID:" + serving.cellId + ")")));
            }
        }

        // 1. Forced 2G GSM Downgrade (+65) — ALWAYS active
        boolean is2gServing = "GSM".equals(serving.ratShort);
        boolean usMcc = isUsMcc(serving.mcc);
        boolean recent4g5g = lastStrong4g5gMs > 0 && (now - lastStrong4g5gMs) < 15 * 60_000L;
        if (is2gServing) {
            int pts = (recent4g5g || usMcc) ? 65 : 55;
            score += pts;
            hardDangerTriggered = true;
            String d = recent4g5g
                    ? "Serving cell dropped from 4G/5G to 2G GSM (classic downgrade vector)"
                    : (usMcc ? "2G GSM serving cell active on US MCC (2G largely sunset)" : "2G GSM serving cell active");
            rules.add(new RuleHit("downgrade_2g", "2G GSM Downgrade", 65, pts, true, d));
            triggeredReasons.add("2G GSM (+" + pts + ")");
        } else {
            rules.add(new RuleHit("downgrade_2g", "2G GSM Downgrade", 65, 0, false, "OK (" + serving.rat + ")"));
        }

        // 2. Test/Invalid MCC & Foreign Operator Check
        boolean testMcc = isTestMcc(serving.mcc);
        String simMcc = extractMcc(simOperator);
        boolean sameCountry = !simMcc.isEmpty() && !serving.mcc.isEmpty()
                && (simMcc.equals(serving.mcc) || (isUsMcc(simMcc) && isUsMcc(serving.mcc)));
        boolean knownCarrier = isKnownLegitimatePlmn(mccMnc);

        if (testMcc) {
            score += 65;
            hardDangerTriggered = true;
            rules.add(new RuleHit("op_mismatch", "MCC/MNC Operator Check", 65, 65, true,
                    "Test/lab MCC " + serving.mcc + "-" + serving.mnc + " detected on air!"));
            triggeredReasons.add("TEST MCC " + serving.mcc + " (+65)");
        } else if (!isLearning && !mccMnc.isEmpty() && !knownCarrier && !roaming) {
            if (!sameCountry && !simMcc.isEmpty()) {
                score += 45;
                rules.add(new RuleHit("op_mismatch", "MCC/MNC Operator Check", 45, 45, true,
                        "Foreign MCC " + serving.mcc + "-" + serving.mnc + " (SIM " + simOperator + ", not roaming)"));
                triggeredReasons.add("FOREIGN MCC (+45)");
            } else {
                score += 15;
                rules.add(new RuleHit("op_mismatch", "MCC/MNC Operator Check", 45, 15, true,
                        "Unfamiliar PLMN " + mccMnc + " (SIM " + simOperator + ") — tap Approve Cell if your MVNO"));
                triggeredReasons.add("NEW PLMN " + mccMnc + " (+15)");
            }
        } else {
            String note = knownCarrier ? "Verified carrier/MVNO PLMN (" + mccMnc + ")"
                    : (roaming ? "Roaming (" + mccMnc + ")" : "Match " + (mccMnc.isEmpty() ? "--" : mccMnc));
            rules.add(new RuleHit("op_mismatch", "MCC/MNC Operator Check", 45, 0, false, note));
        }

        // 3. Armed Learned Zone Perimeter Check (NEW SERVING CELL & STRONG NEW NEIGHBOR PCI!)
        Set<String> presentIds = new HashSet<>();
        if (zoneArmed && matchedZone != null && !isLearning) {
            boolean servingKnownInZone = isSampleKnownInZone(matchedZone, serving);
            if (!servingKnownInZone) {
                int pts = (serving.dbm > -78 && serving.dbm < 0) ? 70 : 55;
                score += pts;
                pendingUnapprovedServing = serving.copy();
                pendingUnapprovedLabel = serving.rat + " CID:" + serving.cellId + " PCI:" + serving.pciOrPsc + " (" + serving.dbm + " dBm)";
                rules.add(new RuleHit("armed_new_serving", "Armed Zone: New Serving Cell", 70, pts, true,
                        "UNSEEN cell in " + matchedZone.label + "! " + pendingUnapprovedLabel + " — tap Approve if legit"));
                triggeredReasons.add("NEW CELL IN ARMED ZONE (+" + pts + ")");
                trackTransientCell(serving, true, fix, now, presentIds);
            } else {
                rules.add(new RuleHit("armed_new_serving", "Armed Zone: New Serving Cell", 70, 0, false,
                        "OK · Known cell in " + matchedZone.label + " (" + matchedZone.knownCellKeys.size() + " locked)"));
            }

            // Check neighbor list for strong brand-new PCI+ARFCN blasting into this Armed Zone!
            CellSample strongestNewNb = null;
            for (CellSample nb : neighbors) {
                if (nb.pciOrPsc < 0 || nb.dbm >= 0 || nb.dbm <= -82) continue;
                if (!isSampleKnownInZone(matchedZone, nb)) {
                    trackTransientCell(nb, false, fix, now, presentIds);
                    if (strongestNewNb == null || nb.dbm > strongestNewNb.dbm) {
                        strongestNewNb = nb;
                    }
                }
            }
            if (strongestNewNb != null) {
                int pts = strongestNewNb.dbm > -75 ? 65 : 40;
                score += pts;
                pendingUnapprovedNeighbor = strongestNewNb.copy();
                if (pendingUnapprovedLabel.isEmpty()) {
                    pendingUnapprovedLabel = strongestNewNb.rat + " Neighbor PCI:" + strongestNewNb.pciOrPsc
                            + " ARFCN:" + strongestNewNb.arfcn + " (" + strongestNewNb.dbm + " dBm)";
                }
                rules.add(new RuleHit("armed_new_neighbor", "Armed Zone: Strong New Neighbor", 65, pts, true,
                        "UNSEEN neighbor PCI:" + strongestNewNb.pciOrPsc + " ARFCN:" + strongestNewNb.arfcn
                                + " at " + strongestNewNb.dbm + " dBm in " + matchedZone.label));
                triggeredReasons.add("NEW STRONG PCI:" + strongestNewNb.pciOrPsc + " (+" + pts + ")");
            } else {
                rules.add(new RuleHit("armed_new_neighbor", "Armed Zone: Strong New Neighbor", 65, 0, false,
                        "OK (" + neighbors.size() + " neighbor(s), " + matchedZone.knownPciArfcns.size() + " known PCIs)"));
            }
        } else if (isLearning) {
            long remSec = Math.max(1L, (Math.max(globalLearningUntilMs, currentZoneLearnUntilMs) - now + 999L) / 1000L);
            rules.add(new RuleHit("zone_learn", "Area Learn Calibration", 0, 0, false,
                    "Mapping local bands & PCIs (" + formatShortDuration(remSec) + " left, then auto-arms)"));
        } else {
            // Outside an Armed Zone: run standard calibrated heuristics + stationary transient tracker
            if (!knownInBaseline && !inOpenCellDb && stationary && baseline.size() >= 6) {
                trackTransientCell(serving, true, fix, now, presentIds);
            }

            // Legacy 3G Downgrade (+30)
            boolean is3g = "WCDMA".equals(serving.ratShort);
            if (is3g) {
                int pts = (recent4g5g || usMcc) ? 30 : 15;
                score += pts;
                rules.add(new RuleHit("downgrade_3g", "Legacy 3G Downgrade", 30, pts, true,
                        usMcc ? "3G WCDMA on US MCC (3G sunset — verify tower)" : "Dropped to 3G WCDMA"));
                triggeredReasons.add("3G WCDMA (+" + pts + ")");
            } else {
                rules.add(new RuleHit("downgrade_3g", "Legacy 3G Downgrade", 30, 0, false, "OK"));
            }

            // Zero-Neighbor Strong Tower (RRC-Idle calibrated)
            boolean zeroNb = neighbors.isEmpty();
            boolean legacyZeroNb = (is2gServing || is3g) && zeroNb && serving.dbm > -68 && serving.dbm < 0;
            boolean extreme4g5gZeroNb = !is2gServing && !is3g && zeroNb && !knownInBaseline
                    && serving.dbm > -62 && serving.dbm < 0 && recentMaxNeighbors >= 4;
            if (legacyZeroNb) {
                score += 30;
                rules.add(new RuleHit("zero_neighbors", "Zero-Neighbor Strong Tower", 30, 30, true,
                        "Strong legacy " + serving.dbm + " dBm tower reporting 0 neighbors"));
                triggeredReasons.add("0-NB LEGACY (+30)");
            } else if (extreme4g5gZeroNb) {
                score += 20;
                rules.add(new RuleHit("zero_neighbors", "Zero-Neighbor Strong Tower", 30, 20, true,
                        "Unseen extreme-power " + serving.dbm + " dBm cell with 0 neighbors"));
                triggeredReasons.add("0-NB EXTREME (+20)");
            } else {
                rules.add(new RuleHit("zero_neighbors", "Zero-Neighbor Strong Tower", 30, 0, false,
                        neighbors.size() + " neighbor(s) · " + serving.dbm + " dBm"));
            }

            // Same-RAT Stationary TAC/LAC Jump (+25)
            boolean sameRatTacJump = prevTac > 0 && serving.tacOrLac > 0
                    && prevTac != serving.tacOrLac
                    && prevRatShort.equals(serving.ratShort)
                    && !prevMccMnc.isEmpty() && prevMccMnc.equals(mccMnc)
                    && !tacSeenRecently
                    && (now - prevTacChangeRefMs) < 90_000L;
            if (sameRatTacJump && stationary) {
                score += 25;
                rules.add(new RuleHit("tac_jump", "Stationary TAC/LAC Jump", 25, 25, true,
                        String.format(Locale.US, "Same-RAT TAC/LAC %d -> %d while moved %.0fm",
                                prevTac, serving.tacOrLac, Math.max(0.0, movedMeters))));
                triggeredReasons.add("TAC JUMP (+25)");
            } else {
                rules.add(new RuleHit("tac_jump", "Stationary TAC/LAC Jump", 25, 0, false,
                        "TAC/LAC " + (serving.tacOrLac >= 0 ? serving.tacOrLac : "--")));
            }

            // Unseen Extreme-Power Stationary Tower (+20)
            boolean extremeClose = serving.dbm > -60 && serving.dbm < 0;
            boolean unseenEverywhere = !knownInBaseline && !inOpenCellDb;
            if (unseenEverywhere && extremeClose && stationary && baseline.size() >= 6) {
                int pts = hasOpenCellDb ? 25 : 20;
                score += pts;
                pendingUnapprovedServing = serving.copy();
                pendingUnapprovedLabel = serving.rat + " CID:" + serving.cellId + " (" + serving.dbm + " dBm)";
                rules.add(new RuleHit("unseen_strong", "Unseen Extreme-Power Tower", 25, pts, true,
                        "Brand-new tower appeared at " + serving.dbm + " dBm while stationary"));
                triggeredReasons.add("UNSEEN -60dBm (+20)");
            } else {
                String d = knownInBaseline
                        ? ("Known baseline (" + priorSeenCount + "x)")
                        : (inOpenCellDb ? "Verified in OpenCelliD DB" : "Tap Arm Zone to alert on any new local cell");
                rules.add(new RuleHit("unseen_strong", "Unseen Extreme-Power Tower", 25, 0, false, d));
            }

            // Novel Rapid Cell Flip-Flop (+20)
            int swCount = recentNovelSwitchTimes.size();
            if (swCount >= 4 && stationary) {
                score += 20;
                rules.add(new RuleHit("flipflop", "Rapid Novel Cell Flip-Flop", 20, 20, true,
                        swCount + " new same-RAT towers in 30s while stationary"));
                triggeredReasons.add("CELL FLIP-FLOP (+20)");
            } else {
                rules.add(new RuleHit("flipflop", "Rapid Novel Cell Flip-Flop", 20, 0, false,
                        swCount + " novel switch(es) in 30s"));
            }
        }

        // 4. Sweep Transient "Drive-By" Watchlist (unseen strong cell that appeared then vanished < 5 min)
        TransientCell driveByHit = sweepTransientDriveBys(presentIds, now, fix);
        if (driveByHit != null) {
            long dwellSec = Math.max(1L, (driveByHit.lastSeenMs - driveByHit.firstSeenMs) / 1000L);
            score = Math.max(score, 75);
            hardDangerTriggered = true;
            String dbReason = String.format(Locale.US, "TRANSIENT DRIVE-BY: %s · peak %d dBm · dwelled %ds then vanished",
                    driveByHit.displayLabel, driveByHit.peakDbm, dwellSec);
            rules.add(new RuleHit("driveby_transient", "Transient Drive-By Cell", 75, 75, true, dbReason));
            triggeredReasons.add("DRIVE-BY CELL (+75)");
            recordDriveByBaselineAndCsv(driveByHit, dbReason, now);
        } else {
            rules.add(new RuleHit("driveby_transient", "Transient Drive-By Cell", 75, 0, false,
                    transientWatchMap.isEmpty() ? "OK (no transient unseen cells)"
                            : ("Tracking " + transientWatchMap.size() + " unseen cell(s)...")));
        }

        score = Math.max(0, Math.min(100, score));
        String level;
        if (score >= 65) level = "CRITICAL";
        else if (isLearning && !hardDangerTriggered) level = "LEARNING";
        else if (score >= 30) level = "ELEVATED";
        else if (zoneArmed) level = "ARMED";
        else level = "CLEAR";

        String reasonStr = triggeredReasons.isEmpty()
                ? (isLearning ? "Calibrating local towers & PCIs"
                : (towerLockActive ? ("LOCKED ON " + lockedTowerSummary)
                : (zoneArmed ? ("ARMED " + currentSafeZoneLabel + " (" + currentZoneKnownCells + " cells · " + currentZoneKnownPcis + " PCIs)")
                : "Normal cellular behavior")))
                : joinStrings(triggeredReasons, " · ");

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

        prevTowerKey = key;
        prevRatShort = serving.ratShort;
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
        if (isLearning && !hardDangerTriggered) {
            long remSec = Math.max(1L, (Math.max(globalLearningUntilMs, currentZoneLearnUntilMs) - now + 999L) / 1000L);
            currentSummary = String.format(Locale.US, "LEARNING (%s) · %s · %d cells/%d PCIs",
                    formatShortDuration(remSec), serving.rat, currentZoneKnownCells, currentZoneKnownPcis);
        } else {
            currentSummary = level + " (" + score + "/100) · " + reasonStr;
        }

        if (score >= 30 && (!isLearning || hardDangerTriggered)) {
            recordAnomaly(serving, neighbors.size(), score, level, reasonStr, fix, now);
        }
        maybeWriteCsvRow(serving, neighbors.size(), score, reasonStr, fix, now);

        if (now - lastDbSaveMs > 30_000L) {
            lastDbSaveMs = now;
            bg.execute(this::saveBaselineDb);
        }

        // Ongoing foreground status notification
        String fgSummary;
        if (towerLockActive) {
            fgSummary = (towerLockBreached ? "BREACH! " : "LOCKED ") + lockedTowerSummary + " · " + level + " (" + score + ")";
        } else if (isLearning && !hardDangerTriggered) {
            long remSec = Math.max(1L, (Math.max(globalLearningUntilMs, currentZoneLearnUntilMs) - now + 999L) / 1000L);
            fgSummary = "Learning (" + formatShortDuration(remSec) + ") · " + currentZoneKnownCells + " cells / " + currentZoneKnownPcis + " PCIs";
        } else if (zoneArmed) {
            fgSummary = "ARMED [" + currentSafeZoneLabel + " · " + currentZoneKnownCells + "c/" + currentZoneKnownPcis + "p] · " + serving.rat + " · " + level;
        } else {
            fgSummary = String.format(Locale.US, "%s · %s · %d dBm · %d nb · %s (%d)",
                    serving.rat, serving.mcc + "-" + serving.mnc, serving.dbm, neighbors.size(), level, score);
        }
        WardriveForegroundService.updateCellGuard(appContext, true, fgSummary);

        // Trigger critical alert (or high-priority Armed Zone new-cell alert when score >= 55!)
        if (score >= 55) {
            triggerCriticalAlert(serving, neighbors.size(), score, reasonStr, now);
        }

        notifyListeners();
    }

    private void trackTransientCell(CellSample c, boolean isServing, LocationFix fix, long now, Set<String> presentIds) {
        String idKey = isServing ? c.towerKey() : c.pciArfcnKey();
        presentIds.add(idKey);
        TransientCell tc = transientWatchMap.get(idKey);
        if (tc == null) {
            tc = new TransientCell();
            tc.idKey = idKey;
            tc.rat = c.rat;
            tc.ratShort = c.ratShort;
            tc.mcc = c.mcc;
            tc.mnc = c.mnc;
            tc.tac = c.tacOrLac;
            tc.cellId = c.cellId;
            tc.pci = c.pciOrPsc;
            tc.arfcn = c.arfcn;
            tc.displayLabel = c.rat + (c.cellId >= 0 ? (" CID:" + c.cellId) : "") + " PCI:" + c.pciOrPsc;
            tc.firstSeenMs = now;
            tc.peakDbm = c.dbm;
            transientWatchMap.put(idKey, tc);
        }
        tc.lastSeenMs = now;
        if (c.dbm > tc.peakDbm && c.dbm < 0) tc.peakDbm = c.dbm;
        if (isServing) tc.wasServing = true;
        if (fix.valid) {
            tc.hasGps = true;
            tc.lat = fix.lat;
            tc.lon = fix.lon;
        }
    }

    @Nullable
    private TransientCell sweepTransientDriveBys(Set<String> presentIds, long now, LocationFix fix) {
        TransientCell hit = null;
        Iterator<Map.Entry<String, TransientCell>> it = transientWatchMap.entrySet().iterator();
        while (it.hasNext()) {
            TransientCell tc = it.next().getValue();
            if (presentIds.contains(tc.idKey)) continue;
            long goneMs = now - tc.lastSeenMs;
            if (goneMs >= DRIVEBY_VANISH_MS) {
                long dwellMs = tc.lastSeenMs - tc.firstSeenMs;
                if (!tc.alertedDriveBy && (tc.wasServing || tc.peakDbm > -82) && dwellMs < DRIVEBY_MAX_DWELL_MS) {
                    tc.alertedDriveBy = true;
                    if (!tc.hasGps && fix.valid) {
                        tc.hasGps = true;
                        tc.lat = fix.lat;
                        tc.lon = fix.lon;
                    }
                    hit = tc;
                }
                if (goneMs > 60_000L || tc.alertedDriveBy) {
                    it.remove();
                }
            }
        }
        return hit;
    }

    private void recordDriveByBaselineAndCsv(TransientCell tc, String reason, long now) {
        synchronized (baseline) {
            BaselineTower bt = baseline.get(tc.idKey);
            if (bt == null) {
                bt = new BaselineTower();
                bt.key = tc.idKey;
                bt.rat = tc.rat;
                bt.mcc = tc.mcc;
                bt.mnc = tc.mnc;
                bt.tac = tc.tac;
                bt.cellId = tc.cellId;
                bt.firstSeenMs = tc.firstSeenMs;
                baseline.put(tc.idKey, bt);
                trimBaselineLocked();
            }
            bt.lastSeenMs = now;
            bt.seenCount++;
            bt.bestDbm = tc.peakDbm;
            bt.lastScore = 75;
            bt.lastReason = reason;
            if (tc.hasGps) {
                bt.hasGps = true;
                bt.lat = tc.lat;
                bt.lon = tc.lon;
            }
        }
        CellSample synth = new CellSample();
        synth.rat = tc.rat;
        synth.ratShort = tc.ratShort;
        synth.mcc = tc.mcc;
        synth.mnc = tc.mnc;
        synth.tacOrLac = tc.tac;
        synth.cellId = tc.cellId;
        synth.pciOrPsc = tc.pci;
        synth.arfcn = tc.arfcn;
        synth.dbm = tc.peakDbm;
        LocationFix fx = new LocationFix();
        fx.valid = tc.hasGps;
        fx.lat = tc.lat;
        fx.lon = tc.lon;
        recordAnomaly(synth, 0, 75, "CRITICAL", reason, fx, now);
        maybeWriteCsvRow(synth, 0, 75, reason, fx, now);
    }

    private void triggerCriticalAlert(CellSample s, int nbCount, int score, String reason, long now) {
        boolean wasActive = alertActive;
        alertActive = true;
        lastCriticalAtMs = now;
        String prefix = towerLockBreached ? "!! LOCKED TOWER BREACH !! "
                : (score >= 65 ? "!! CELL ANOMALY [" + score + "] !! " : "NEW CELL IN ARMED ZONE [" + score + "] ");
        alertHeadline = prefix + s.rat;
        alertDetail = reason + " · " + s.mcc + "-" + s.mnc + " TAC:" + s.tacOrLac
                + " CID:" + s.cellId + " PCI:" + s.pciOrPsc + " (" + s.dbm + " dBm)";

        if (!wasActive) {
            flashInverted = true;
            lastRadarPulseMs = 0L;
            ui.removeCallbacks(alertTickRunnable);
            ui.post(alertTickRunnable);
        }

        // Deduplicated heads-up notification: once per incident (5-minute cooldown)
        String incidentKey = s.towerKey() + "|" + reason;
        boolean sameIncident = incidentKey.equals(lastNotifIncidentKey);
        long elapsedNotif = now - lastNotifAtMs;
        boolean shouldPostNotif = (!sameIncident && elapsedNotif >= MIN_ANY_NOTIF_GAP_MS)
                || (sameIncident && elapsedNotif >= SAME_INCIDENT_NOTIF_COOLDOWN_MS)
                || lastNotifAtMs == 0L;
        if (shouldPostNotif) {
            lastNotifAtMs = now;
            lastNotifIncidentKey = incidentKey;
            WardriveForegroundService.postCellAlert(appContext, alertHeadline, alertDetail, muted);
        }

        if (relayToOled && (now - lastOledRelayMs >= 15_000L)) {
            lastOledRelayMs = now;
            try {
                FieldhubBleManager ble = FieldhubBleManager.get(appContext);
                if (ble.isLinked() && ble.isSessionAuthed()) {
                    ble.sendUiToast(towerLockBreached ? "TOWER LOCK BREACH!" : ("CELL ALERT " + s.ratShort + " " + score));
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
            if (!anomalyHistory.isEmpty()) {
                AnomalyEvent top = anomalyHistory.get(0);
                if (top.towerKey.equals(s.towerKey()) && top.score == score && (now - top.timestampMs) < 60_000L) {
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

    // ---------- Zone & Carrier PLMN Helpers ----------

    private SafeZone getOrCreateCurrentZone(LocationFix fix) {
        synchronized (safeZones) {
            SafeZone z = findSafeZoneLocked(fix);
            if (z != null) {
                if (!z.hasGps && fix.valid) {
                    z.hasGps = true;
                    z.lat = fix.lat;
                    z.lon = fix.lon;
                }
                return z;
            }
            z = new SafeZone();
            z.label = safeZones.isEmpty() ? "Home Zone" : ("Zone #" + (safeZones.size() + 1));
            z.hasGps = fix.valid;
            z.lat = fix.valid ? fix.lat : 0.0;
            z.lon = fix.valid ? fix.lon : 0.0;
            z.radiusMeters = 500f;
            z.createdMs = System.currentTimeMillis();
            safeZones.add(z);
            return z;
        }
    }

    @Nullable
    private SafeZone findSafeZone(LocationFix fix) {
        synchronized (safeZones) {
            return findSafeZoneLocked(fix);
        }
    }

    @Nullable
    private SafeZone findSafeZoneLocked(LocationFix fix) {
        for (SafeZone z : safeZones) {
            if (z.hasGps && fix.valid) {
                if (haversineMeters(z.lat, z.lon, fix.lat, fix.lon) <= z.radiusMeters) {
                    return z;
                }
            }
        }
        // Fallback: if a zone was created indoors without GPS lock yet, match it while GPS isn't available
        for (SafeZone z : safeZones) {
            if (!z.hasGps) return z;
        }
        return null;
    }

    private void seedZoneWithCurrentCellsLocked(SafeZone z) {
        if (currentServing != null) {
            addSampleToZoneLocked(z, currentServing);
            synchronized (baseline) { markTrustedLocked(currentServing); }
            synchronized (trustedPlmns) {
                if (!currentServing.plmn().isEmpty()) trustedPlmns.add(currentServing.plmn());
            }
        }
        for (CellSample nb : currentNeighbors) {
            addSampleToZoneLocked(z, nb);
        }
        synchronized (trustedPlmns) {
            if (!netOperator.isEmpty()) trustedPlmns.add(netOperator);
            if (!simOperator.isEmpty()) trustedPlmns.add(simOperator);
        }
    }

    private static void addSampleToZoneLocked(SafeZone z, CellSample c) {
        if (c == null) return;
        if (c.cellId >= 0) z.knownCellKeys.add(c.towerKey());
        if (c.pciOrPsc >= 0) z.knownPciArfcns.add(c.pciArfcnKey());
    }

    private static boolean isSampleKnownInZone(SafeZone z, CellSample c) {
        if (z == null || c == null) return false;
        if (c.cellId >= 0 && z.knownCellKeys.contains(c.towerKey())) return true;
        if (c.pciOrPsc >= 0 && z.knownPciArfcns.contains(c.pciArfcnKey())) return true;
        return false;
    }

    private boolean isKnownLegitimatePlmn(String plmn) {
        if (plmn == null || plmn.isEmpty()) return true;
        if (plmnEquals(plmn, simOperator) || plmnEquals(plmn, netOperator)) return true;
        synchronized (trustedPlmns) {
            for (String tp : trustedPlmns) {
                if (plmnEquals(plmn, tp)) return true;
            }
        }
        if (inSameCarrierGroup(plmn, simOperator) || inSameCarrierGroup(plmn, netOperator)) return true;
        return false;
    }

    private static boolean inSameCarrierGroup(String a, String b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) return false;
        String na = canonicalPlmn(a);
        String nb = canonicalPlmn(b);
        return (GROUP_TMO.contains(na) && GROUP_TMO.contains(nb))
                || (GROUP_ATT.contains(na) && GROUP_ATT.contains(nb))
                || (GROUP_VZW.contains(na) && GROUP_VZW.contains(nb));
    }

    private static boolean plmnEquals(String a, String b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) return false;
        if (a.equals(b)) return true;
        return canonicalPlmn(a).equals(canonicalPlmn(b));
    }

    private static String canonicalPlmn(String raw) {
        String s = raw.replaceAll("[^0-9]", "");
        if (s.length() == 5 && isUsMcc(s.substring(0, 3))) {
            return s.substring(0, 3) + "0" + s.substring(3);
        }
        return s;
    }

    private static String extractMcc(String plmn) {
        if (plmn == null) return "";
        String s = plmn.replaceAll("[^0-9]", "");
        return s.length() >= 3 ? s.substring(0, 3) : "";
    }

    private static boolean isUsMcc(String mcc) {
        return "310".equals(mcc) || "311".equals(mcc) || "312".equals(mcc)
                || "313".equals(mcc) || "314".equals(mcc) || "315".equals(mcc) || "316".equals(mcc);
    }

    private static boolean isTestMcc(String mcc) {
        return "001".equals(mcc) || "901".equals(mcc) || "999".equals(mcc) || "000".equals(mcc);
    }

    private static int ratSortPriority(String ratShort) {
        if ("LTE".equals(ratShort)) return 0;
        if ("NR".equals(ratShort)) return 1;
        if ("WCDMA".equals(ratShort)) return 2;
        if ("GSM".equals(ratShort)) return 3;
        return 4;
    }

    private void markTrustedLocked(CellSample s) {
        String key = s.towerKey();
        BaselineTower bt = baseline.get(key);
        if (bt == null) {
            bt = createBaselineFromSample(s);
            baseline.put(key, bt);
            trimBaselineLocked();
        }
        bt.trusted = true;
        bt.lastScore = 0;
        bt.lastReason = "Trusted by user";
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
            activeCsvWriter.write("WigleWifi-1.4,appRelease=FIELDHUB-3.1.4,model=Android-CellGuard,"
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
        if (key.equals(lastLoggedKey) && (now - lastLoggedMs) < 30_000L && score < 55) return;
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

    // ---------- Persistence (v3 with Armed Zones + knownCellKeys + knownPciArfcns) ----------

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
                    JSONArray plmnArr = root.optJSONArray("plmns");
                    if (plmnArr != null) {
                        synchronized (trustedPlmns) {
                            for (int i = 0; i < plmnArr.length(); i++) {
                                String p = plmnArr.optString(i, "");
                                if (!p.isEmpty()) trustedPlmns.add(p);
                            }
                        }
                    }
                    JSONArray zoneArr = root.optJSONArray("zones");
                    if (zoneArr != null) {
                        synchronized (safeZones) {
                            safeZones.clear();
                            for (int i = 0; i < zoneArr.length(); i++) {
                                JSONObject zo = zoneArr.optJSONObject(i);
                                if (zo == null) continue;
                                SafeZone z = new SafeZone();
                                z.label = zo.optString("lbl", "Home Zone");
                                z.hasGps = zo.optBoolean("hg", zo.optDouble("lat", 0.0) != 0.0);
                                z.lat = zo.optDouble("lat", 0.0);
                                z.lon = zo.optDouble("lon", 0.0);
                                z.radiusMeters = (float) zo.optDouble("rad", 500.0);
                                z.createdMs = zo.optLong("ts", 0L);
                                z.armed = zo.optBoolean("armed", true);
                                z.learnUntilMs = zo.optLong("lu", 0L);
                                JSONArray ck = zo.optJSONArray("ck");
                                if (ck != null) {
                                    for (int j = 0; j < ck.length(); j++) {
                                        String v = ck.optString(j, "");
                                        if (!v.isEmpty()) z.knownCellKeys.add(v);
                                    }
                                }
                                JSONArray pk = zo.optJSONArray("pk");
                                if (pk != null) {
                                    for (int j = 0; j < pk.length(); j++) {
                                        String v = pk.optString(j, "");
                                        if (!v.isEmpty()) z.knownPciArfcns.add(v);
                                    }
                                }
                                safeZones.add(z);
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
            JSONArray plmnArr = new JSONArray();
            synchronized (trustedPlmns) {
                for (String p : trustedPlmns) plmnArr.put(p);
            }
            JSONArray zoneArr = new JSONArray();
            synchronized (safeZones) {
                for (SafeZone z : safeZones) {
                    JSONObject zo = new JSONObject();
                    zo.put("lbl", z.label);
                    zo.put("hg", z.hasGps);
                    zo.put("lat", z.lat);
                    zo.put("lon", z.lon);
                    zo.put("rad", z.radiusMeters);
                    zo.put("ts", z.createdMs);
                    zo.put("armed", z.armed);
                    zo.put("lu", z.learnUntilMs);
                    JSONArray ck = new JSONArray();
                    for (String k : z.knownCellKeys) ck.put(k);
                    zo.put("ck", ck);
                    JSONArray pk = new JSONArray();
                    for (String k : z.knownPciArfcns) pk.put(k);
                    zo.put("pk", pk);
                    zoneArr.put(zo);
                }
            }
            JSONObject root = new JSONObject();
            root.put("version", 3);
            root.put("towers", arr);
            root.put("plmns", plmnArr);
            root.put("zones", zoneArr);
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
        try { locationManager.removeUpdates(bgLocationListener); } catch (Exception ignored) {}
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

    private static String formatShortDuration(long sec) {
        if (sec >= 60) {
            long m = sec / 60;
            long s = sec % 60;
            return String.format(Locale.US, "%dm %02ds", m, s);
        }
        return sec + "s";
    }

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

    private static String normalizeMncForKey(String mnc) {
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
