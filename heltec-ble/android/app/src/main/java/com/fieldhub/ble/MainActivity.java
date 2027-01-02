package com.fieldhub.ble;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.button.MaterialButton;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * FIELDHUB v3.1.2 companion app for standalone Heltec WiFi LoRa 32 V4.3 R2.
 * Hosts OLED turquoise-cyan on black Matrix UI in authentic ProFont, Flipper-Zero-style
 * interactive Heltec V4.3 R2 board + live OLED widget, flashing FLOCK/LPRD proximity alarm
 * banner, Non-Root Android Cell Guard (IMSI-catcher heuristic monitor with background service
 * & notifications), 4-digit OLED Pairing PIN unlock, concurrent NimBLE scanning, Multi-Session
 * Regional Wardrive Atlas, built-in PCAP Packet Viewer, and Live CANBus Monitor.
 */
public class MainActivity extends AppCompatActivity
        implements FieldhubBleManager.Listener, CellSentinelEngine.Listener {

    private static final int REQ_BLE_PERMS = 101;
    private static final int REQ_LOC_WARDRIVE = 102;
    private static final int REQ_LOC_GPS_ONLY = 103;
    private static final int REQ_CELL_GUARD = 104;

    // Mirror of Heltec firmware top-level OLED categories for instant offline & online sync
    private static final String[] BOARD_CAT_IDS = {
            "wardriver", "wifi", "bluetooth", "portals", "macs", "macros", "canbus", "lora", "system"
    };
    private static final String[] BOARD_CAT_LABELS = {
            "WarDriver", "WiFi", "Bluetooth", "Portals", "MACs", "Macros", "CANBus", "LoRa RNS", "System"
    };
    private static final String[] BOARD_CAT_ICONS = {
            "wardriver", "wifi", "bluetooth", "portal", "mac", "macro", "canbus", "lora", "system"
    };
    private static final int[] BOARD_CAT_TABS = { 0, 0, 0, 0, 0, 0, 0, 2, 4 };

    private FieldhubBleManager ble;
    private CellSentinelEngine cellEngine;
    private ActivityResultLauncher<String[]> openCellIdPicker;

    private TextView tvConnBadge;
    private TextView tvSubStatus;
    private MaterialButton btnBoardMode;
    private MaterialButton btnReconnect;
    private MaterialButton btnStopAll;
    private BottomNavigationView bottomNav;

    // Persistent Flashing FLOCK / ALPR / LPRD Proximity Alarm views + controller
    private View flockAlertBanner;
    private TextView tvFlockTitle;
    private TextView tvFlockDetail;
    private MaterialButton btnFlockMute;
    private FlockAlarmController flockAlarm;

    // Persistent Flashing Non-Root Cell Guard (IMSI-Catcher Anomaly) Banner views
    private View cellAlertBanner;
    private TextView tvCellAlertTitle;
    private TextView tvCellAlertDetail;
    private MaterialButton btnCellInspect;
    private MaterialButton btnCellTrust;
    private MaterialButton btnCellMute;

    // Flipper-style interactive Heltec V4.3 R2 Board + Live OLED views
    private HeltecBoardView heltecBoardView;
    private TextView tvOledPath;
    private FieldhubModels.UiSyncState lastUiState = new FieldhubModels.UiSyncState();
    private int localBoardCatIdx = 0;
    private boolean suppressNavSync = false;

    // 4-digit OLED Pairing PIN dialog state
    private AlertDialog authPinDialog;
    private EditText etAuthPin;
    private TextView tvAuthPinError;

    private ConsoleFragment consoleFragment;
    private MapFragment mapFragment;
    private Fragment reticulumFragment;
    private Fragment capturesFragment;
    private Fragment telemetryFragment;
    private Fragment activeFragment;

    private FieldhubModels.DeviceStatus lastDeviceStatus = new FieldhubModels.DeviceStatus();
    private FieldhubModels.PhoneGpsState lastPhoneGps = new FieldhubModels.PhoneGpsState();
    private FieldhubModels.LoggingState lastLogging = new FieldhubModels.LoggingState();
    private int lastBtCountdownSec = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        openCellIdPicker = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(), this::handleOpenCellIdPicked);
        setContentView(R.layout.activity_main);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main_root), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        ble = FieldhubBleManager.get(this);
        cellEngine = CellSentinelEngine.get(this);
        tvConnBadge = findViewById(R.id.tv_conn_badge);
        tvSubStatus = findViewById(R.id.tv_sub_status);
        btnBoardMode = findViewById(R.id.btn_board_mode);
        btnReconnect = findViewById(R.id.btn_reconnect);
        btnStopAll = findViewById(R.id.btn_stop_all);

        flockAlertBanner = findViewById(R.id.flock_alert_banner);
        tvFlockTitle = findViewById(R.id.tv_flock_title);
        tvFlockDetail = findViewById(R.id.tv_flock_detail);
        btnFlockMute = findViewById(R.id.btn_flock_mute);
        flockAlarm = new FlockAlarmController(this, this::renderFlockBanner);
        btnFlockMute.setOnClickListener(v -> {
            boolean nextMute = !flockAlarm.isMuted();
            flockAlarm.setMutedLocal(nextMute);
            if (ble.isLinked()) {
                ble.sendControl("fh flock_mute " + (nextMute ? "1" : "0"));
            }
            Toast.makeText(this,
                    nextMute ? "Muted LED + Radar SFX (OLED stays active)" : "Unmuted Flock Alarm",
                    Toast.LENGTH_SHORT).show();
        });

        cellAlertBanner = findViewById(R.id.cell_alert_banner);
        tvCellAlertTitle = findViewById(R.id.tv_cell_alert_title);
        tvCellAlertDetail = findViewById(R.id.tv_cell_alert_detail);
        btnCellInspect = findViewById(R.id.btn_cell_inspect);
        btnCellTrust = findViewById(R.id.btn_cell_trust);
        MaterialButton btnCellAirplane = findViewById(R.id.btn_cell_airplane);
        btnCellMute = findViewById(R.id.btn_cell_mute);
        btnCellInspect.setOnClickListener(v -> openCellSentinelDialog());
        btnCellTrust.setOnClickListener(v -> {
            String msg = cellEngine.approveFlaggedCells();
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        });
        btnCellAirplane.setOnClickListener(v -> CellSentinelDialog.openAirplaneModeSettings(this));
        btnCellMute.setOnClickListener(v -> {
            boolean next = !cellEngine.isMuted();
            cellEngine.setMuted(next);
            Toast.makeText(this, next ? "Cell Guard audio muted" : "Cell Guard audio unmuted", Toast.LENGTH_SHORT).show();
        });

        heltecBoardView = findViewById(R.id.heltec_board_view);
        tvOledPath = findViewById(R.id.tv_oled_path);

        heltecBoardView.setOnBoardActionListener(new HeltecBoardView.OnBoardActionListener() {
            @Override
            public void onStep(int dir) {
                handleBoardStep(dir);
            }

            @Override
            public void onSelect() {
                handleBoardSelect();
            }

            @Override
            public void onBack() {
                handleBoardBack();
            }
        });

        btnBoardMode.setOnClickListener(v -> {
            boolean nextCompact = !heltecBoardView.isCompactMode();
            heltecBoardView.setCompactMode(nextCompact);
            btnBoardMode.setText(nextCompact ? "BOARD" : "SLIM");
        });

        findViewById(R.id.btn_oled_prev).setOnClickListener(v -> handleBoardStep(-1));
        findViewById(R.id.btn_oled_ok).setOnClickListener(v -> handleBoardSelect());
        findViewById(R.id.btn_oled_next).setOnClickListener(v -> handleBoardStep(1));
        findViewById(R.id.btn_oled_back).setOnClickListener(v -> handleBoardBack());

        btnReconnect.setOnClickListener(v -> ensurePermsAndConnect(true));
        btnStopAll.setOnClickListener(v -> {
            if (flockAlarm != null) flockAlarm.clearNow();
            ble.stopAllScans();
            Toast.makeText(this, "Stopped scan / CANBus / logging", Toast.LENGTH_SHORT).show();
        });

        if (savedInstanceState == null) {
            consoleFragment = new ConsoleFragment();
            mapFragment = new MapFragment();
            reticulumFragment = new ReticulumFragment();
            capturesFragment = new CapturesFragment();
            telemetryFragment = new TelemetryFragment();
            getSupportFragmentManager().beginTransaction()
                    .add(R.id.fragment_container, telemetryFragment, "telemetry").hide(telemetryFragment)
                    .add(R.id.fragment_container, capturesFragment, "captures").hide(capturesFragment)
                    .add(R.id.fragment_container, reticulumFragment, "reticulum").hide(reticulumFragment)
                    .add(R.id.fragment_container, mapFragment, "map").hide(mapFragment)
                    .add(R.id.fragment_container, consoleFragment, "console")
                    .commit();
            activeFragment = consoleFragment;
        } else {
            Fragment c = getSupportFragmentManager().findFragmentByTag("console");
            consoleFragment = (c instanceof ConsoleFragment) ? (ConsoleFragment) c : new ConsoleFragment();
            Fragment m = getSupportFragmentManager().findFragmentByTag("map");
            mapFragment = (m instanceof MapFragment) ? (MapFragment) m : new MapFragment();
            reticulumFragment = getSupportFragmentManager().findFragmentByTag("reticulum");
            capturesFragment = getSupportFragmentManager().findFragmentByTag("captures");
            telemetryFragment = getSupportFragmentManager().findFragmentByTag("telemetry");
            if (reticulumFragment == null) reticulumFragment = new ReticulumFragment();
            if (capturesFragment == null) capturesFragment = new CapturesFragment();
            if (telemetryFragment == null) telemetryFragment = new TelemetryFragment();
            activeFragment = consoleFragment;
            for (Fragment f : new Fragment[]{consoleFragment, mapFragment, reticulumFragment, capturesFragment, telemetryFragment}) {
                if (f.isAdded() && !f.isHidden()) {
                    activeFragment = f;
                    break;
                }
            }
        }

        bottomNav = findViewById(R.id.bottom_nav);
        bottomNav.setOnItemSelectedListener(item -> {
            int id = item.getItemId();
            if (id == R.id.nav_console) {
                switchFragment(consoleFragment);
                if (!suppressNavSync && ble.isLinked()) {
                    ble.sendUiNav(consoleFragment.getActiveCategoryId(), -1);
                }
                return true;
            } else if (id == R.id.nav_map) {
                switchFragment(mapFragment);
                if (!suppressNavSync && ble.isLinked()) {
                    ble.sendUiToast("Wardrive Map");
                }
                return true;
            } else if (id == R.id.nav_reticulum) {
                switchFragment(reticulumFragment);
                if (ble.isLinked()) {
                    ble.sendControl("fh net");
                    ble.sendControl("fh watchlist");
                    if (!suppressNavSync) ble.sendUiNav("lora", -1);
                }
                return true;
            } else if (id == R.id.nav_captures) {
                switchFragment(capturesFragment);
                ble.refreshLocalFiles();
                if (ble.isLinked()) {
                    ble.sendControl("fh files");
                    if (!suppressNavSync) ble.sendUiToast("Viewing Captures");
                }
                return true;
            } else if (id == R.id.nav_telemetry) {
                switchFragment(telemetryFragment);
                if (ble.isLinked()) {
                    ble.sendControl("fh status");
                    if (!suppressNavSync) ble.sendUiNav("system", -1);
                }
                return true;
            }
            return false;
        });

        handleNotificationIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleNotificationIntent(intent);
    }

    private void handleNotificationIntent(Intent intent) {
        if (intent != null && intent.getBooleanExtra(WardriveForegroundService.EXTRA_OPEN_CELL_GUARD, false)) {
            intent.removeExtra(WardriveForegroundService.EXTRA_OPEN_CELL_GUARD);
            if (tvSubStatus != null) {
                tvSubStatus.post(this::openCellSentinelDialog);
            }
        }
    }

    private void switchFragment(Fragment target) {
        if (target == activeFragment) return;
        getSupportFragmentManager().beginTransaction()
                .hide(activeFragment)
                .show(target)
                .commit();
        activeFragment = target;
    }

    /** Open any local Wardrive CSV directly on the Map Overlay tab. */
    public void openCsvOnMap(File csvFile) {
        if (csvFile == null || !csvFile.exists() || mapFragment == null) return;
        if (bottomNav != null) {
            bottomNav.setSelectedItemId(R.id.nav_map);
        } else {
            switchFragment(mapFragment);
        }
        mapFragment.loadCsvFile(csvFile);
    }

    /** Switch to the Map tab and plot observed Non-Root Cell Guard towers & anomalies. */
    public void openCellPointsOnMap() {
        if (mapFragment == null) return;
        if (bottomNav != null) {
            bottomNav.setSelectedItemId(R.id.nav_map);
        } else {
            switchFragment(mapFragment);
        }
        mapFragment.loadCellPoints(cellEngine.getObservedMapPoints());
    }

    public void openCellSentinelDialog() {
        if (isFinishing() || isDestroyed()) return;
        CellSentinelDialog.show(this, this);
    }

    public void launchOpenCellIdPicker() {
        if (openCellIdPicker != null) {
            openCellIdPicker.launch(new String[]{"text/csv", "text/comma-separated-values", "text/plain", "*/*"});
        }
    }

    private void handleOpenCellIdPicked(Uri uri) {
        if (uri == null) return;
        Toast.makeText(this, "Importing OpenCelliD CSV in background...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try (InputStream is = getContentResolver().openInputStream(uri)) {
                if (is == null) return;
                int count = cellEngine.importOpenCellIdCsv(is);
                runOnUiThread(() -> Toast.makeText(this,
                        "Indexed " + count + " OpenCelliD towers locally", Toast.LENGTH_LONG).show());
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this,
                        "OpenCelliD import error: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }, "fieldhub-opencellid").start();
    }

    public void requestPermissionsAndStartCellGuard() {
        if (!cellEngine.isModemAvailable()) {
            Toast.makeText(this, "No cellular modem detected on this device", Toast.LENGTH_LONG).show();
            return;
        }
        boolean locOk = hasFineLocation();
        boolean phoneOk = checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED;
        boolean notifOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        if (locOk && phoneOk && notifOk) {
            cellEngine.start();
            return;
        }
        List<String> req = new ArrayList<>();
        if (!locOk) {
            req.add(Manifest.permission.ACCESS_FINE_LOCATION);
            req.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        if (!phoneOk) req.add(Manifest.permission.READ_PHONE_STATE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notifOk) {
            req.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        requestPermissions(req.toArray(new String[0]), REQ_CELL_GUARD);
    }

    public void requestLocationAndStartWardrive() {
        if (hasFineLocation()) {
            ble.startPhoneWardrive();
            return;
        }
        requestLocationPerms(REQ_LOC_WARDRIVE);
    }

    public void requestLocationAndEnablePhoneGps() {
        if (hasFineLocation()) {
            ble.setManualPhoneGps(true);
            return;
        }
        requestLocationPerms(REQ_LOC_GPS_ONLY);
    }

    private boolean hasFineLocation() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void requestLocationPerms(int reqCode) {
        List<String> req = new ArrayList<>();
        req.add(Manifest.permission.ACCESS_FINE_LOCATION);
        req.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            req.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        requestPermissions(req.toArray(new String[0]), reqCode);
    }

    @Override
    protected void onStart() {
        super.onStart();
        ble.addListener(this);
        if (cellEngine != null) cellEngine.addListener(this);
        ensurePermsAndConnect(false);
    }

    @Override
    protected void onStop() {
        ble.removeListener(this);
        if (cellEngine != null) cellEngine.removeListener(this);
        super.onStop();
    }

    @Override
    public void onCellGuardUpdated(CellSentinelEngine.Snapshot snap) {
        if (cellAlertBanner == null || tvCellAlertTitle == null || tvCellAlertDetail == null || btnCellMute == null) {
            return;
        }
        if (!snap.alertActive) {
            cellAlertBanner.setVisibility(View.GONE);
            return;
        }
        cellAlertBanner.setVisibility(View.VISIBLE);
        int bgColor = snap.flashInverted
                ? ContextCompat.getColor(this, R.color.fh_red)
                : ContextCompat.getColor(this, R.color.fh_terminal_bg);
        int titleColor = snap.flashInverted
                ? android.graphics.Color.WHITE
                : ContextCompat.getColor(this, R.color.fh_amber);
        cellAlertBanner.setBackgroundColor(bgColor);
        tvCellAlertTitle.setTextColor(titleColor);
        tvCellAlertTitle.setText((snap.muted ? "[MUTED] " : "") + snap.alertHeadline);
        tvCellAlertDetail.setText(snap.alertDetail + " · " + snap.alertHoldRemSec + "s");
        btnCellMute.setText(snap.muted ? "UNMUTE" : "MUTE");
    }

    private void ensurePermsAndConnect(boolean force) {
        boolean scanOk = checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED;
        boolean connOk = checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        if (!scanOk || !connOk) {
            requestPermissions(new String[]{
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT
            }, REQ_BLE_PERMS);
            return;
        }
        if (force) ble.forceReconnect();
        else ble.start();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_BLE_PERMS) {
            for (int r : grantResults) {
                if (r != PackageManager.PERMISSION_GRANTED) {
                    tvConnBadge.setText("No Perm");
                    tvConnBadge.setTextColor(ContextCompat.getColor(this, R.color.fh_red));
                    tvSubStatus.setText("Grant Nearby Devices permission in Settings");
                    return;
                }
            }
            ble.start();
        } else if (requestCode == REQ_LOC_WARDRIVE) {
            if (hasFineLocation()) {
                ble.startPhoneWardrive();
            } else {
                Toast.makeText(this, "Fine Location permission is required for Phone GPS wardriving", Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_LOC_GPS_ONLY) {
            if (hasFineLocation()) {
                ble.setManualPhoneGps(true);
            } else {
                Toast.makeText(this, "Fine Location permission denied", Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == REQ_CELL_GUARD) {
            if (cellEngine.hasRequiredPermissions()) {
                cellEngine.start();
            } else {
                Toast.makeText(this, "Grant Fine Location + Phone permissions for Cell Guard", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void handleBoardStep(int dir) {
        if (ble.isLinked() && ble.isSessionAuthed()) {
            ble.sendUiStep(dir);
            return;
        }
        // Offline / preview lockstep: swipe or step categories on the virtual Heltec OLED & APK
        int n = BOARD_CAT_IDS.length;
        localBoardCatIdx = (localBoardCatIdx + (dir >= 0 ? 1 : -1) + n) % n;
        applyLocalBoardIndex(localBoardCatIdx, true);
    }

    private void handleBoardSelect() {
        if (ble.isLinked() && ble.isSessionAuthed()) {
            ble.sendUiSelect();
            return;
        }
        applyLocalBoardIndex(localBoardCatIdx, true);
    }

    private void handleBoardBack() {
        if (ble.isLinked() && ble.isSessionAuthed()) {
            ble.sendUiBack();
            return;
        }
        if (bottomNav != null && bottomNav.getSelectedItemId() != R.id.nav_console) {
            bottomNav.setSelectedItemId(R.id.nav_console);
        }
    }

    /** Called by ConsoleFragment when user taps a category pill so virtual Heltec OLED slides in lockstep. */
    public void syncBoardFromLocalCategory(String catId) {
        if (catId == null) return;
        for (int i = 0; i < BOARD_CAT_IDS.length; i++) {
            if (BOARD_CAT_IDS[i].equals(catId)) {
                localBoardCatIdx = i;
                applyLocalBoardIndex(i, false);
                return;
            }
        }
    }

    private void applyLocalBoardIndex(int idx, boolean switchApkPage) {
        if (idx < 0 || idx >= BOARD_CAT_IDS.length) return;
        FieldhubModels.UiSyncState u = new FieldhubModels.UiSyncState();
        u.cat = idx;
        u.catCount = BOARD_CAT_IDS.length;
        u.catId = BOARD_CAT_IDS[idx];
        u.catLabel = BOARD_CAT_LABELS[idx];
        u.item = BOARD_CAT_LABELS[idx];
        u.icon = BOARD_CAT_ICONS[idx];
        u.tab = BOARD_CAT_TABS[idx];
        u.subLine = ble.isLinked() ? "Tap:Next  Hold:Open" : "Preview · Pair Heltec BLE";
        lastUiState = u;
        refreshBoardWidget();

        if (switchApkPage) {
            int targetNavId = R.id.nav_console;
            if (u.tab == 2) targetNavId = R.id.nav_reticulum;
            else if (u.tab == 4) targetNavId = R.id.nav_telemetry;
            if (bottomNav != null && bottomNav.getSelectedItemId() != targetNavId) {
                suppressNavSync = true;
                bottomNav.setSelectedItemId(targetNavId);
                suppressNavSync = false;
            }
            if (targetNavId == R.id.nav_console && consoleFragment != null) {
                consoleFragment.selectCategoryFromBoard(u.catId);
            }
        }
    }

    private void refreshBoardWidget() {
        if (heltecBoardView == null) return;
        boolean linked = ble != null && ble.isLinked() && ble.isSessionAuthed();
        boolean scanning = lastLogging.wardriveActive
                || (lastDeviceStatus.scan != null && !lastDeviceStatus.scan.isEmpty());
        heltecBoardView.updateOledState(lastUiState, linked, lastDeviceStatus.batPct,
                scanning, lastDeviceStatus.canActive);

        if (tvOledPath != null && lastUiState != null) {
            String catLbl = "CAN Bus".equals(lastUiState.catLabel) ? "CANBus" : lastUiState.catLabel;
            String pathText = lastUiState.inSub
                    ? String.format(Locale.US, "OLED · %s (%d/%d)%s",
                    catLbl, lastUiState.sub + 1, Math.max(1, lastUiState.subCount),
                    lastUiState.stealth ? " · STEALTH" : "")
                    : String.format(Locale.US, "OLED · %s (%d/%d)%s",
                    catLbl, lastUiState.cat + 1, Math.max(1, lastUiState.catCount),
                    lastUiState.stealth ? " · STEALTH" : "");
            if (lastUiState.toast != null && !lastUiState.toast.isEmpty()) {
                tvOledPath.setText(pathText + " · [" + lastUiState.toast + "]");
                tvOledPath.setTextColor(ContextCompat.getColor(this, R.color.fh_amber));
            } else {
                tvOledPath.setText(pathText);
                tvOledPath.setTextColor(ContextCompat.getColor(this, R.color.fh_text_muted));
            }
        }
    }

    @Override
    public void onUiSynced(FieldhubModels.UiSyncState u) {
        if (u == null) return;
        lastUiState = u;
        for (int i = 0; i < BOARD_CAT_IDS.length; i++) {
            if (BOARD_CAT_IDS[i].equals(u.catId)) {
                localBoardCatIdx = i;
                break;
            }
        }
        refreshBoardWidget();

        // Bidirectional page mirror when driven by Heltec PRG button
        if ("board".equals(u.src) && u.seq > 0) {
            int targetNavId = R.id.nav_console;
            if (u.tab == 1) targetNavId = R.id.nav_map;
            else if (u.tab == 2) targetNavId = R.id.nav_reticulum;
            else if (u.tab == 3) targetNavId = R.id.nav_captures;
            else if (u.tab == 4) targetNavId = R.id.nav_telemetry;

            if (bottomNav != null && bottomNav.getSelectedItemId() != targetNavId) {
                suppressNavSync = true;
                bottomNav.setSelectedItemId(targetNavId);
                suppressNavSync = false;
            }
            if (targetNavId == R.id.nav_console && consoleFragment != null) {
                consoleFragment.selectCategoryFromBoard(u.catId);
            }
        }
    }

    @Override
    public void onAlertEvent(FieldhubModels.AlertEvent alert) {
        if (alert == null) return;
        triggerAlertHaptic(alert.type);
        if ("auth_4of4".equals(alert.type)) {
            new AlertDialog.Builder(this)
                    .setTitle(alert.title)
                    .setMessage("All 4 authentication handshake packets obtained!\n\n" + alert.detail)
                    .setPositiveButton("Awesome", null)
                    .show();
        } else if ("low_bat".equals(alert.type)) {
            new AlertDialog.Builder(this)
                    .setTitle(alert.title)
                    .setMessage(alert.detail)
                    .setPositiveButton("OK", null)
                    .show();
        } else {
            Toast.makeText(this, alert.title + " — " + alert.detail, Toast.LENGTH_LONG).show();
        }
    }

    private void triggerAlertHaptic(String type) {
        try {
            VibratorManager vm = getSystemService(VibratorManager.class);
            if (vm == null) return;
            Vibrator vib = vm.getDefaultVibrator();
            if (vib == null || !vib.hasVibrator()) return;
            if ("auth_4of4".equals(type)) {
                vib.vibrate(VibrationEffect.createWaveform(new long[]{0, 120, 80, 120, 80, 260}, -1));
            } else {
                vib.vibrate(VibrationEffect.createOneShot(180, VibrationEffect.DEFAULT_AMPLITUDE));
            }
        } catch (Exception ignored) {}
    }

    @Override
    public void onRemoteWardriveRequested(boolean start) {
        if (start) {
            requestLocationAndStartWardrive();
        } else {
            ble.stopAllScans();
        }
    }

    @Override
    public void onBtCountdownTick(int remainingSec) {
        lastBtCountdownSec = remainingSec;
        if (ble.getConnState() == FieldhubBleManager.ConnState.BT_PAUSED && tvConnBadge != null) {
            tvConnBadge.setText(remainingSec > 0 ? ("BT " + remainingSec + "s") : "BT Scan");
        }
    }

    @Override
    public void onFlockHit(String kind, String radio, String mac, String label,
                           int rssi, int hits, int holdSec, boolean muted) {
        if (flockAlarm != null) {
            flockAlarm.onFlockHit(kind, radio, mac, label, rssi, hits, holdSec, muted);
        }
    }

    @Override
    public void onFlockClear() {
        if (flockAlarm != null) {
            flockAlarm.clearNow();
        }
    }

    private void renderFlockBanner(boolean visible, boolean flashInverted, boolean muted,
                                   String kind, String radio, String mac, String label,
                                   int rssi, int hits, int remSec) {
        if (flockAlertBanner == null || tvFlockTitle == null || tvFlockDetail == null || btnFlockMute == null) return;
        if (!visible) {
            flockAlertBanner.setVisibility(View.GONE);
            if (heltecBoardView != null) {
                heltecBoardView.updateFlockOverlay(false, false, "", "");
            }
            return;
        }
        flockAlertBanner.setVisibility(View.VISIBLE);
        int bgColor = flashInverted
                ? ContextCompat.getColor(this, R.color.fh_red)
                : ContextCompat.getColor(this, R.color.fh_terminal_bg);
        int titleColor = flashInverted
                ? android.graphics.Color.WHITE
                : ContextCompat.getColor(this, R.color.fh_red);
        flockAlertBanner.setBackgroundColor(bgColor);
        tvFlockTitle.setTextColor(titleColor);

        String titlePrefix = muted ? "[MUTED · OLED ACTIVE] " : "!! FLOCK / LPRD NEARBY !! ";
        tvFlockTitle.setText(titlePrefix + kind + " (" + rssi + " dBm)");

        String idPart = (label != null && !label.isEmpty() && !label.equalsIgnoreCase(mac))
                ? (label + " · " + mac)
                : mac;
        String detailLine = String.format(Locale.US, "[%s] %s · Hits:%d · Drops in %ds",
                radio, idPart, hits, remSec);
        tvFlockDetail.setText(detailLine);
        btnFlockMute.setText(muted ? "UNMUTE" : "MUTE LED+SFX");

        if (heltecBoardView != null) {
            heltecBoardView.updateFlockOverlay(true, flashInverted, kind,
                    String.format(Locale.US, "[%s] %d dBm · %ds", radio, rssi, remSec));
        }
    }

    @Override
    protected void onDestroy() {
        if (flockAlarm != null) flockAlarm.release();
        dismissAuthDialog();
        super.onDestroy();
    }

    @Override
    public void onAuthRequired(String errorMsg) {
        if (isFinishing() || isDestroyed()) return;
        if (authPinDialog != null && authPinDialog.isShowing()) {
            if (tvAuthPinError != null && errorMsg != null && !errorMsg.isEmpty()) {
                tvAuthPinError.setTextColor(ContextCompat.getColor(this, R.color.fh_red));
                tvAuthPinError.setText(errorMsg);
                tvAuthPinError.setVisibility(View.VISIBLE);
                if (etAuthPin != null) {
                    etAuthPin.setText("");
                    etAuthPin.requestFocus();
                }
            }
            return;
        }

        float d = getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(ContextCompat.getColor(this, R.color.fh_surface));
        box.setPadding(Math.round(20 * d), Math.round(12 * d), Math.round(20 * d), Math.round(6 * d));

        TextView tvHint = new TextView(this);
        tvHint.setText("Enter the 4-digit pairing PIN displayed on the Heltec OLED screen:");
        tvHint.setTextSize(13);
        tvHint.setTypeface(OledFonts.profont(this));
        tvHint.setTextColor(ContextCompat.getColor(this, R.color.fh_text));
        box.addView(tvHint);

        etAuthPin = new EditText(this);
        etAuthPin.setHint("0000");
        etAuthPin.setHintTextColor(ContextCompat.getColor(this, R.color.fh_text_muted));
        etAuthPin.setTextColor(ContextCompat.getColor(this, R.color.fh_oled_glow));
        etAuthPin.setGravity(Gravity.CENTER);
        etAuthPin.setTextSize(28);
        etAuthPin.setTypeface(OledFonts.profont(this), Typeface.BOLD);
        etAuthPin.setLetterSpacing(0.35f);
        etAuthPin.setInputType(InputType.TYPE_CLASS_NUMBER);
        etAuthPin.setImeOptions(EditorInfo.IME_ACTION_DONE);
        etAuthPin.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});
        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        etLp.topMargin = Math.round(12 * d);
        etAuthPin.setLayoutParams(etLp);
        box.addView(etAuthPin);

        tvAuthPinError = new TextView(this);
        tvAuthPinError.setTextColor(ContextCompat.getColor(this, R.color.fh_red));
        tvAuthPinError.setTypeface(OledFonts.profont(this));
        tvAuthPinError.setTextSize(12);
        tvAuthPinError.setGravity(Gravity.CENTER);
        tvAuthPinError.setPadding(0, Math.round(6 * d), 0, 0);
        if (errorMsg != null && !errorMsg.isEmpty()) {
            tvAuthPinError.setText(errorMsg);
            tvAuthPinError.setVisibility(View.VISIBLE);
        } else {
            tvAuthPinError.setVisibility(View.GONE);
        }
        box.addView(tvAuthPinError);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("FIELDHUB Pairing Lock")
                .setView(box)
                .setCancelable(false)
                .setPositiveButton("Unlock", null)
                .setNegativeButton("Disconnect", (dg, w) -> {
                    ble.stop();
                    dismissAuthDialog();
                })
                .create();

        Runnable submitPin = () -> {
            String pin = etAuthPin.getText() != null ? etAuthPin.getText().toString().trim() : "";
            if (pin.length() != 4) {
                tvAuthPinError.setText("Enter all 4 digits shown on the Heltec OLED");
                tvAuthPinError.setVisibility(View.VISIBLE);
                return;
            }
            tvAuthPinError.setText("Verifying PIN...");
            tvAuthPinError.setTextColor(ContextCompat.getColor(this, R.color.fh_amber));
            tvAuthPinError.setVisibility(View.VISIBLE);
            ble.submitAuthPin(pin);
        };

        etAuthPin.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitPin.run();
                return true;
            }
            return false;
        });

        dialog.setOnShowListener(dIf -> {
            Button btnOk = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (btnOk != null) {
                btnOk.setOnClickListener(v -> {
                    tvAuthPinError.setTextColor(ContextCompat.getColor(this, R.color.fh_red));
                    submitPin.run();
                });
            }
            etAuthPin.requestFocus();
        });

        authPinDialog = dialog;
        dialog.show();
    }

    @Override
    public void onAuthUnlocked() {
        dismissAuthDialog();
        refreshBoardWidget();
        Toast.makeText(this, "FIELDHUB unlocked", Toast.LENGTH_SHORT).show();
    }

    private void dismissAuthDialog() {
        if (authPinDialog != null) {
            try {
                if (authPinDialog.isShowing()) authPinDialog.dismiss();
            } catch (Exception ignored) {}
            authPinDialog = null;
        }
        etAuthPin = null;
        tvAuthPinError = null;
    }

    @Override
    public void onConnectionChanged(FieldhubBleManager.ConnState state, String detail) {
        if (state != FieldhubBleManager.ConnState.CONNECTED && state != FieldhubBleManager.ConnState.WIFI_BRIDGE) {
            dismissAuthDialog();
            if (flockAlarm != null) flockAlarm.clearNow();
        }
        int color;
        String badge;
        switch (state) {
            case CONNECTED:
                if (ble.isSessionAuthed()) {
                    badge = "BLE OK";
                    color = R.color.fh_green;
                } else {
                    badge = "LOCKED";
                    color = R.color.fh_amber;
                }
                btnReconnect.setText("Re-link");
                break;
            case WIFI_BRIDGE:
                badge = ble.isSessionAuthed() ? "WiFi BT" : "WiFi PIN";
                color = ble.isSessionAuthed() ? R.color.fh_green : R.color.fh_amber;
                btnReconnect.setText("BLE");
                break;
            case BT_PAUSED:
                badge = lastBtCountdownSec > 0 ? ("BT " + lastBtCountdownSec + "s") : "BT Scan";
                color = R.color.fh_amber;
                btnReconnect.setText("Scan");
                break;
            case CONNECTING:
                badge = "Linking";
                color = R.color.fh_primary;
                break;
            case ERROR:
                badge = "Error";
                color = R.color.fh_red;
                break;
            default:
                badge = "Scanning";
                color = R.color.fh_amber;
                break;
        }
        tvConnBadge.setText(badge);
        tvConnBadge.setTextColor(ContextCompat.getColor(this, color));
        if (!ble.isLinked() || !ble.isSessionAuthed()) {
            tvSubStatus.setText(detail);
        } else {
            renderSubStatus();
        }
        refreshBoardWidget();
    }

    @Override
    public void onStatusUpdated(FieldhubModels.DeviceStatus s) {
        lastDeviceStatus = s;
        renderSubStatus();
        refreshBoardWidget();
    }

    @Override
    public void onPhoneGpsUpdated(FieldhubModels.PhoneGpsState gps) {
        lastPhoneGps = gps;
        renderSubStatus();
    }

    @Override
    public void onLoggingUpdated(FieldhubModels.LoggingState logging) {
        lastLogging = logging;
        renderSubStatus();
        refreshBoardWidget();
    }

    private void renderSubStatus() {
        if (!ble.isLinked()) return;
        FieldhubModels.DeviceStatus s = lastDeviceStatus;
        StringBuilder sb = new StringBuilder();
        if (lastLogging.wardriveActive) {
            sb.append("Wardrive (").append(lastLogging.wardriveLoggedAps).append(" APs)");
        } else if (s.canActive) {
            sb.append("CANBus ").append(s.canKbps).append("k (").append(s.counts.canIds).append(" IDs, ").append(s.counts.canFps).append("fps)");
        } else {
            sb.append(s.scan.isEmpty() ? "Idle" : s.scan);
            if (s.counts.ap > 0 || s.counts.ble > 0 || s.counts.auth4 > 0) {
                sb.append(" [AP:").append(s.counts.ap)
                        .append(" BT:").append(s.counts.ble);
                if (s.counts.auth4 > 0) sb.append(" 4/4:").append(s.counts.auth4);
                sb.append("]");
            }
        }
        if (s.batPct >= 0) {
            sb.append(" · ").append(s.batPct).append("%");
            if (s.batMv > 0) sb.append(String.format(Locale.US, " (%.2fV)", s.batMv / 1000.0));
        }
        sb.append(" · ");
        if (lastPhoneGps.active) {
            if (lastPhoneGps.hasFix) {
                sb.append(String.format(Locale.US, "GPS ±%.0fm", lastPhoneGps.accuracy));
            } else {
                sb.append("GPS fix...");
            }
        } else if (s.gpsFix) {
            sb.append("Board GPS ").append(s.gpsSats).append("sat");
        } else {
            sb.append("GPS ready");
        }
        if (!s.rns.isEmpty()) sb.append(" · ").append(s.rns);
        tvSubStatus.setText(sb.toString());
    }

    @Override
    public void onToast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
