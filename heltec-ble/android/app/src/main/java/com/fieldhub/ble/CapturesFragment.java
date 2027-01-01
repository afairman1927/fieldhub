package com.fieldhub.ble;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;

import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Phone-local captures & wardriving file manager (primary), plus Heltec temporary RAM/flash
 * packet-capture buffer controls (secondary).
 * Routine scans and WiGLE wardrives are logged directly on the phone; high-bandwidth packet
 * captures pull automatically over BLE with CRC32 verification and wipe the temp Heltec file.
 */
public class CapturesFragment extends Fragment implements FieldhubBleManager.Listener {

    private FieldhubBleManager ble;

    private TextView tvPhoneSummary;
    private Switch swPhoneOnly;
    private Switch swAutoPull;
    private boolean updatingSwitches = false;

    private LinearLayout dlCard;
    private TextView tvDlTitle;
    private TextView tvDlDetail;
    private ProgressBar pbDownload;
    private MaterialButton btnDlCancel;
    private MaterialButton btnDlShare;

    private LinearLayout localFilesBox;

    private TextView tvHeltecSummary;
    private ProgressBar pbHeltecStorage;
    private LinearLayout remoteFilesBox;
    private String lastSavedUri = "";

    private final SimpleDateFormat dateFmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        Context ctx = requireContext();
        ble = FieldhubBleManager.get(ctx);

        ScrollView scroll = new ScrollView(ctx);
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(10), dp(12), dp(16));
        scroll.addView(root);

        // Phone-Local Storage & Logging Settings card
        LinearLayout settingsCard = card(ctx);
        settingsCard.addView(sectionTitle(ctx, "Phone-Local Captures & Wardrive Logs"));
        tvPhoneSummary = bodyText(ctx, "Loading local captures...");
        settingsCard.addView(tvPhoneSummary);

        swPhoneOnly = new Switch(ctx);
        swPhoneOnly.setText("Phone-only scan logging (keep Heltec SavePCAP off)");
        swPhoneOnly.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        swPhoneOnly.setPadding(0, dp(4), 0, dp(4));
        swPhoneOnly.setOnCheckedChangeListener((b, checked) -> {
            if (!updatingSwitches) ble.setPhoneOnlyMode(checked);
        });
        settingsCard.addView(swPhoneOnly);

        swAutoPull = new Switch(ctx);
        swAutoPull.setText("Auto-pull & clear Heltec temp PCAP after packet capture");
        swAutoPull.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        swAutoPull.setPadding(0, dp(4), 0, dp(6));
        swAutoPull.setOnCheckedChangeListener((b, checked) -> {
            if (!updatingSwitches) ble.setAutoPullPcap(checked);
        });
        settingsCard.addView(swAutoPull);

        LinearLayout hdrRow = new LinearLayout(ctx);
        hdrRow.setOrientation(LinearLayout.HORIZONTAL);
        MaterialButton btnRefresh = actionBtn(ctx, "Refresh All", R.color.fh_primary);
        btnRefresh.setOnClickListener(v -> {
            ble.refreshLocalFiles();
            if (ble.isLinked()) {
                ble.sendControl("fh status");
                ble.sendControl("fh files");
            }
        });
        MaterialButton btnZip = actionBtn(ctx, "Share Session ZIP", R.color.fh_green);
        btnZip.setOnClickListener(v -> exportAndShareSessionZip());
        hdrRow.addView(btnRefresh);
        hdrRow.addView(btnZip);
        settingsCard.addView(hdrRow);
        root.addView(settingsCard);

        // Active BLE transfer card
        dlCard = card(ctx);
        dlCard.setVisibility(View.GONE);
        tvDlTitle = sectionTitle(ctx, "BLE Transfer");
        dlCard.addView(tvDlTitle);
        tvDlDetail = bodyText(ctx, "");
        tvDlDetail.setTypeface(Typeface.MONOSPACE);
        dlCard.addView(tvDlDetail);

        pbDownload = new ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal);
        pbDownload.setMax(1000);
        LinearLayout.LayoutParams dlPbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(10));
        dlPbLp.topMargin = dp(4);
        dlPbLp.bottomMargin = dp(8);
        pbDownload.setLayoutParams(dlPbLp);
        dlCard.addView(pbDownload);

        LinearLayout dlBtns = new LinearLayout(ctx);
        dlBtns.setOrientation(LinearLayout.HORIZONTAL);
        btnDlCancel = actionBtn(ctx, "Cancel Transfer", R.color.fh_red);
        btnDlCancel.setOnClickListener(v -> ble.sendControl("fh dl_cancel"));
        btnDlShare = actionBtn(ctx, "Share Saved File", R.color.fh_green);
        btnDlShare.setOnClickListener(v -> shareSavedUri());
        dlBtns.addView(btnDlCancel);
        dlBtns.addView(btnDlShare);
        dlCard.addView(dlBtns);
        root.addView(dlCard);

        // Primary Phone-Local Files card
        LinearLayout localCard = card(ctx);
        localCard.addView(sectionTitle(ctx, "Saved on Phone (also exported to Downloads/FIELDHUB)"));
        localFilesBox = new LinearLayout(ctx);
        localFilesBox.setOrientation(LinearLayout.VERTICAL);
        localCard.addView(localFilesBox);
        root.addView(localCard);

        // Secondary Heltec Temporary Buffer card (for high-bandwidth PCAPs)
        LinearLayout heltecCard = card(ctx);
        heltecCard.addView(sectionTitle(ctx, "Heltec Temp Buffer (Packet Captures Only)"));
        TextView hint = bodyText(ctx,
                "Routine scans and wardrives stay on the phone. Heltec only buffers high-bandwidth packet captures (sniffraw / sniffpmkid / sniffdeauth) until pulled.");
        hint.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        heltecCard.addView(hint);

        tvHeltecSummary = bodyText(ctx, "Waiting for Heltec telemetry...");
        heltecCard.addView(tvHeltecSummary);

        pbHeltecStorage = new ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal);
        pbHeltecStorage.setMax(1000);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(6));
        pbLp.topMargin = dp(4);
        pbLp.bottomMargin = dp(8);
        pbHeltecStorage.setLayoutParams(pbLp);
        heltecCard.addView(pbHeltecStorage);

        remoteFilesBox = new LinearLayout(ctx);
        remoteFilesBox.setOrientation(LinearLayout.VERTICAL);
        heltecCard.addView(remoteFilesBox);
        root.addView(heltecCard);

        return scroll;
    }

    private void exportAndShareSessionZip() {
        Context ctx = requireContext();
        List<FieldhubModels.LocalLogFile> files = ble.getLocalLogger().listLocalFiles();
        if (files.isEmpty()) {
            Toast.makeText(ctx, "No local captures to bundle yet", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            File zip = ExportHelper.createSessionZip(ble.getLocalLogger().getStorageDir(), files);
            ble.getLocalLogger().exportToDownloads(zip, "application/zip");
            ble.refreshLocalFiles();
            Uri uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".fileprovider", zip);
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("application/zip");
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(intent, "Share FIELDHUB Session ZIP"));
        } catch (Exception e) {
            Toast.makeText(ctx, "ZIP export failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onStart() {
        super.onStart();
        if (ble != null) ble.addListener(this);
    }

    @Override
    public void onStop() {
        if (ble != null) ble.removeListener(this);
        super.onStop();
    }

    @Override
    public void onLoggingUpdated(FieldhubModels.LoggingState logging) {
        if (swPhoneOnly == null || swAutoPull == null) return;
        updatingSwitches = true;
        swPhoneOnly.setChecked(logging.phoneOnlyMode);
        swAutoPull.setChecked(logging.autoPullPcap);
        updatingSwitches = false;
    }

    @Override
    public void onLocalFilesUpdated(List<FieldhubModels.LocalLogFile> files) {
        if (localFilesBox == null || getContext() == null) return;
        Context ctx = getContext();

        int wdCount = 0, scanCount = 0, pcapCount = 0;
        long totalBytes = 0;
        for (FieldhubModels.LocalLogFile lf : files) {
            totalBytes += lf.size;
            if ("wardrive".equals(lf.kind)) wdCount++;
            else if ("pcap".equals(lf.kind)) pcapCount++;
            else scanCount++;
        }
        tvPhoneSummary.setText(String.format(Locale.US,
                "%d files (%s) · %d wardrives · %d logs/exports · %d PCAPs",
                files.size(), formatBytes(totalBytes), wdCount, scanCount, pcapCount));

        localFilesBox.removeAllViews();
        if (files.isEmpty()) {
            TextView empty = bodyText(ctx,
                    "No local captures yet.\nStart Phone-GPS Wardrive or run any Wi-Fi/CAN scan on the Console tab.");
            empty.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
            localFilesBox.addView(empty);
            return;
        }

        for (FieldhubModels.LocalLogFile lf : files) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_surface_alt));
            row.setPadding(dp(10), dp(8), dp(10), dp(8));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(8);
            row.setLayoutParams(rlp);

            String tag = "wardrive".equals(lf.kind) ? "[WARDRIVE CSV] "
                    : "json".equals(lf.kind) ? "[SCAN JSON] "
                    : "pcap".equals(lf.kind) ? "[PCAP] "
                    : "export".equals(lf.kind) ? "[MAP/ZIP] "
                    : "can".equals(lf.kind) ? "[CAN LOG] " : "[SCAN LOG] ";
            int tagColor = ("wardrive".equals(lf.kind) || "json".equals(lf.kind)) ? R.color.fh_green
                    : ("pcap".equals(lf.kind) || "can".equals(lf.kind)) ? R.color.fh_amber : R.color.fh_primary;

            TextView tvName = new TextView(ctx);
            tvName.setText(tag + lf.name);
            tvName.setTextSize(13);
            tvName.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            tvName.setTextColor(ContextCompat.getColor(ctx, tagColor));
            row.addView(tvName);

            TextView tvMeta = new TextView(ctx);
            tvMeta.setText(formatBytes(lf.size) + "  ·  " + dateFmt.format(new Date(lf.lastModifiedMs)));
            tvMeta.setTextSize(12);
            tvMeta.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
            tvMeta.setPadding(0, dp(2), 0, dp(6));
            row.addView(tvMeta);

            LinearLayout btns = new LinearLayout(ctx);
            btns.setOrientation(LinearLayout.HORIZONTAL);

            if ("wardrive".equals(lf.kind) && lf.name.toLowerCase(Locale.US).endsWith(".csv")) {
                MaterialButton btnMap = smallActionBtn(ctx, "Map", R.color.fh_green);
                btnMap.setOnClickListener(v -> {
                    if (getActivity() instanceof MainActivity) {
                        ((MainActivity) getActivity()).openCsvOnMap(new File(lf.path));
                    }
                });
                btns.addView(btnMap);
            }

            if ("json".equals(lf.kind)) {
                MaterialButton btnInspect = smallActionBtn(ctx, "Inspect", R.color.fh_green);
                btnInspect.setOnClickListener(v -> inspectScanJsonFile(lf));
                btns.addView(btnInspect);
            }

            if ("pcap".equals(lf.kind) || lf.name.toLowerCase(Locale.US).endsWith(".pcap")) {
                MaterialButton btnPcap = smallActionBtn(ctx, "Inspect PCAP", R.color.fh_primary);
                btnPcap.setOnClickListener(v -> PacketViewerDialog.show(requireContext(), new File(lf.path)));
                btns.addView(btnPcap);
            }

            if (!"pcap".equals(lf.kind) && !lf.name.toLowerCase(Locale.US).endsWith(".zip")) {
                MaterialButton btnView = smallActionBtn(ctx, "View", R.color.fh_surface);
                btnView.setOnClickListener(v -> showPreviewDialog(lf));
                btns.addView(btnView);
            }

            MaterialButton btnShare = smallActionBtn(ctx, "Share", R.color.fh_primary);
            btnShare.setOnClickListener(v -> shareLocalFile(lf));
            btns.addView(btnShare);

            MaterialButton btnDl = smallActionBtn(ctx, "Downloads", R.color.fh_primary_dark);
            btnDl.setOnClickListener(v -> {
                String mime = "wardrive".equals(lf.kind) ? "text/csv"
                        : "json".equals(lf.kind) ? "application/json"
                        : "pcap".equals(lf.kind) ? "application/octet-stream" : "text/plain";
                String uri = ble.getLocalLogger().exportToDownloads(new File(lf.path), mime);
                Toast.makeText(ctx, uri != null
                        ? "Copied to Downloads/FIELDHUB/" + lf.name
                        : "Export failed", Toast.LENGTH_SHORT).show();
            });
            btns.addView(btnDl);

            MaterialButton btnDel = smallActionBtn(ctx, "Delete", R.color.fh_red);
            btnDel.setOnClickListener(v -> confirmDeleteLocal(lf));
            btns.addView(btnDel);

            row.addView(btns);
            localFilesBox.addView(row);
        }
    }

    @Override
    public void onStatusUpdated(FieldhubModels.DeviceStatus s) {
        if (tvHeltecSummary == null || getContext() == null) return;
        if (s.fsTotal > 0) {
            double pct = (100.0 * s.fsUsed) / s.fsTotal;
            tvHeltecSummary.setText(String.format(Locale.US,
                    "Heltec LittleFS: %s / %s (%.1f%%)",
                    formatBytes(s.fsUsed), formatBytes(s.fsTotal), pct));
            pbHeltecStorage.setProgress((int) Math.round(pct * 10.0));
        } else {
            tvHeltecSummary.setText("Heltec storage: connect over BLE to check");
            pbHeltecStorage.setProgress(0);
        }
    }

    @Override
    public void onFilesUpdated(List<FieldhubModels.CaptureFile> files) {
        if (remoteFilesBox == null || getContext() == null) return;
        Context ctx = getContext();
        remoteFilesBox.removeAllViews();

        if (files == null || files.isEmpty()) {
            TextView empty = bodyText(ctx, "Heltec temp storage is clean (0 files).");
            empty.setTextColor(ContextCompat.getColor(ctx, R.color.fh_green));
            remoteFilesBox.addView(empty);
            return;
        }

        for (FieldhubModels.CaptureFile cf : files) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_surface_alt));
            row.setPadding(dp(10), dp(8), dp(10), dp(8));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(8);
            row.setLayoutParams(rlp);

            TextView tvName = new TextView(ctx);
            tvName.setText(cf.baseName() + " (" + formatBytes(cf.size) + ")");
            tvName.setTextSize(13);
            tvName.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            tvName.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
            row.addView(tvName);

            LinearLayout btns = new LinearLayout(ctx);
            btns.setOrientation(LinearLayout.HORIZONTAL);
            MaterialButton btnPull = smallActionBtn(ctx, "Pull to Phone", R.color.fh_primary);
            btnPull.setOnClickListener(v -> ble.sendControl("fh dl " + cf.path));
            MaterialButton btnWipe = smallActionBtn(ctx, "Wipe", R.color.fh_red);
            btnWipe.setOnClickListener(v -> confirmDeleteRemote(cf));
            btns.addView(btnPull);
            btns.addView(btnWipe);
            row.addView(btns);
            remoteFilesBox.addView(row);
        }
    }

    @Override
    public void onDownloadUpdated(FieldhubModels.DownloadProgress p) {
        if (dlCard == null || getContext() == null) return;
        boolean show = p.active || !p.message.isEmpty();
        dlCard.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) return;

        lastSavedUri = p.savedUri != null ? p.savedUri : "";
        tvDlTitle.setText(p.active ? "Pulling Temp PCAP from Heltec" : "Last Transfer");

        if (p.active) {
            int permille = p.total > 0 ? (int) Math.min(1000, (p.received * 1000L) / p.total) : 0;
            pbDownload.setVisibility(View.VISIBLE);
            pbDownload.setProgress(permille);
            tvDlDetail.setText(String.format(Locale.US, "%s\n%s / %s (%.1f%%)",
                    p.path, formatBytes(p.received), formatBytes(p.total), permille / 10.0));
            btnDlCancel.setVisibility(View.VISIBLE);
            btnDlShare.setVisibility(View.GONE);
        } else {
            pbDownload.setVisibility(View.GONE);
            tvDlDetail.setText(p.message);
            btnDlCancel.setVisibility(View.GONE);
            btnDlShare.setVisibility(lastSavedUri.isEmpty() ? View.GONE : View.VISIBLE);
        }
    }

    private void inspectScanJsonFile(FieldhubModels.LocalLogFile lf) {
        if (getContext() == null) return;
        try {
            String raw = ble.getLocalLogger().readFullText(lf.path);
            if (raw.trim().isEmpty()) {
                Toast.makeText(getContext(), "JSON file is empty", Toast.LENGTH_SHORT).show();
                return;
            }
            FieldhubModels.ScanResults parsed = FieldhubModels.ScanResults.fromJson(new JSONObject(raw));
            ScanResultsDialog.show(requireContext(), ble, parsed, null);
        } catch (Exception e) {
            Toast.makeText(getContext(), "Invalid scan JSON: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void showPreviewDialog(FieldhubModels.LocalLogFile lf) {
        if (getContext() == null) return;
        String text = ble.getLocalLogger().readPreview(lf.path, 16384);
        if (text.isEmpty()) text = "(empty file)";
        ScrollView sv = new ScrollView(getContext());
        TextView tv = new TextView(getContext());
        tv.setText(text);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextSize(11);
        tv.setPadding(dp(14), dp(10), dp(14), dp(10));
        tv.setTextIsSelectable(true);
        sv.addView(tv);
        new AlertDialog.Builder(getContext())
                .setTitle(lf.name)
                .setView(sv)
                .setPositiveButton("Share", (d, w) -> shareLocalFile(lf))
                .setNegativeButton("Close", null)
                .show();
    }

    private void shareLocalFile(FieldhubModels.LocalLogFile lf) {
        if (getContext() == null) return;
        try {
            File f = new File(lf.path);
            Uri uri = FileProvider.getUriForFile(
                    getContext(), getContext().getPackageName() + ".fileprovider", f);
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("wardrive".equals(lf.kind) ? "text/csv"
                    : "json".equals(lf.kind) ? "application/json" : "*/*");
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(intent, "Share " + lf.name));
        } catch (Exception e) {
            Toast.makeText(getContext(), "Unable to share: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void confirmDeleteLocal(FieldhubModels.LocalLogFile lf) {
        if (getContext() == null) return;
        new AlertDialog.Builder(getContext())
                .setTitle("Delete local file?")
                .setMessage("Remove " + lf.name + " (" + formatBytes(lf.size) + ") from phone app storage?")
                .setPositiveButton("Delete", (d, w) -> {
                    boolean ok = ble.getLocalLogger().deleteLocalFile(lf.path);
                    Toast.makeText(getContext(), ok ? "Deleted " + lf.name : "File is currently open", Toast.LENGTH_SHORT).show();
                    ble.refreshLocalFiles();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmDeleteRemote(FieldhubModels.CaptureFile cf) {
        if (getContext() == null) return;
        new AlertDialog.Builder(getContext())
                .setTitle("Wipe Heltec temp file?")
                .setMessage("Delete " + cf.path + " (" + formatBytes(cf.size) + ") from Heltec flash?")
                .setPositiveButton("Wipe", (d, w) -> ble.sendControl("fh rm " + cf.path))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void shareSavedUri() {
        if (lastSavedUri.isEmpty() || getContext() == null) return;
        try {
            Uri uri = Uri.parse(lastSavedUri);
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(intent, "Share FIELDHUB Capture"));
        } catch (Exception e) {
            Toast.makeText(getContext(), "Unable to share file: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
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

    private MaterialButton smallActionBtn(Context ctx, String text, int bgColorRes) {
        MaterialButton b = actionBtn(ctx, text, bgColorRes);
        b.setTextSize(11);
        b.setMinHeight(0);
        b.setMinWidth(0);
        b.setMinimumHeight(dp(30));
        b.setMinimumWidth(0);
        b.setInsetTop(0);
        b.setInsetBottom(0);
        b.setPadding(dp(10), dp(4), dp(10), dp(4));
        return b;
    }

    private int dp(int v) {
        return Math.round(v * requireContext().getResources().getDisplayMetrics().density);
    }
}
