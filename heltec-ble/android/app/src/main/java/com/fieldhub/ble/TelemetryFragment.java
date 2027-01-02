package com.fieldhub.ble;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;

import java.util.Locale;

/**
 * Phone GPS & Heltec Hardware Telemetry tab:
 * - Primary Phone GNSS status, coordinates, Maps launch, and Phone-GPS Wardriving controls
 *   (no external GPS module needed on the Heltec board)
 * - Heltec V4.3 R2 hardware telemetry (battery, heap, PSRAM, active scan, BT timer, uptime, optional onboard GNSS)
 * - Optional Wi-Fi STA join/off for Reticulum UDP bridging when Wi-Fi scanning is idle
 */
public class TelemetryFragment extends Fragment
        implements FieldhubBleManager.Listener, CellSentinelEngine.Listener {

    private FieldhubBleManager ble;
    private CellSentinelEngine cellEngine;

    private Switch swPhoneGps;
    private Switch swStealthOled;
    private Switch swCellGuard;
    private boolean updatingGpsSwitch = false;
    private boolean updatingStealthSwitch = false;
    private boolean updatingCellSwitch = false;
    private TextView tvPhoneGpsStatus;
    private TextView tvPhoneGpsCoords;
    private TextView tvWardriveStats;
    private MaterialButton btnWardrive;

    private TextView tvCellStatus;
    private TextView tvCellDetails;
    private TextView tvCellHardening;
    private MaterialButton btnLockTower;
    private MaterialButton btnArmZone;

    private TextView tvHwStats;
    private EditText etWifiSsid;
    private EditText etWifiPass;

    private FieldhubModels.DeviceStatus currentStatus = new FieldhubModels.DeviceStatus();
    private FieldhubModels.PhoneGpsState currentPhoneGps = new FieldhubModels.PhoneGpsState();
    private FieldhubModels.LoggingState currentLogging = new FieldhubModels.LoggingState();
    private CellSentinelEngine.Snapshot currentCell = new CellSentinelEngine.Snapshot();

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        Context ctx = requireContext();
        ble = FieldhubBleManager.get(ctx);
        cellEngine = CellSentinelEngine.get(ctx);

        ScrollView scroll = new ScrollView(ctx);
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(10), dp(12), dp(16));
        scroll.addView(root);

        // Non-Root Android Cell Guard Card (works standalone in background, zero extra hardware)
        LinearLayout cellCard = card(ctx);
        cellCard.addView(sectionTitle(ctx, "Cell Guard · Armed Zone & LOCK Watchdog"));

        swCellGuard = new Switch(ctx);
        swCellGuard.setText("Run Cell Guard (Background Service + Notifications)");
        swCellGuard.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        swCellGuard.setPadding(0, dp(2), 0, dp(4));
        swCellGuard.setOnCheckedChangeListener((b, checked) -> {
            if (updatingCellSwitch) return;
            if (checked) {
                if (getActivity() instanceof MainActivity) {
                    ((MainActivity) getActivity()).requestPermissionsAndStartCellGuard();
                } else {
                    cellEngine.start();
                }
            } else {
                cellEngine.stop();
            }
        });
        cellCard.addView(swCellGuard);

        tvCellStatus = bodyText(ctx, "IDLE · Passive TelephonyManager heuristic monitor");
        tvCellStatus.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        cellCard.addView(tvCellStatus);

        tvCellDetails = bodyText(ctx, "Serving tower: --");
        tvCellDetails.setTypeface(OledFonts.profont(ctx));
        tvCellDetails.setTextSize(11.5f);
        cellCard.addView(tvCellDetails);

        tvCellHardening = bodyText(ctx, "");
        tvCellHardening.setTextSize(11f);
        tvCellHardening.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        cellCard.addView(tvCellHardening);

        LinearLayout cellBtns1 = new LinearLayout(ctx);
        cellBtns1.setOrientation(LinearLayout.HORIZONTAL);
        MaterialButton btnOpenCell = actionBtn(ctx, "Open Cell Guard", R.color.fh_primary);
        btnOpenCell.setOnClickListener(v -> CellSentinelDialog.show(
                ctx, (getActivity() instanceof MainActivity) ? (MainActivity) getActivity() : null));
        btnLockTower = actionBtn(ctx, "LOCK TOWER", R.color.fh_amber);
        btnLockTower.setOnClickListener(v -> {
            if (cellEngine.isTowerLockActive()) {
                cellEngine.unlockTower();
                Toast.makeText(ctx, "Tower Lock released", Toast.LENGTH_SHORT).show();
            } else {
                if (!cellEngine.isRunning() && getActivity() instanceof MainActivity) {
                    ((MainActivity) getActivity()).requestPermissionsAndStartCellGuard();
                }
                Toast.makeText(ctx, cellEngine.lockCurrentTower(), Toast.LENGTH_LONG).show();
            }
        });
        cellBtns1.addView(btnOpenCell);
        cellBtns1.addView(btnLockTower);
        cellCard.addView(cellBtns1);

        LinearLayout cellBtns2 = new LinearLayout(ctx);
        cellBtns2.setOrientation(LinearLayout.HORIZONTAL);
        btnArmZone = actionBtn(ctx, "Arm Zone", R.color.fh_green);
        btnArmZone.setOnClickListener(v -> {
            if (!cellEngine.isRunning() && getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).requestPermissionsAndStartCellGuard();
            }
            Toast.makeText(ctx, cellEngine.armCurrentZone(), Toast.LENGTH_LONG).show();
        });
        MaterialButton btnLearnZone = actionBtn(ctx, "Learn 15m", R.color.fh_surface_alt);
        btnLearnZone.setOnClickListener(v -> {
            if (!cellEngine.isRunning() && getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).requestPermissionsAndStartCellGuard();
            }
            Toast.makeText(ctx, cellEngine.startZoneLearning(15), Toast.LENGTH_LONG).show();
        });
        MaterialButton btn2gSettings = actionBtn(ctx, "2G / Cutoff", R.color.fh_surface_alt);
        btn2gSettings.setOnClickListener(v -> CellSentinelDialog.openMobileNetworkSettings(ctx));
        cellBtns2.addView(btnArmZone);
        cellBtns2.addView(btnLearnZone);
        cellBtns2.addView(btn2gSettings);
        cellCard.addView(cellBtns2);
        root.addView(cellCard);

        // Phone GPS & Wardrive card (primary)
        LinearLayout gpsCard = card(ctx);
        gpsCard.addView(sectionTitle(ctx, "Phone GPS & Wardriving (Local WiGLE CSV)"));

        swPhoneGps = new Switch(ctx);
        swPhoneGps.setText("Keep Phone GPS Active");
        swPhoneGps.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        swPhoneGps.setPadding(0, dp(2), 0, dp(4));
        swPhoneGps.setOnCheckedChangeListener((b, checked) -> {
            if (updatingGpsSwitch) return;
            if (checked) {
                if (getActivity() instanceof MainActivity) {
                    ((MainActivity) getActivity()).requestLocationAndEnablePhoneGps();
                } else {
                    ble.setManualPhoneGps(true);
                }
            } else {
                ble.setManualPhoneGps(false);
            }
        });
        gpsCard.addView(swPhoneGps);

        tvPhoneGpsStatus = bodyText(ctx, "Phone GPS standby (auto-starts during Wardrive)");
        gpsCard.addView(tvPhoneGpsStatus);

        tvPhoneGpsCoords = bodyText(ctx, "Lat / Lon: --");
        tvPhoneGpsCoords.setTypeface(Typeface.MONOSPACE);
        gpsCard.addView(tvPhoneGpsCoords);

        tvWardriveStats = bodyText(ctx, "Wardrive idle");
        tvWardriveStats.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        gpsCard.addView(tvWardriveStats);

        LinearLayout gpsBtns1 = new LinearLayout(ctx);
        gpsBtns1.setOrientation(LinearLayout.HORIZONTAL);
        btnWardrive = actionBtn(ctx, "Start Wardrive", R.color.fh_green);
        btnWardrive.setOnClickListener(v -> {
            if (currentLogging.wardriveActive) {
                ble.stopAllScans();
            } else if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).requestLocationAndStartWardrive();
            } else {
                ble.startPhoneWardrive();
            }
        });
        MaterialButton btnCopy = actionBtn(ctx, "Copy Coords", R.color.fh_surface_alt);
        btnCopy.setOnClickListener(v -> copyCoords());
        MaterialButton btnMaps = actionBtn(ctx, "Maps", R.color.fh_primary);
        btnMaps.setOnClickListener(v -> openInMaps());
        gpsBtns1.addView(btnWardrive);
        gpsBtns1.addView(btnCopy);
        gpsBtns1.addView(btnMaps);
        gpsCard.addView(gpsBtns1);
        root.addView(gpsCard);

        // Heltec Hardware telemetry + Stealth OLED & Field Profiles card
        LinearLayout hwCard = card(ctx);
        hwCard.addView(sectionTitle(ctx, "Heltec V4.3 R2 System & Stealth Controls"));

        swStealthOled = new Switch(ctx);
        swStealthOled.setText("Stealth OLED (blank display after 3s idle; PRG wakes)");
        swStealthOled.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        swStealthOled.setPadding(0, dp(2), 0, dp(6));
        swStealthOled.setOnCheckedChangeListener((b, checked) -> {
            if (!updatingStealthSwitch) ble.sendControl("fh stealth " + (checked ? "1" : "0"));
        });
        hwCard.addView(swStealthOled);

        tvHwStats = bodyText(ctx, "Waiting for device status...");
        tvHwStats.setTypeface(Typeface.MONOSPACE);
        hwCard.addView(tvHwStats);

        LinearLayout hwBtns = new LinearLayout(ctx);
        hwBtns.setOrientation(LinearLayout.HORIZONTAL);
        MaterialButton btnRefresh = actionBtn(ctx, "Refresh Status", R.color.fh_surface_alt);
        btnRefresh.setOnClickListener(v -> ble.sendControl("fh status"));
        MaterialButton btnProfiles = actionBtn(ctx, "Field Profiles", R.color.fh_primary);
        btnProfiles.setOnClickListener(v -> FieldProfilesManager.showPicker(
                ctx, ble, (getActivity() instanceof MainActivity) ? (MainActivity) getActivity() : null));
        hwBtns.addView(btnRefresh);
        hwBtns.addView(btnProfiles);
        hwCard.addView(hwBtns);
        root.addView(hwCard);

        // Optional Wi-Fi STA card for Reticulum UDP
        LinearLayout wifiCard = card(ctx);
        wifiCard.addView(sectionTitle(ctx, "Optional Wi-Fi STA (Reticulum UDP Bridge)"));
        TextView wifiHint = bodyText(ctx,
                "Join a local Wi-Fi AP to allow Reticulum UDP peer discovery when Marauder Wi-Fi scans are idle. Wi-Fi scans automatically suspend UDP.");
        wifiHint.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        wifiCard.addView(wifiHint);

        etWifiSsid = darkEdit(ctx, "Wi-Fi SSID", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        wifiCard.addView(etWifiSsid);
        etWifiPass = darkEdit(ctx, "Wi-Fi Password (optional)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        wifiCard.addView(etWifiPass);

        LinearLayout wifiBtns = new LinearLayout(ctx);
        wifiBtns.setOrientation(LinearLayout.HORIZONTAL);
        MaterialButton btnJoin = actionBtn(ctx, "Join Wi-Fi", R.color.fh_primary);
        btnJoin.setOnClickListener(v -> {
            String ssid = etWifiSsid.getText().toString().trim();
            String pass = etWifiPass.getText().toString();
            if (ssid.isEmpty()) {
                Toast.makeText(ctx, "Enter an SSID", Toast.LENGTH_SHORT).show();
                return;
            }
            ble.sendControl("fh wifi_join " + ssid + "|" + pass);
        });
        MaterialButton btnWifiOff = actionBtn(ctx, "Wi-Fi Off", R.color.fh_red);
        btnWifiOff.setOnClickListener(v -> ble.sendControl("fh wifi_off"));
        wifiBtns.addView(btnJoin);
        wifiBtns.addView(btnWifiOff);
        wifiCard.addView(wifiBtns);
        root.addView(wifiCard);

        return scroll;
    }

    @Override
    public void onStart() {
        super.onStart();
        if (ble != null) ble.addListener(this);
        if (cellEngine != null) cellEngine.addListener(this);
    }

    @Override
    public void onStop() {
        if (ble != null) ble.removeListener(this);
        if (cellEngine != null) cellEngine.removeListener(this);
        super.onStop();
    }

    @Override
    public void onCellGuardUpdated(CellSentinelEngine.Snapshot snap) {
        currentCell = snap;
        renderCellGuardCard();
    }

    private void renderCellGuardCard() {
        if (tvCellStatus == null || getContext() == null) return;
        Context ctx = getContext();

        updatingCellSwitch = true;
        swCellGuard.setChecked(currentCell.running);
        updatingCellSwitch = false;

        int lvlColor = R.color.fh_text_muted;
        if ("CRITICAL".equals(currentCell.threatLevel)) lvlColor = R.color.fh_red;
        else if ("ELEVATED".equals(currentCell.threatLevel)) lvlColor = R.color.fh_amber;
        else if ("LEARNING".equals(currentCell.threatLevel)) lvlColor = R.color.fh_primary;
        else if ("ARMED".equals(currentCell.threatLevel) || "CLEAR".equals(currentCell.threatLevel)) lvlColor = R.color.fh_green;

        String statusTxt = !currentCell.permMissing.isEmpty()
                ? currentCell.permMissing
                : String.format(Locale.US, "%s (%d/100) · %s",
                        currentCell.threatLevel, currentCell.threatScore, currentCell.statusSummary);
        tvCellStatus.setText(statusTxt);
        tvCellStatus.setTextColor(ContextCompat.getColor(ctx, lvlColor));

        if (btnLockTower != null) {
            btnLockTower.setText(currentCell.towerLockActive ? "UNLOCK TOWER" : "LOCK TOWER");
            OledFonts.styleOledButton(btnLockTower, ctx,
                    currentCell.towerLockActive
                            ? (currentCell.towerLockBreached ? R.color.fh_red : R.color.fh_amber)
                            : R.color.fh_primary);
        }
        if (btnArmZone != null) {
            btnArmZone.setText(currentCell.zoneArmed ? "Re-Arm Zone" : "Arm Zone");
        }

        if (currentCell.serving != null) {
            CellSentinelEngine.CellSample c = currentCell.serving;
            String lockLine = currentCell.towerLockActive
                    ? ("\nLOCKED: " + currentCell.lockedTowerSummary)
                    : "";
            tvCellDetails.setText(String.format(Locale.US,
                    "%s · %s (%s-%s)\nTAC:%d · CID:%d · PCI:%d · %d dBm · %d neighbor(s)%s",
                    c.rat,
                    currentCell.netCarrier.isEmpty() ? c.operatorName : currentCell.netCarrier,
                    c.mcc, c.mnc, c.tacOrLac, c.cellId, c.pciOrPsc, c.dbm, currentCell.neighbors.size(), lockLine));
        } else {
            tvCellDetails.setText(currentCell.running
                    ? "Waiting for modem CellInfo update..."
                    : "Standby · Zero extra hardware · Runs in background when enabled");
        }

        tvCellHardening.setText(String.format(Locale.US,
                "Zone: %s (%dc/%dp) · Baseline: %d · %s",
                currentCell.zoneArmed ? ("ARMED " + currentCell.safeZoneLabel)
                        : (currentCell.learningActive ? ("LEARN " + currentCell.learningRemSec + "s") : "Disarmed"),
                currentCell.zoneKnownCells, currentCell.zoneKnownPcis,
                currentCell.baselineCount, currentCell.allow2gStatus));
    }

    @Override
    public void onPhoneGpsUpdated(FieldhubModels.PhoneGpsState gps) {
        currentPhoneGps = gps;
        renderPhoneGpsCard();
    }

    @Override
    public void onLoggingUpdated(FieldhubModels.LoggingState logging) {
        currentLogging = logging;
        renderPhoneGpsCard();
    }

    private void renderPhoneGpsCard() {
        if (tvPhoneGpsStatus == null || getContext() == null) return;
        Context ctx = getContext();

        updatingGpsSwitch = true;
        swPhoneGps.setChecked(currentPhoneGps.active);
        updatingGpsSwitch = false;

        if (currentPhoneGps.active && currentPhoneGps.hasFix) {
            tvPhoneGpsStatus.setText(String.format(Locale.US,
                    "LOCKED (%s) · %d/%d sats · ±%.1f m",
                    currentPhoneGps.provider, currentPhoneGps.satsUsed, currentPhoneGps.satsVisible,
                    currentPhoneGps.accuracy));
            tvPhoneGpsStatus.setTextColor(ContextCompat.getColor(ctx, R.color.fh_green));
            double kmh = currentPhoneGps.speedMps * 3.6;
            tvPhoneGpsCoords.setText(String.format(Locale.US,
                    "Lat: %.7f\nLon: %.7f\nAlt: %.1f m · Speed: %.1f km/h",
                    currentPhoneGps.latitude, currentPhoneGps.longitude, currentPhoneGps.altitude, kmh));
        } else if (currentPhoneGps.active) {
            tvPhoneGpsStatus.setText(String.format(Locale.US,
                    "Acquiring phone GPS fix... (%d/%d sats)",
                    currentPhoneGps.satsUsed, currentPhoneGps.satsVisible));
            tvPhoneGpsStatus.setTextColor(ContextCompat.getColor(ctx, R.color.fh_amber));
            tvPhoneGpsCoords.setText("Lat / Lon: waiting for lock...");
        } else if (!currentPhoneGps.error.isEmpty()) {
            tvPhoneGpsStatus.setText(currentPhoneGps.error);
            tvPhoneGpsStatus.setTextColor(ContextCompat.getColor(ctx, R.color.fh_red));
            tvPhoneGpsCoords.setText("Lat / Lon: --");
        } else {
            tvPhoneGpsStatus.setText("Phone GPS standby (auto-starts during Wardrive)");
            tvPhoneGpsStatus.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
            tvPhoneGpsCoords.setText("Lat / Lon: --");
        }

        if (currentLogging.wardriveActive) {
            btnWardrive.setText("Stop Wardrive");
            OledFonts.styleOledButton(btnWardrive, ctx, R.color.fh_red);
            tvWardriveStats.setText(String.format(Locale.US,
                    "Recording: %s\nUnique APs heard: %d · GPS-logged: %d · Waiting for fix: %d",
                    currentLogging.activeWardriveFile,
                    currentLogging.wardriveUniqueAps,
                    currentLogging.wardriveLoggedAps,
                    currentLogging.wardriveUnfixedAps));
            tvWardriveStats.setTextColor(ContextCompat.getColor(ctx, R.color.fh_green));
        } else {
            btnWardrive.setText("Start Wardrive");
            OledFonts.styleOledButton(btnWardrive, ctx, R.color.fh_green);
            tvWardriveStats.setText(currentLogging.statusNote.isEmpty()
                    ? "Wardrive idle · uses Phone GPS + Heltec sniffbeacon -> WiGLE 1.4 CSV"
                    : currentLogging.statusNote);
            tvWardriveStats.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        }
    }

    @Override
    public void onStatusUpdated(FieldhubModels.DeviceStatus s) {
        currentStatus = s;
        if (tvHwStats == null || getContext() == null) return;

        if (swStealthOled != null) {
            updatingStealthSwitch = true;
            swStealthOled.setChecked(s.stealth);
            updatingStealthSwitch = false;
        }

        StringBuilder hw = new StringBuilder();
        hw.append("Board:   ").append(s.hw).append('\n');
        hw.append("Build:   ").append(s.fw).append(" (Marauder ").append(s.ver).append(")\n");
        hw.append("Scan:    ").append(s.scan.isEmpty() ? "Idle" : s.scan);
        if (s.wifiBridge) {
            hw.append(" (WiFi BT: ").append(s.wifiSsid).append(')');
        } else if (s.btPaused) {
            hw.append(" (BT pause");
            if (s.btRem > 0) hw.append(", ").append(s.btRem).append("s left");
            hw.append(')');
        }
        hw.append('\n');
        hw.append(String.format(Locale.US,
                "Counts:  AP:%d STA:%d BT:%d IP:%d 4/4:%d Flk:%d\n",
                s.counts.ap, s.counts.sta, s.counts.ble, s.counts.ip, s.counts.auth4, s.counts.flock));
        hw.append("CANBus:  ").append(s.canActive
                ? (s.canKbps + "k · " + s.counts.canIds + " IDs · " + s.counts.canFps + " fps (Pin 4/6)")
                : "Idle (Header J3: CANH->Pin 4, CANL->Pin 6)").append('\n');
        hw.append("BT Mode: ").append(s.btTimer == 0
                ? "Live Concurrent BLE (untimed until STOP)"
                : ("Live Concurrent BLE (auto-stop " + s.btTimer + "s)")).append('\n');
        if (s.batPct >= 0) {
            hw.append(String.format(Locale.US, "Battery: %d%% (%d mV) · Safe Flush <15%%/3.45V\n", s.batPct, s.batMv));
        } else {
            hw.append("Battery: -- (Safe Flush guard active)\n");
        }
        hw.append("Sentry:  ").append(s.sentryOn ? "ON" : "OFF")
                .append(" · Watchlist: ").append(s.watchCount).append('\n');
        hw.append(String.format(Locale.US, "Heap:    %.1f KB free · PSRAM: %.1f KB free\n",
                s.heap / 1024.0, s.psram / 1024.0));
        if (s.fsTotal > 0) {
            hw.append(String.format(Locale.US, "TempFS:  %.1f KB / %.2f MB\n",
                    s.fsUsed / 1024.0, s.fsTotal / (1024.0 * 1024.0)));
        }
        hw.append("Uptime:  ").append(formatUptime(s.uptime)).append('\n');
        hw.append("RNS:     ").append(s.rns.isEmpty() ? "--" : s.rns).append('\n');
        hw.append("Wi-Fi:   ").append(s.wifiIp.isEmpty() ? "Disconnected" : s.wifiIp).append('\n');
        hw.append("ExtGPS:  ").append(s.gpsFix
                ? ("Fix (" + s.gpsSats + " sat) " + s.lat + ", " + s.lon)
                : (s.gpsOk ? "Module detected (searching)" : "Not attached (using Phone GPS)")).append('\n');
        hw.append("Note:    ").append(s.note.isEmpty() ? "--" : s.note);
        tvHwStats.setText(hw.toString());
    }

    private void copyCoords() {
        if (getContext() == null) return;
        String coords;
        if (currentPhoneGps.hasFix) {
            coords = String.format(Locale.US, "%.7f, %.7f", currentPhoneGps.latitude, currentPhoneGps.longitude);
        } else if (currentStatus.gpsFix) {
            coords = currentStatus.lat + ", " + currentStatus.lon;
        } else {
            Toast.makeText(getContext(), "No GPS fix yet", Toast.LENGTH_SHORT).show();
            return;
        }
        ClipboardManager cm = (ClipboardManager) getContext().getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("FIELDHUB GPS", coords));
            Toast.makeText(getContext(), "Copied " + coords, Toast.LENGTH_SHORT).show();
        }
    }

    private void openInMaps() {
        if (getContext() == null) return;
        String lat;
        String lon;
        if (currentPhoneGps.hasFix) {
            lat = String.format(Locale.US, "%.7f", currentPhoneGps.latitude);
            lon = String.format(Locale.US, "%.7f", currentPhoneGps.longitude);
        } else if (currentStatus.gpsFix) {
            lat = currentStatus.lat;
            lon = currentStatus.lon;
        } else {
            Toast.makeText(getContext(), "No GPS fix yet", Toast.LENGTH_SHORT).show();
            return;
        }
        String uriStr = String.format(Locale.US, "geo:%s,%s?q=%s,%s(FIELDHUB)", lat, lon, lat, lon);
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(uriStr)));
        } catch (Exception e) {
            Toast.makeText(getContext(), "No maps app available", Toast.LENGTH_SHORT).show();
        }
    }

    private static String formatUptime(long secs) {
        long h = secs / 3600;
        long m = (secs % 3600) / 60;
        long s = secs % 60;
        if (h > 0) return String.format(Locale.US, "%dh %02dm %02ds", h, m, s);
        if (m > 0) return String.format(Locale.US, "%dm %02ds", m, s);
        return s + "s";
    }

    private LinearLayout card(Context ctx) {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackgroundResource(R.drawable.bg_oled_panel);
        l.setPadding(dp(12), dp(10), dp(12), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        l.setLayoutParams(lp);
        return l;
    }

    private TextView sectionTitle(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(14);
        tv.setTypeface(OledFonts.profont(ctx), Typeface.BOLD);
        tv.setTextColor(ContextCompat.getColor(ctx, R.color.fh_oled_glow));
        tv.setPadding(0, dp(2), 0, dp(6));
        return tv;
    }

    private TextView bodyText(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(13);
        tv.setTypeface(OledFonts.profont(ctx));
        tv.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        tv.setPadding(0, dp(2), 0, dp(4));
        return tv;
    }

    private EditText darkEdit(Context ctx, String hint, int inputType) {
        EditText et = new EditText(ctx);
        et.setHint(hint);
        et.setInputType(inputType);
        et.setTypeface(OledFonts.profont(ctx));
        et.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        et.setHintTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        et.setBackgroundResource(R.drawable.bg_oled_badge);
        et.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(4);
        lp.bottomMargin = dp(4);
        et.setLayoutParams(lp);
        return et;
    }

    private MaterialButton actionBtn(Context ctx, String text, int bgColorRes) {
        MaterialButton b = new MaterialButton(ctx);
        b.setText(text);
        b.setAllCaps(false);
        OledFonts.styleOledButton(b, ctx, bgColorRes);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        lp.topMargin = dp(2);
        b.setLayoutParams(lp);
        return b;
    }

    private int dp(int v) {
        return Math.round(v * requireContext().getResources().getDisplayMetrics().density);
    }
}
