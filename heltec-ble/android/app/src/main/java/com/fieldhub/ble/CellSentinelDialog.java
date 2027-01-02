package com.fieldhub.ble;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Full OLED Turquoise-Cyan ProFont cockpit dialog for Non-Root Android Cell Guard (v3.1.4):
 * - LOCK TOWER Watchdog (pins current serving tower -> instant CRITICAL breach alarm + 1-tap Airplane Mode cutoff)
 * - Armed Learned Zones (Learn 15m -> Arm Zone -> alerts on any brand-new serving CID or strong neighbor PCI)
 * - Transient Drive-By Cell tracking + 1-tap Approve Cell
 * - Live Serving Cell + Neighbor Cell telemetry, Rule Checklist, OS 2G/Battery shortcuts, OpenCelliD CSV & Map Plot
 */
public final class CellSentinelDialog {

    private CellSentinelDialog() {}

    public static void show(Context ctx, @Nullable MainActivity hostActivity) {
        CellSentinelEngine engine = CellSentinelEngine.get(ctx);
        float d = ctx.getResources().getDisplayMetrics().density;

        ScrollView scroll = new ScrollView(ctx);
        scroll.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_bg));
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(d, 12), dp(d, 10), dp(d, 12), dp(d, 14));
        scroll.addView(root);

        // 1. Header Threat Banner & Score Bar
        LinearLayout headerCard = panel(ctx, d);
        headerCard.addView(monoText(ctx, "CELL GUARD v3.1.4 · ARMED ZONE & LOCK WATCHDOG", 13f, true, R.color.fh_oled_glow));

        TextView tvBadge = monoText(ctx, "IDLE · Score 0/100", 14.5f, true, R.color.fh_text_muted);
        tvBadge.setPadding(0, dp(d, 4), 0, dp(d, 2));
        headerCard.addView(tvBadge);

        ProgressBar pbScore = new ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal);
        pbScore.setMax(100);
        headerCard.addView(pbScore, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(d, 10)));

        TextView tvSummary = monoText(ctx, "Passive non-root TelephonyManager monitor. Zero extra hardware.", 10.5f, false, R.color.fh_text_muted);
        tvSummary.setPadding(0, dp(d, 4), 0, dp(d, 6));
        headerCard.addView(tvSummary);

        // Primary controls strip
        HorizontalScrollView ctrlScroll = new HorizontalScrollView(ctx);
        ctrlScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout ctrlRow = new LinearLayout(ctx);
        ctrlRow.setOrientation(LinearLayout.HORIZONTAL);

        MaterialButton btnStartStop = smallBtn(ctx, d, "Start Guard", R.color.fh_green);
        MaterialButton btnLock = smallBtn(ctx, d, "LOCK TOWER", R.color.fh_primary);
        MaterialButton btnAirplane = smallBtn(ctx, d, "Airplane Cutoff", R.color.fh_red);
        MaterialButton btnMute = smallBtn(ctx, d, "Mute SFX", R.color.fh_surface_alt);
        MaterialButton btnMap = smallBtn(ctx, d, "Plot Map", R.color.fh_surface_alt);
        ctrlRow.addView(btnStartStop);
        ctrlRow.addView(btnLock);
        ctrlRow.addView(btnAirplane);
        ctrlRow.addView(btnMute);
        ctrlRow.addView(btnMap);
        ctrlScroll.addView(ctrlRow);
        headerCard.addView(ctrlScroll);
        root.addView(headerCard);

        // 2. LOCK TOWER Watchdog & Armed Learned Zone Card
        LinearLayout guardModeCard = panel(ctx, d);
        guardModeCard.addView(monoText(ctx, "TOWER LOCK & ARMED LEARNED ZONE", 12f, true, R.color.fh_oled_glow));

        TextView tvLockStatus = monoText(ctx, "Tower Lock: OFF", 11.5f, true, R.color.fh_text_muted);
        tvLockStatus.setPadding(0, dp(d, 4), 0, dp(d, 2));
        guardModeCard.addView(tvLockStatus);

        TextView tvLockHint = monoText(ctx,
                "Non-Root Watchdog: Pins your trusted tower and alarms instantly if your modem switches away (+1-tap Airplane Mode cutoff). Hardware handover blocking requires root.",
                10f, false, R.color.fh_text_muted);
        tvLockHint.setPadding(0, 0, 0, dp(d, 4));
        guardModeCard.addView(tvLockHint);

        final boolean[] suppressSwitch = {false};
        Switch swStrictLock = new Switch(ctx);
        swStrictLock.setText("Strict Tower Lock (alert on any CID change; OFF allows Armed Zone bands)");
        swStrictLock.setTextSize(11f);
        swStrictLock.setTypeface(OledFonts.profont(ctx));
        swStrictLock.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        swStrictLock.setOnCheckedChangeListener((b, ch) -> {
            if (!suppressSwitch[0]) engine.setStrictTowerLock(ch);
        });
        guardModeCard.addView(swStrictLock);

        TextView tvZoneStatus = monoText(ctx, "Zone: Not armed yet — tap Learn 15m at home, then Arm Zone", 11f, false, R.color.fh_text);
        tvZoneStatus.setPadding(0, dp(d, 6), 0, dp(d, 6));
        guardModeCard.addView(tvZoneStatus);

        HorizontalScrollView zoneScroll = new HorizontalScrollView(ctx);
        zoneScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout zoneBtns = new LinearLayout(ctx);
        zoneBtns.setOrientation(LinearLayout.HORIZONTAL);
        MaterialButton btnLearn15 = smallBtn(ctx, d, "Learn 15m", R.color.fh_primary_dark);
        MaterialButton btnArmZone = smallBtn(ctx, d, "Arm Zone", R.color.fh_green);
        MaterialButton btnApprove = smallBtn(ctx, d, "Approve Cell", R.color.fh_amber);
        btnApprove.setVisibility(View.GONE);
        zoneBtns.addView(btnLearn15);
        zoneBtns.addView(btnArmZone);
        zoneBtns.addView(btnApprove);
        zoneScroll.addView(zoneBtns);
        guardModeCard.addView(zoneScroll);
        root.addView(guardModeCard);

        // 3. Serving Cell Card
        LinearLayout servingCard = panel(ctx, d);
        servingCard.addView(monoText(ctx, "SERVING CELL TELEMETRY", 12f, true, R.color.fh_oled_glow));
        TextView tvServing = monoText(ctx, "Waiting for cellular telemetry...", 11.5f, false, R.color.fh_text);
        tvServing.setPadding(0, dp(d, 4), 0, 0);
        servingCard.addView(tvServing);
        root.addView(servingCard);

        // 4. Heuristic Rules Checklist Card
        LinearLayout rulesCard = panel(ctx, d);
        rulesCard.addView(monoText(ctx, "LIVE RULE & PERIMETER CHECKLIST", 12f, true, R.color.fh_oled_glow));
        LinearLayout rulesBox = new LinearLayout(ctx);
        rulesBox.setOrientation(LinearLayout.VERTICAL);
        rulesBox.setPadding(0, dp(d, 4), 0, 0);
        rulesCard.addView(rulesBox);
        root.addView(rulesCard);

        // 5. Neighbor Cells Card
        LinearLayout nbCard = panel(ctx, d);
        TextView tvNbTitle = monoText(ctx, "NEIGHBOR CELLS (0)", 12f, true, R.color.fh_oled_glow);
        nbCard.addView(tvNbTitle);
        TextView tvNeighbors = monoText(ctx, "No neighbor cells reported yet", 11f, false, R.color.fh_text_muted);
        tvNeighbors.setPadding(0, dp(d, 4), 0, 0);
        nbCard.addView(tvNeighbors);
        root.addView(nbCard);

        // 6. Background Service & OS Hardening Card
        LinearLayout optsCard = panel(ctx, d);
        optsCard.addView(monoText(ctx, "BACKGROUND & OS HARDENING", 12f, true, R.color.fh_oled_glow));
        TextView tvOsStatus = monoText(ctx, "", 11f, false, R.color.fh_text);
        tvOsStatus.setPadding(0, dp(d, 4), 0, dp(d, 6));
        optsCard.addView(tvOsStatus);

        Switch swAutoWd = new Switch(ctx);
        swAutoWd.setText("Auto-start Cell Guard with Phone Wardrive");
        swAutoWd.setTextSize(11.5f);
        swAutoWd.setTypeface(OledFonts.profont(ctx));
        swAutoWd.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        swAutoWd.setOnCheckedChangeListener((b, ch) -> {
            if (!suppressSwitch[0]) engine.setAutoStartWithWardrive(ch);
        });
        optsCard.addView(swAutoWd);

        Switch swOledRelay = new Switch(ctx);
        swOledRelay.setText("Relay CRITICAL alerts to Heltec OLED (when BLE linked)");
        swOledRelay.setTextSize(11.5f);
        swOledRelay.setTypeface(OledFonts.profont(ctx));
        swOledRelay.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        swOledRelay.setOnCheckedChangeListener((b, ch) -> {
            if (!suppressSwitch[0]) engine.setRelayToOled(ch);
        });
        optsCard.addView(swOledRelay);

        LinearLayout osBtns = new LinearLayout(ctx);
        osBtns.setOrientation(LinearLayout.HORIZONTAL);
        osBtns.setPadding(0, dp(d, 6), 0, 0);
        MaterialButton btn2g = smallBtn(ctx, d, "Android 2G Settings", R.color.fh_amber);
        MaterialButton btnBat = smallBtn(ctx, d, "Battery Unrestricted", R.color.fh_surface_alt);
        osBtns.addView(btn2g);
        osBtns.addView(btnBat);
        optsCard.addView(osBtns);
        root.addView(optsCard);

        // 7. Baseline, OpenCelliD & Export Card
        LinearLayout dbCard = panel(ctx, d);
        dbCard.addView(monoText(ctx, "TOWER BASELINE & LOGS", 12f, true, R.color.fh_oled_glow));
        TextView tvDbStats = monoText(ctx, "", 11f, false, R.color.fh_text_muted);
        tvDbStats.setPadding(0, dp(d, 4), 0, dp(d, 6));
        dbCard.addView(tvDbStats);

        HorizontalScrollView dbScroll = new HorizontalScrollView(ctx);
        dbScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout dbBtns = new LinearLayout(ctx);
        dbBtns.setOrientation(LinearLayout.HORIZONTAL);
        MaterialButton btnImportOc = smallBtn(ctx, d, "Import OpenCelliD CSV", R.color.fh_primary);
        MaterialButton btnExport = smallBtn(ctx, d, "Export Cell CSV", R.color.fh_green);
        MaterialButton btnClearDb = smallBtn(ctx, d, "Reset Baseline", R.color.fh_red);
        dbBtns.addView(btnImportOc);
        dbBtns.addView(btnExport);
        dbBtns.addView(btnClearDb);
        dbScroll.addView(dbBtns);
        dbCard.addView(dbScroll);
        root.addView(dbCard);

        // 8. Anomaly History Card
        LinearLayout histCard = panel(ctx, d);
        TextView tvHistTitle = monoText(ctx, "RECENT ANOMALY LOG (0)", 12f, true, R.color.fh_oled_glow);
        histCard.addView(tvHistTitle);
        TextView tvHist = monoText(ctx, "No cellular anomalies recorded yet.", 11f, false, R.color.fh_text_muted);
        tvHist.setPadding(0, dp(d, 4), 0, 0);
        histCard.addView(tvHist);
        root.addView(histCard);

        AlertDialog dialog = new AlertDialog.Builder(ctx)
                .setView(scroll)
                .setNegativeButton("Close", null)
                .create();

        // Actions
        btnStartStop.setOnClickListener(v -> {
            if (engine.isRunning()) {
                engine.stop();
            } else if (hostActivity != null) {
                hostActivity.requestPermissionsAndStartCellGuard();
            } else {
                engine.start();
            }
        });

        btnLock.setOnClickListener(v -> {
            if (engine.isTowerLockActive()) {
                engine.unlockTower();
                Toast.makeText(ctx, "Tower Lock released", Toast.LENGTH_SHORT).show();
            } else {
                if (!engine.isRunning()) {
                    if (hostActivity != null) hostActivity.requestPermissionsAndStartCellGuard();
                    else engine.start();
                }
                String msg = engine.lockCurrentTower();
                Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show();
            }
        });

        btnAirplane.setOnClickListener(v -> openAirplaneModeSettings(ctx));

        btnMute.setOnClickListener(v -> {
            boolean next = !engine.isMuted();
            engine.setMuted(next);
            Toast.makeText(ctx, next ? "Cell Guard audio & haptics muted" : "Cell Guard audio & haptics active",
                    Toast.LENGTH_SHORT).show();
        });

        btnLearn15.setOnClickListener(v -> {
            if (!engine.isRunning()) {
                if (hostActivity != null) hostActivity.requestPermissionsAndStartCellGuard();
                else engine.start();
            }
            String msg = engine.startZoneLearning(15);
            Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show();
        });

        btnArmZone.setOnClickListener(v -> {
            if (!engine.isRunning()) {
                if (hostActivity != null) hostActivity.requestPermissionsAndStartCellGuard();
                else engine.start();
            }
            String msg = engine.armCurrentZone();
            Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show();
        });

        btnApprove.setOnClickListener(v -> {
            String msg = engine.approveFlaggedCells();
            Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show();
        });

        btnMap.setOnClickListener(v -> {
            if (hostActivity != null) {
                dialog.dismiss();
                hostActivity.openCellPointsOnMap();
            } else {
                Toast.makeText(ctx, "Open the Map tab and tap Load Cells", Toast.LENGTH_SHORT).show();
            }
        });

        btn2g.setOnClickListener(v -> openMobileNetworkSettings(ctx));
        btnBat.setOnClickListener(v -> openBatteryOptimizationSettings(ctx));

        btnImportOc.setOnClickListener(v -> {
            if (hostActivity != null) {
                hostActivity.launchOpenCellIdPicker();
            } else {
                Toast.makeText(ctx, "Open Cell Guard from MainActivity to pick an OpenCelliD CSV", Toast.LENGTH_SHORT).show();
            }
        });

        btnExport.setOnClickListener(v -> {
            File f = engine.exportObservedCellsCsv();
            if (f != null) {
                Toast.makeText(ctx, "Exported " + f.getName() + " to Captures & Downloads/FIELDHUB", Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(ctx, "No GPS-tagged cell observations yet", Toast.LENGTH_SHORT).show();
            }
        });

        btnClearDb.setOnClickListener(v -> new AlertDialog.Builder(ctx)
                .setTitle("Reset Cell Guard Baseline?")
                .setMessage("Clears learned towers, Armed Zones, Tower Lock, trusted PLMNs, and anomaly history. OpenCelliD index stays intact.")
                .setPositiveButton("Reset", (dg, w) -> {
                    engine.clearBaseline();
                    Toast.makeText(ctx, "Baseline, Zones & Tower Lock cleared", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null)
                .show());

        SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm:ss", Locale.US);

        CellSentinelEngine.Listener uiListener = snap -> {
            if (!dialog.isShowing()) return;

            int lvlCol = R.color.fh_text_muted;
            if ("CRITICAL".equals(snap.threatLevel)) lvlCol = R.color.fh_red;
            else if ("ELEVATED".equals(snap.threatLevel)) lvlCol = R.color.fh_amber;
            else if ("LEARNING".equals(snap.threatLevel)) lvlCol = R.color.fh_primary;
            else if ("ARMED".equals(snap.threatLevel) || "CLEAR".equals(snap.threatLevel)) lvlCol = R.color.fh_green;

            String extraTag = snap.towerLockActive
                    ? (snap.towerLockBreached ? " [LOCK BREACH!]" : " [TOWER LOCKED]")
                    : (snap.learningActive ? (" [LEARN " + snap.learningRemSec + "s]")
                    : (snap.zoneArmed ? (" [ARMED " + snap.safeZoneLabel + "]") : ""));
            tvBadge.setText(String.format(Locale.US, "%s · Score %d/100%s",
                    snap.threatLevel, snap.threatScore, extraTag));
            tvBadge.setTextColor(ContextCompat.getColor(ctx, lvlCol));
            pbScore.setProgress(snap.threatScore);
            tvSummary.setText(snap.permMissing.isEmpty() ? snap.statusSummary : snap.permMissing);

            btnStartStop.setText(snap.running ? "Stop Guard" : "Start Guard");
            OledFonts.styleOledButton(btnStartStop, ctx, snap.running ? R.color.fh_red : R.color.fh_green);

            btnLock.setText(snap.towerLockActive ? "UNLOCK TOWER" : "LOCK TOWER");
            OledFonts.styleOledButton(btnLock, ctx,
                    snap.towerLockActive ? (snap.towerLockBreached ? R.color.fh_red : R.color.fh_amber) : R.color.fh_primary);

            btnMute.setText(snap.muted ? "Unmute SFX" : "Mute SFX");
            OledFonts.styleOledButton(btnMute, ctx, snap.muted ? R.color.fh_amber : R.color.fh_surface_alt);

            // Lock & Zone status card
            if (snap.towerLockActive) {
                tvLockStatus.setText(snap.towerLockBreached
                        ? ("!! BREACH !! Pinned: " + snap.lockedTowerSummary)
                        : ("LOCKED TO: " + snap.lockedTowerSummary));
                tvLockStatus.setTextColor(ContextCompat.getColor(ctx,
                        snap.towerLockBreached ? R.color.fh_red : R.color.fh_oled_glow));
            } else {
                tvLockStatus.setText("Tower Lock: OFF (tap LOCK TOWER to pin current serving cell)");
                tvLockStatus.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
            }

            if (snap.learningActive) {
                tvZoneStatus.setText(String.format(Locale.US,
                        "LEARNING %s (%ds left) · %d CIDs / %d PCIs mapped so far (auto-arms when done)",
                        snap.safeZoneLabel.isEmpty() ? "Area" : snap.safeZoneLabel,
                        snap.learningRemSec, snap.zoneKnownCells, snap.zoneKnownPcis));
                tvZoneStatus.setTextColor(ContextCompat.getColor(ctx, R.color.fh_primary));
            } else if (snap.zoneArmed) {
                tvZoneStatus.setText(String.format(Locale.US,
                        "ARMED: %s · %d CIDs & %d PCIs locked — alerting on any brand-new or drive-by cell",
                        snap.safeZoneLabel, snap.zoneKnownCells, snap.zoneKnownPcis));
                tvZoneStatus.setTextColor(ContextCompat.getColor(ctx, R.color.fh_green));
            } else {
                tvZoneStatus.setText("Zone: Disarmed — tap Learn 15m to map home bands, then tap Arm Zone");
                tvZoneStatus.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
            }

            if (snap.hasPendingUnapprovedCell) {
                btnApprove.setVisibility(View.VISIBLE);
                btnApprove.setText("Approve " + (snap.pendingUnapprovedLabel.length() > 16 ? "New Cell" : snap.pendingUnapprovedLabel));
            } else {
                btnApprove.setVisibility(View.GONE);
            }

            // Serving cell telemetry
            if (snap.serving == null) {
                tvServing.setText(snap.running
                        ? "Waiting for modem CellInfo report..."
                        : "Cell Guard is stopped. Tap 'Start Guard' to monitor serving & neighbor cells.");
            } else {
                CellSentinelEngine.CellSample c = snap.serving;
                StringBuilder sb = new StringBuilder();
                sb.append("RAT:      ").append(c.rat)
                        .append(" (Voice: ").append(snap.voiceRat)
                        .append(" / Data: ").append(snap.dataRat).append(")\n");
                sb.append("Carrier:  ").append(snap.netCarrier.isEmpty() ? c.operatorName : snap.netCarrier)
                        .append(snap.roaming ? " [ROAMING]" : "").append('\n');
                sb.append("Operator: Net ").append(c.mcc).append('-').append(c.mnc)
                        .append(" · SIM ").append(snap.simOperator.isEmpty() ? "--" : snap.simOperator).append('\n');
                sb.append("IDs:      TAC/LAC ").append(c.tacOrLac)
                        .append(" · CID/NCI ").append(c.cellId)
                        .append(" · PCI ").append(c.pciOrPsc).append('\n');
                sb.append("Radio:    ARFCN ").append(c.arfcn)
                        .append(" · Signal ").append(c.dbm).append(" dBm");
                if (c.rsrq != Integer.MIN_VALUE && c.rsrq != -1) sb.append(" · RSRQ ").append(c.rsrq);
                if (c.sinr != Integer.MIN_VALUE && c.sinr != -1) sb.append(" · SINR ").append(c.sinr);
                sb.append('\n');
                sb.append("TA:       ").append(c.timingAdvance >= 0
                        ? (c.timingAdvance + " (~" + (c.timingAdvance * 78) + "m)")
                        : "N/A");
                sb.append(" · Neighbors: ").append(snap.neighbors.size());
                tvServing.setText(sb.toString());
            }

            // Rules list
            rulesBox.removeAllViews();
            if (snap.rules.isEmpty()) {
                rulesBox.addView(monoText(ctx, "Start Cell Guard to evaluate perimeter & anomaly rules.", 11f, false, R.color.fh_text_muted));
            } else {
                for (CellSentinelEngine.RuleHit r : snap.rules) {
                    int rc = r.triggered ? (r.points >= 55 ? R.color.fh_red : R.color.fh_amber) : R.color.fh_green;
                    String prefix = r.triggered ? ("[+" + r.points + "] ") : "[OK]  ";
                    TextView row = monoText(ctx, prefix + r.label + "\n      " + r.detail, 10.5f, r.triggered, rc);
                    row.setPadding(0, dp(d, 2), 0, dp(d, 2));
                    rulesBox.addView(row);
                }
            }

            // Neighbors
            tvNbTitle.setText("NEIGHBOR CELLS (" + snap.neighbors.size() + ")");
            if (snap.neighbors.isEmpty()) {
                tvNeighbors.setText(snap.running ? "0 neighbor cells currently reported by modem" : "Stopped");
            } else {
                StringBuilder nb = new StringBuilder();
                int limit = Math.min(12, snap.neighbors.size());
                for (int i = 0; i < limit; i++) {
                    CellSentinelEngine.CellSample n = snap.neighbors.get(i);
                    nb.append(String.format(Locale.US, "%2d. %-8s PCI:%-4d ARFCN:%-6d %4d dBm\n",
                            i + 1, n.ratShort, n.pciOrPsc, n.arfcn, n.dbm));
                }
                if (snap.neighbors.size() > limit) {
                    nb.append("... +").append(snap.neighbors.size() - limit).append(" more");
                }
                tvNeighbors.setText(nb.toString().trim());
            }

            // OS status & switches
            tvOsStatus.setText("2G Hardening: " + snap.allow2gStatus + "\n"
                    + "Background Battery: "
                    + (snap.batteryUnrestricted ? "Unrestricted (OK for screen-off polling)" : "Optimized (tap 'Battery Unrestricted' for best screen-off reliability)"));
            suppressSwitch[0] = true;
            swStrictLock.setChecked(snap.strictTowerLock);
            swAutoWd.setChecked(snap.autoStartWithWardrive);
            swOledRelay.setChecked(snap.relayToOled);
            suppressSwitch[0] = false;

            // DB stats
            tvDbStats.setText(String.format(Locale.US,
                    "Baseline: %d towers (%d trusted) · Zones: %d · PLMNs: %d · OpenCelliD: %d\nSession CSV: %s (%d rows logged)",
                    snap.baselineCount, snap.trustedCount, snap.safeZoneCount, snap.trustedPlmnCount,
                    snap.openCellIdCount,
                    snap.activeCsvName.isEmpty() ? "idle" : snap.activeCsvName, snap.loggedRows));

            // Recent anomalies
            tvHistTitle.setText("RECENT ANOMALY LOG (" + snap.recentAnomalies.size() + ")");
            if (snap.recentAnomalies.isEmpty()) {
                tvHist.setText("No cellular anomalies recorded yet.");
            } else {
                StringBuilder hs = new StringBuilder();
                int max = Math.min(15, snap.recentAnomalies.size());
                for (int i = 0; i < max; i++) {
                    CellSentinelEngine.AnomalyEvent e = snap.recentAnomalies.get(i);
                    String gps = e.hasGps
                            ? String.format(Locale.US, " @ %.5f,%.5f", e.lat, e.lon)
                            : "";
                    hs.append(String.format(Locale.US, "[%s] %s (%d) %s · %d dBm · %d nb%s\n  %s\n",
                            timeFmt.format(new Date(e.timestampMs)),
                            e.level, e.score, e.rat, e.dbm, e.neighbors, gps, e.summary));
                }
                tvHist.setText(hs.toString().trim());
            }
        };

        dialog.setOnShowListener(dg -> engine.addListener(uiListener));
        dialog.setOnDismissListener(dg -> engine.removeListener(uiListener));
        dialog.show();
    }

    public static void openAirplaneModeSettings(Context ctx) {
        try {
            ctx.startActivity(new Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS));
        } catch (Exception e) {
            try {
                ctx.startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS));
            } catch (Exception ex) {
                Toast.makeText(ctx, "Pull down Quick Settings and toggle Airplane Mode ON", Toast.LENGTH_LONG).show();
            }
        }
    }

    public static void openMobileNetworkSettings(Context ctx) {
        try {
            ctx.startActivity(new Intent(Settings.ACTION_NETWORK_OPERATOR_SETTINGS));
        } catch (Exception e) {
            try {
                ctx.startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS));
            } catch (Exception ex) {
                Toast.makeText(ctx, "Open Settings -> Network & Internet -> SIMs -> Allow 2G", Toast.LENGTH_LONG).show();
            }
        }
    }

    public static void openBatteryOptimizationSettings(Context ctx) {
        try {
            ctx.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        } catch (Exception e) {
            try {
                ctx.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:" + ctx.getPackageName())));
            } catch (Exception ex) {
                Toast.makeText(ctx, "Set FIELDHUB Battery to Unrestricted in Android App Info", Toast.LENGTH_LONG).show();
            }
        }
    }

    private static LinearLayout panel(Context ctx, float d) {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackgroundResource(R.drawable.bg_oled_panel);
        l.setPadding(dp(d, 10), dp(d, 8), dp(d, 10), dp(d, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(d, 8);
        l.setLayoutParams(lp);
        return l;
    }

    private static TextView monoText(Context ctx, String text, float sp, boolean bold, int colorRes) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(sp);
        tv.setTypeface(OledFonts.profont(ctx), bold ? Typeface.BOLD : Typeface.NORMAL);
        tv.setTextColor(ContextCompat.getColor(ctx, colorRes));
        return tv;
    }

    private static MaterialButton smallBtn(Context ctx, float d, String text, int bgColorRes) {
        MaterialButton b = new MaterialButton(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(10.5f);
        OledFonts.styleOledButton(b, ctx, bgColorRes);
        b.setMinHeight(0);
        b.setMinWidth(0);
        b.setMinimumHeight(dp(d, 30));
        b.setInsetTop(0);
        b.setInsetBottom(0);
        b.setPadding(dp(d, 9), dp(d, 3), dp(d, 9), dp(d, 3));
        b.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(d, 5);
        b.setLayoutParams(lp);
        return b;
    }

    private static int dp(float d, int v) {
        return Math.round(v * d);
    }
}
