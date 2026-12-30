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
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;

import java.util.List;
import java.util.Locale;

/**
 * Internal 16 MB flash (LittleFS) capture browser & CRC32-verified BLE binary downloader.
 * Files are saved to Downloads/FIELDHUB on the Android device.
 */
public class CapturesFragment extends Fragment implements FieldhubBleManager.Listener {

    private FieldhubBleManager ble;

    private TextView tvStorageSummary;
    private ProgressBar pbStorage;

    private LinearLayout dlCard;
    private TextView tvDlTitle;
    private TextView tvDlDetail;
    private ProgressBar pbDownload;
    private MaterialButton btnDlCancel;
    private MaterialButton btnDlShare;

    private LinearLayout filesBox;
    private String lastSavedUri = "";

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

        // Storage summary card
        LinearLayout storageCard = card(ctx);
        storageCard.addView(sectionTitle(ctx, "Internal Flash Storage (LittleFS)"));
        tvStorageSummary = bodyText(ctx, "Waiting for Heltec storage metrics...");
        storageCard.addView(tvStorageSummary);

        pbStorage = new ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal);
        pbStorage.setMax(1000);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(8));
        pbLp.topMargin = dp(4);
        pbLp.bottomMargin = dp(8);
        pbStorage.setLayoutParams(pbLp);
        storageCard.addView(pbStorage);

        LinearLayout hdrRow = new LinearLayout(ctx);
        hdrRow.setOrientation(LinearLayout.HORIZONTAL);
        MaterialButton btnRefresh = actionBtn(ctx, "Refresh List", R.color.fh_primary);
        btnRefresh.setOnClickListener(v -> {
            ble.sendControl("fh status");
            ble.sendControl("fh files");
        });
        hdrRow.addView(btnRefresh);
        storageCard.addView(hdrRow);
        root.addView(storageCard);

        // Download progress / last saved card
        dlCard = card(ctx);
        dlCard.setVisibility(View.GONE);
        tvDlTitle = sectionTitle(ctx, "Transfer");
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
        btnDlShare.setOnClickListener(v -> shareSavedFile());
        dlBtns.addView(btnDlCancel);
        dlBtns.addView(btnDlShare);
        dlCard.addView(dlBtns);
        root.addView(dlCard);

        // Capture files card
        LinearLayout listCard = card(ctx);
        listCard.addView(sectionTitle(ctx, "Saved Captures (.pcap, .csv, wardrive)"));
        filesBox = new LinearLayout(ctx);
        filesBox.setOrientation(LinearLayout.VERTICAL);
        listCard.addView(filesBox);
        root.addView(listCard);

        return scroll;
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
    public void onStatusUpdated(FieldhubModels.DeviceStatus s) {
        if (tvStorageSummary == null || getContext() == null) return;
        if (s.fsTotal > 0) {
            double pct = (100.0 * s.fsUsed) / s.fsTotal;
            tvStorageSummary.setText(String.format(Locale.US,
                    "Used: %s / %s (%.1f%%) · Free: %s",
                    formatBytes(s.fsUsed), formatBytes(s.fsTotal), pct,
                    formatBytes(Math.max(0, s.fsTotal - s.fsUsed))));
            pbStorage.setProgress((int) Math.round(pct * 10.0));
        } else {
            tvStorageSummary.setText("LittleFS partition size unavailable");
            pbStorage.setProgress(0);
        }
    }

    @Override
    public void onFilesUpdated(List<FieldhubModels.CaptureFile> files) {
        if (filesBox == null || getContext() == null) return;
        Context ctx = getContext();
        filesBox.removeAllViews();

        if (files == null || files.isEmpty()) {
            TextView empty = bodyText(ctx,
                    "No capture files on LittleFS yet.\nRun pcap/wardrive scans (e.g. sniffpmkid, sniffraw, wardrive) and press Refresh List.");
            empty.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
            filesBox.addView(empty);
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
            tvName.setText(cf.baseName());
            tvName.setTextSize(14);
            tvName.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            tvName.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
            row.addView(tvName);

            TextView tvMeta = new TextView(ctx);
            tvMeta.setText(cf.path + "  ·  " + formatBytes(cf.size));
            tvMeta.setTextSize(12);
            tvMeta.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
            tvMeta.setPadding(0, dp(2), 0, dp(6));
            row.addView(tvMeta);

            LinearLayout btns = new LinearLayout(ctx);
            btns.setOrientation(LinearLayout.HORIZONTAL);

            MaterialButton btnDl = actionBtn(ctx, "Download to Phone", R.color.fh_primary);
            btnDl.setOnClickListener(v -> ble.sendControl("fh dl " + cf.path));

            MaterialButton btnRm = actionBtn(ctx, "Delete", R.color.fh_red);
            btnRm.setOnClickListener(v -> confirmDelete(cf));

            btns.addView(btnDl);
            btns.addView(btnRm);
            row.addView(btns);
            filesBox.addView(row);
        }
    }

    @Override
    public void onDownloadUpdated(FieldhubModels.DownloadProgress p) {
        if (dlCard == null || getContext() == null) return;
        boolean show = p.active || !p.message.isEmpty();
        dlCard.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) return;

        lastSavedUri = p.savedUri != null ? p.savedUri : "";
        tvDlTitle.setText(p.active ? "BLE Transfer In Progress" : "Last Transfer");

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

    private void confirmDelete(FieldhubModels.CaptureFile cf) {
        if (getContext() == null) return;
        new AlertDialog.Builder(getContext())
                .setTitle("Delete capture?")
                .setMessage("Remove " + cf.path + " (" + formatBytes(cf.size) + ") from Heltec LittleFS?")
                .setPositiveButton("Delete", (d, w) -> ble.sendControl("fh rm " + cf.path))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void shareSavedFile() {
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
        l.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_surface));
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
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        tv.setPadding(0, dp(2), 0, dp(6));
        return tv;
    }

    private TextView bodyText(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(13);
        tv.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        tv.setPadding(0, dp(2), 0, dp(4));
        return tv;
    }

    private MaterialButton actionBtn(Context ctx, String text, int bgColorRes) {
        MaterialButton b = new MaterialButton(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(0xFFFFFFFF);
        b.setBackgroundTintList(ContextCompat.getColorStateList(ctx, bgColorRes));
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
