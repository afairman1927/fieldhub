package com.fieldhub.ble;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import com.google.android.material.button.MaterialButton;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Full-Screen Live CANBus Monitor & OBD-II Analyzer for FIELDHUB v3.1.1 (Listen-Only / Read-Only).
 *
 * Features:
 * - Header J3 wiring banner (CANH -> XCVR -> Pin 4 / GPIO4 · CANL -> XCVR -> Pin 6 / GPIO6).
 * - Quick bitrate controls (125k / 250k / 500k / 1M), Listen-Only vs Read-Only OBD-II, STOP CANBus.
 * - Live 5-gauge OBD-II dashboard (RPM, mph/km/h, Coolant °F/°C, Throttle %, Engine Load %).
 * - Live scrolling arbitration-ID table with SavvyCAN-style per-byte diff highlighting, per-ID
 *   frame count, cycle period (dtMs), computed Hz, ASCII preview, and tap-to-filter.
 * - One-tap SocketCAN candump (.log) and SavvyCAN (.csv) export to Captures & Downloads/FIELDHUB.
 */
public final class CanBusMonitorDialog {

    private static final int MAX_LOG_FRAMES = 4000;

    private static final class CapturedFrame {
        final long tsMs;
        final String idHex;
        final boolean ext;
        final int dlc;
        final String dataHex;

        CapturedFrame(long tsMs, String idHex, boolean ext, int dlc, String dataHex) {
            this.tsMs = tsMs;
            this.idHex = idHex;
            this.ext = ext;
            this.dlc = dlc;
            this.dataHex = dataHex;
        }
    }

    private CanBusMonitorDialog() {}

    public static void show(Context ctx, FieldhubBleManager ble, FieldhubModels.CanState initial) {
        float d = ctx.getResources().getDisplayMetrics().density;

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_bg));
        root.setPadding(Math.round(10 * d), Math.round(8 * d), Math.round(10 * d), Math.round(8 * d));

        // 1. Hardware J3 Wiring + Status Banner
        TextView tvBanner = new TextView(ctx);
        tvBanner.setTypeface(OledFonts.profont(ctx), Typeface.BOLD);
        tvBanner.setTextSize(11f);
        tvBanner.setTextColor(ContextCompat.getColor(ctx, R.color.fh_oled_glow));
        tvBanner.setBackgroundResource(R.drawable.bg_oled_panel);
        tvBanner.setPadding(Math.round(8 * d), Math.round(6 * d), Math.round(8 * d), Math.round(6 * d));
        root.addView(tvBanner);

        // 2. Bitrate & Mode Controls Strip (strictly Listen-Only / Read-Only OBD-II)
        HorizontalScrollView ctrlScroll = new HorizontalScrollView(ctx);
        ctrlScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout ctrlRow = new LinearLayout(ctx);
        ctrlRow.setOrientation(LinearLayout.HORIZONTAL);
        ctrlRow.setPadding(0, Math.round(6 * d), 0, Math.round(4 * d));
        ctrlRow.addView(mkBtn(ctx, "500k Listen", R.color.fh_primary, d, v -> ble.sendControl("fh can start 500")));
        ctrlRow.addView(mkBtn(ctx, "250k Listen", R.color.fh_surface_alt, d, v -> ble.sendControl("fh can start 250")));
        ctrlRow.addView(mkBtn(ctx, "125k Listen", R.color.fh_surface_alt, d, v -> ble.sendControl("fh can start 125")));
        ctrlRow.addView(mkBtn(ctx, "1M Listen", R.color.fh_surface_alt, d, v -> ble.sendControl("fh can start 1000")));
        ctrlRow.addView(mkBtn(ctx, "OBD-II Read", R.color.fh_green, d, v -> ble.sendControl("fh can obd 500")));
        ctrlRow.addView(mkBtn(ctx, "STOP", R.color.fh_red, d, v -> ble.sendControl("fh can stop")));
        ctrlScroll.addView(ctrlRow);
        root.addView(ctrlScroll);

        // 3. Single-ID Filter + candump / SavvyCAN Export Row
        LinearLayout toolRow = new LinearLayout(ctx);
        toolRow.setOrientation(LinearLayout.HORIZONTAL);
        toolRow.setGravity(Gravity.CENTER_VERTICAL);
        toolRow.setPadding(0, Math.round(2 * d), 0, Math.round(6 * d));

        EditText etFilter = new EditText(ctx);
        etFilter.setHint("ID Hex (e.g. 7E8)");
        etFilter.setHintTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        etFilter.setTextColor(ContextCompat.getColor(ctx, R.color.fh_oled_glow));
        etFilter.setTypeface(OledFonts.profont(ctx));
        etFilter.setTextSize(11f);
        etFilter.setSingleLine(true);
        etFilter.setBackgroundResource(R.drawable.bg_oled_badge);
        etFilter.setPadding(Math.round(7 * d), Math.round(4 * d), Math.round(7 * d), Math.round(4 * d));
        if (initial != null && !initial.filter.isEmpty()) etFilter.setText(initial.filter);
        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(0, Math.round(30 * d), 1f);
        etLp.rightMargin = Math.round(4 * d);
        toolRow.addView(etFilter, etLp);

        final List<CapturedFrame> sessionFrames = new ArrayList<>();
        toolRow.addView(mkBtn(ctx, "Filter", R.color.fh_surface_alt, d, v -> {
            String hex = etFilter.getText() != null ? etFilter.getText().toString().trim() : "";
            ble.sendControl(hex.isEmpty() ? "fh can filter off" : ("fh can filter " + hex));
        }));
        toolRow.addView(mkBtn(ctx, "candump", R.color.fh_amber, d, v ->
                exportCanLog(ctx, ble, sessionFrames, false)));
        toolRow.addView(mkBtn(ctx, "SavvyCAN", R.color.fh_green, d, v ->
                exportCanLog(ctx, ble, sessionFrames, true)));
        root.addView(toolRow);

        // 4. Live OBD-II Gauge Dashboard (5 compact OLED tiles)
        LinearLayout gaugeRow = new LinearLayout(ctx);
        gaugeRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView gRpm = makeGaugeTile(ctx, "RPM", "--", d);
        TextView gSpd = makeGaugeTile(ctx, "SPEED", "--", d);
        TextView gTmp = makeGaugeTile(ctx, "COOLANT", "--", d);
        TextView gThr = makeGaugeTile(ctx, "THR", "--", d);
        TextView gLod = makeGaugeTile(ctx, "LOAD", "--", d);
        gaugeRow.addView(gRpm);
        gaugeRow.addView(gSpd);
        gaugeRow.addView(gTmp);
        gaugeRow.addView(gThr);
        gaugeRow.addView(gLod);
        LinearLayout.LayoutParams grLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        grLp.bottomMargin = Math.round(6 * d);
        root.addView(gaugeRow, grLp);

        // 5. Arbitration-ID Table Header
        TextView tvTblHdr = new TextView(ctx);
        tvTblHdr.setTypeface(OledFonts.profont(ctx), Typeface.BOLD);
        tvTblHdr.setTextSize(10f);
        tvTblHdr.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        tvTblHdr.setText("ARB ID    DLC  DATA BYTES (CHANGED = AMBER)       CNT   dt/Hz");
        tvTblHdr.setPadding(Math.round(4 * d), 0, Math.round(4 * d), Math.round(3 * d));
        root.addView(tvTblHdr);

        // 6. Scrollable Live Arbitration-ID Table
        ScrollView svTable = new ScrollView(ctx);
        svTable.setBackgroundResource(R.drawable.bg_oled_panel);
        LinearLayout rowsBox = new LinearLayout(ctx);
        rowsBox.setOrientation(LinearLayout.VERTICAL);
        rowsBox.setPadding(Math.round(6 * d), Math.round(4 * d), Math.round(6 * d), Math.round(4 * d));
        svTable.addView(rowsBox);
        root.addView(svTable, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(290 * d)));

        final Map<String, String[]> prevBytesById = new HashMap<>();

        final Runnable[] renderRef = {null};
        final FieldhubModels.CanState[] curState = {initial != null ? initial : new FieldhubModels.CanState()};

        renderRef[0] = () -> {
            FieldhubModels.CanState c = curState[0];
            String stateTag = c.active ? ("ACTIVE " + c.mode.toUpperCase(Locale.US) + " " + c.kbps + "k")
                    : "DORMANT (Tap bitrate to start)";
            tvBanner.setText(String.format(Locale.US,
                    "CANBus: %s · %d fps · %d IDs · %d rx%s\nWiring: CANH->XCVR->J3 Pin %d · CANL->XCVR->J3 Pin %d · Logged:%d",
                    stateTag, c.fps, c.uniq, c.rxTotal,
                    c.filter.isEmpty() ? "" : (" · Filter:0x" + c.filter),
                    c.txPin, c.rxPin, sessionFrames.size()));

            setGauge(gRpm, "RPM", c.obdRpm >= 0 ? String.valueOf(c.obdRpm) : "--");
            if (c.obdKph >= 0) {
                int mph = (int) Math.round(c.obdKph * 0.621371);
                setGauge(gSpd, "SPEED", mph + "mph\n" + c.obdKph + "kph");
            } else {
                setGauge(gSpd, "SPEED", "--");
            }
            if (c.obdCoolant > -900) {
                int degF = (int) Math.round(c.obdCoolant * 1.8 + 32.0);
                setGauge(gTmp, "COOLANT", degF + "°F\n" + c.obdCoolant + "°C");
            } else {
                setGauge(gTmp, "COOLANT", "--");
            }
            setGauge(gThr, "THR", c.obdThrottle >= 0 ? (c.obdThrottle + "%") : "--");
            setGauge(gLod, "LOAD", c.obdLoad >= 0 ? (c.obdLoad + "%") : "--");

            rowsBox.removeAllViews();
            if (c.ids.isEmpty()) {
                TextView empty = new TextView(ctx);
                empty.setTypeface(OledFonts.profont(ctx));
                empty.setTextSize(11f);
                empty.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
                empty.setPadding(Math.round(4 * d), Math.round(12 * d), Math.round(4 * d), Math.round(12 * d));
                empty.setText(c.active
                        ? "Listening on TWAI bus — waiting for CAN frames..."
                        : "CANBus TWAI controller is dormant until manually started.\nConnect a 3.3V CAN transceiver to Header J3 Pin 4 (CANH) & Pin 6 (CANL), then tap a bitrate above.");
                rowsBox.addView(empty);
                return;
            }

            int amberCol = ContextCompat.getColor(ctx, R.color.fh_amber);
            int cyanCol = ContextCompat.getColor(ctx, R.color.fh_oled_glow);
            int textCol = ContextCompat.getColor(ctx, R.color.fh_text);
            int mutedCol = ContextCompat.getColor(ctx, R.color.fh_text_muted);

            long now = System.currentTimeMillis();
            for (FieldhubModels.CanIdEntry e : c.ids) {
                String cleanHex = e.data != null ? e.data.trim().toUpperCase(Locale.US) : "";
                String[] bytes = cleanHex.isEmpty() ? new String[0] : cleanHex.split("\\s+");
                String[] prev = prevBytesById.get(e.id);

                // Record snapshot for candump / SavvyCAN export
                if (c.active && sessionFrames.size() < MAX_LOG_FRAMES) {
                    sessionFrames.add(new CapturedFrame(now, e.id, e.ext, e.dlc, cleanHex));
                }

                SpannableStringBuilder ssb = new SpannableStringBuilder();
                String idPrefix = String.format(Locale.US, "%-9s [%d] ",
                        (e.ext ? "X:" : "0x") + e.id, e.dlc);
                int idStart = ssb.length();
                ssb.append(idPrefix);
                ssb.setSpan(new ForegroundColorSpan(cyanCol), idStart, ssb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                ssb.setSpan(new StyleSpan(Typeface.BOLD), idStart, ssb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

                for (int bi = 0; bi < bytes.length; bi++) {
                    int bStart = ssb.length();
                    ssb.append(bytes[bi]).append(' ');
                    boolean changed = prev != null && bi < prev.length && !bytes[bi].equals(prev[bi]);
                    ssb.setSpan(new ForegroundColorSpan(changed ? amberCol : textCol),
                            bStart, ssb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    if (changed) {
                        ssb.setSpan(new StyleSpan(Typeface.BOLD), bStart, ssb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                }
                prevBytesById.put(e.id, bytes);

                // Pad visual gap and append Count + Cycle Period / Hz + ASCII
                String rateStr = e.dtMs > 0
                        ? String.format(Locale.US, "%dms (%.1fHz)", e.dtMs, 1000.0 / Math.max(1, e.dtMs))
                        : "--";
                int metaStart = ssb.length();
                ssb.append(String.format(Locale.US, "\n   cnt:%d · %s · %s",
                        e.count, rateStr, hexBytesToAscii(bytes)));
                ssb.setSpan(new ForegroundColorSpan(mutedCol), metaStart, ssb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

                TextView tvRow = new TextView(ctx);
                tvRow.setTypeface(OledFonts.profont(ctx));
                tvRow.setTextSize(11f);
                tvRow.setText(ssb);
                tvRow.setPadding(Math.round(4 * d), Math.round(5 * d), Math.round(4 * d), Math.round(5 * d));
                tvRow.setOnClickListener(v -> {
                    etFilter.setText(e.id);
                    ble.sendControl("fh can filter " + e.id);
                    Toast.makeText(ctx, "Filtering CANBus ID 0x" + e.id, Toast.LENGTH_SHORT).show();
                });
                rowsBox.addView(tvRow);

                View div = new View(ctx);
                div.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_pcb_trace));
                rowsBox.addView(div, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
            }
        };

        FieldhubBleManager.Listener liveListener = new FieldhubBleManager.Listener() {
            @Override
            public void onCanUpdated(FieldhubModels.CanState can) {
                curState[0] = can;
                renderRef[0].run();
            }
        };

        renderRef[0].run();
        ble.addListener(liveListener);
        if (ble.isLinked()) ble.sendControl("fh can status");

        AlertDialog dialog = new AlertDialog.Builder(ctx)
                .setTitle("Live CANBus Monitor & OBD-II")
                .setView(root)
                .setNegativeButton("Close", null)
                .create();
        dialog.setOnDismissListener(dg -> ble.removeListener(liveListener));
        dialog.show();
    }

    private static void exportCanLog(Context ctx, FieldhubBleManager ble,
                                     List<CapturedFrame> frames, boolean savvyCsv) {
        if (frames.isEmpty()) {
            Toast.makeText(ctx, "No CANBus frames captured yet — start Listen-Only first", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            File dir = ble.getLocalLogger().getStorageDir();
            File out = new File(dir, (savvyCsv ? "canbus_savvy_" : "canbus_candump_") + ts
                    + (savvyCsv ? ".csv" : ".log"));
            try (OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(out), StandardCharsets.UTF_8)) {
                if (savvyCsv) {
                    // SavvyCAN GVRET-compatible CSV format
                    w.write("Time Stamp,ID,Extended,Dir,Bus,LEN,D1,D2,D3,D4,D5,D6,D7,D8\n");
                    long t0 = frames.get(0).tsMs;
                    for (CapturedFrame f : frames) {
                        long us = Math.max(0L, (f.tsMs - t0) * 1000L);
                        String[] b = f.dataHex.isEmpty() ? new String[0] : f.dataHex.split("\\s+");
                        w.write(String.format(Locale.US, "%d,%s,%s,Rx,0,%d",
                                us, f.idHex, f.ext ? "true" : "false", f.dlc));
                        for (int i = 0; i < 8; i++) {
                            w.write(",");
                            w.write(i < b.length ? b[i] : "00");
                        }
                        w.write("\n");
                    }
                } else {
                    // SocketCAN candump -L format: (1700000000.123000) can0 7E8#04410C1AF8
                    for (CapturedFrame f : frames) {
                        String sec = String.format(Locale.US, "%.6f", f.tsMs / 1000.0);
                        String compactData = f.dataHex.replace(" ", "");
                        w.write("(" + sec + ") can0 " + f.idHex + "#" + compactData + "\n");
                    }
                }
            }
            String mime = savvyCsv ? "text/csv" : "text/plain";
            ble.getLocalLogger().exportToDownloads(out, mime);
            ble.refreshLocalFiles();

            new AlertDialog.Builder(ctx)
                    .setTitle(savvyCsv ? "SavvyCAN CSV Exported" : "SocketCAN candump Exported")
                    .setMessage("Saved " + out.getName() + " (" + frames.size()
                            + " frames) to Captures & Downloads/FIELDHUB.")
                    .setPositiveButton("Share", (dg, w) -> {
                        try {
                            Uri uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".fileprovider", out);
                            Intent i = new Intent(Intent.ACTION_SEND);
                            i.setType(mime);
                            i.putExtra(Intent.EXTRA_STREAM, uri);
                            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            ctx.startActivity(Intent.createChooser(i, "Share " + out.getName()));
                        } catch (Exception ex) {
                            Toast.makeText(ctx, "Share failed: " + ex.getMessage(), Toast.LENGTH_SHORT).show();
                        }
                    })
                    .setNegativeButton("Done", null)
                    .show();
        } catch (Exception e) {
            Toast.makeText(ctx, "CANBus export failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private static TextView makeGaugeTile(Context ctx, String label, String val, float d) {
        TextView tv = new TextView(ctx);
        tv.setTypeface(OledFonts.profont(ctx), Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(10f);
        tv.setTextColor(ContextCompat.getColor(ctx, R.color.fh_oled_glow));
        tv.setBackgroundResource(R.drawable.bg_oled_badge);
        tv.setPadding(Math.round(3 * d), Math.round(5 * d), Math.round(3 * d), Math.round(5 * d));
        tv.setText(label + "\n" + val);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        lp.rightMargin = Math.round(3 * d);
        tv.setLayoutParams(lp);
        return tv;
    }

    private static void setGauge(TextView tv, String label, String val) {
        tv.setText(label + "\n" + val);
    }

    private static String hexBytesToAscii(String[] bytes) {
        if (bytes == null || bytes.length == 0) return "";
        StringBuilder sb = new StringBuilder(bytes.length + 2);
        sb.append('|');
        for (String h : bytes) {
            try {
                int v = Integer.parseInt(h, 16);
                sb.append((v >= 32 && v < 127) ? (char) v : '.');
            } catch (Exception ex) {
                sb.append('.');
            }
        }
        sb.append('|');
        return sb.toString();
    }

    private static MaterialButton mkBtn(Context ctx, String label, int bgColorRes, float d, View.OnClickListener l) {
        MaterialButton b = new MaterialButton(ctx);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(10.5f);
        OledFonts.styleOledButton(b, ctx, bgColorRes);
        b.setMinHeight(0);
        b.setMinWidth(0);
        b.setMinimumHeight(Math.round(28 * d));
        b.setMinimumWidth(0);
        b.setInsetTop(0);
        b.setInsetBottom(0);
        b.setPadding(Math.round(8 * d), Math.round(2 * d), Math.round(8 * d), Math.round(2 * d));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Math.round(4 * d);
        b.setLayoutParams(lp);
        b.setOnClickListener(l);
        return b;
    }
}
