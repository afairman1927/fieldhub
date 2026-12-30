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
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;

import java.util.Locale;

/**
 * GPS & Hardware Telemetry tab:
 * - Onboard Heltec V4.3 R2 SH1.25-8P GNSS status, coordinates, Maps launch, and wardrive shortcuts
 * - Battery (V & %), Heap, PSRAM, LittleFS, active scan, BT timer, uptime
 * - Optional Wi-Fi STA join/off for Reticulum UDP bridging when Wi-Fi scanning is idle
 */
public class TelemetryFragment extends Fragment implements FieldhubBleManager.Listener {

    private FieldhubBleManager ble;

    private TextView tvGpsStatus;
    private TextView tvGpsCoords;
    private TextView tvHwStats;
    private EditText etWifiSsid;
    private EditText etWifiPass;
    private FieldhubModels.DeviceStatus currentStatus = new FieldhubModels.DeviceStatus();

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

        // GPS card
        LinearLayout gpsCard = card(ctx);
        gpsCard.addView(sectionTitle(ctx, "GNSS / GPS (Heltec V4.3 SH1.25-8P)"));
        tvGpsStatus = bodyText(ctx, "Waiting for GPS telemetry...");
        gpsCard.addView(tvGpsStatus);

        tvGpsCoords = bodyText(ctx, "Lat / Lon: --");
        tvGpsCoords.setTypeface(Typeface.MONOSPACE);
        gpsCard.addView(tvGpsCoords);

        LinearLayout gpsBtns1 = new LinearLayout(ctx);
        gpsBtns1.setOrientation(LinearLayout.HORIZONTAL);
        MaterialButton btnCopy = actionBtn(ctx, "Copy Coords", R.color.fh_surface_alt);
        btnCopy.setOnClickListener(v -> copyCoords());
        MaterialButton btnMaps = actionBtn(ctx, "Open Maps", R.color.fh_primary);
        btnMaps.setOnClickListener(v -> openInMaps());
        MaterialButton btnRefresh = actionBtn(ctx, "Refresh", R.color.fh_surface_alt);
        btnRefresh.setOnClickListener(v -> ble.sendControl("fh status"));
        gpsBtns1.addView(btnCopy);
        gpsBtns1.addView(btnMaps);
        gpsBtns1.addView(btnRefresh);
        gpsCard.addView(gpsBtns1);

        gpsCard.addView(fieldLabel(ctx, "Quick Marauder GPS / Wardrive Commands"));
        LinearLayout gpsBtns2 = new LinearLayout(ctx);
        gpsBtns2.setOrientation(LinearLayout.HORIZONTAL);
        addQuickCli(ctx, gpsBtns2, "gpsdata", "gpsdata", R.color.fh_surface_alt);
        addQuickCli(ctx, gpsBtns2, "gpstracker", "gpstracker", R.color.fh_surface_alt);
        addQuickCli(ctx, gpsBtns2, "gpspoi", "gpspoi", R.color.fh_surface_alt);
        addQuickCli(ctx, gpsBtns2, "wardrive", "wardrive", R.color.fh_green);
        gpsCard.addView(gpsBtns2);
        root.addView(gpsCard);

        // Hardware telemetry card
        LinearLayout hwCard = card(ctx);
        hwCard.addView(sectionTitle(ctx, "Heltec V4.3 R2 System Telemetry"));
        tvHwStats = bodyText(ctx, "Waiting for device status...");
        tvHwStats.setTypeface(Typeface.MONOSPACE);
        hwCard.addView(tvHwStats);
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

    private void addQuickCli(Context ctx, LinearLayout row, String label, String cmd, int bgRes) {
        MaterialButton b = actionBtn(ctx, label, bgRes);
        b.setTextSize(12);
        b.setPadding(dp(8), dp(4), dp(8), dp(4));
        b.setOnClickListener(v -> {
            ble.sendCliCommand(cmd, true);
            Toast.makeText(ctx, "Sent: " + cmd, Toast.LENGTH_SHORT).show();
        });
        row.addView(b);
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
        currentStatus = s;
        if (tvGpsStatus == null || getContext() == null) return;
        Context ctx = getContext();

        if (s.gpsFix) {
            tvGpsStatus.setText("LOCKED · " + s.gpsSats + " satellites" +
                    (s.gpsDt.isEmpty() ? "" : (" · " + s.gpsDt)));
            tvGpsStatus.setTextColor(ContextCompat.getColor(ctx, R.color.fh_green));
            tvGpsCoords.setText(String.format(Locale.US,
                    "Lat: %s\nLon: %s\nAlt: %.1f m · Acc: %.1f m",
                    s.lat, s.lon, s.alt, s.acc));
        } else if (s.gpsOk) {
            tvGpsStatus.setText("GNSS detected · Searching for fix (" + s.gpsSats + " sats)");
            tvGpsStatus.setTextColor(ContextCompat.getColor(ctx, R.color.fh_amber));
            tvGpsCoords.setText("Lat / Lon: waiting for sky lock...");
        } else {
            tvGpsStatus.setText("No GNSS module detected on SH1.25-8P (GPIO 39/38)");
            tvGpsStatus.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
            tvGpsCoords.setText("Lat / Lon: --");
        }

        StringBuilder hw = new StringBuilder();
        hw.append("Board:   ").append(s.hw).append('\n');
        hw.append("Build:   ").append(s.ver.isEmpty() ? "--" : s.ver).append('\n');
        hw.append("Scan:    ").append(s.scan.isEmpty() ? "Idle" : s.scan);
        if (s.btPaused) {
            hw.append(" (BT pause");
            if (s.btRem > 0) hw.append(", ").append(s.btRem).append("s left");
            hw.append(')');
        }
        hw.append('\n');
        hw.append("BT Auto: ").append(s.btTimer > 0 ? (s.btTimer + "s") : "Manual (PRG 5s)").append('\n');
        if (s.batPct >= 0) {
            hw.append(String.format(Locale.US, "Battery: %d%% (%d mV)\n", s.batPct, s.batMv));
        } else {
            hw.append("Battery: --\n");
        }
        hw.append(String.format(Locale.US, "Heap:    %.1f KB free\n", s.heap / 1024.0));
        hw.append(String.format(Locale.US, "PSRAM:   %.1f KB free\n", s.psram / 1024.0));
        if (s.fsTotal > 0) {
            hw.append(String.format(Locale.US, "Flash:   %.1f KB / %.2f MB\n",
                    s.fsUsed / 1024.0, s.fsTotal / (1024.0 * 1024.0)));
        }
        hw.append("Uptime:  ").append(formatUptime(s.uptime)).append('\n');
        hw.append("RNS:     ").append(s.rns.isEmpty() ? "--" : s.rns).append('\n');
        hw.append("Wi-Fi:   ").append(s.wifiIp.isEmpty() ? "Disconnected" : s.wifiIp).append('\n');
        hw.append("Note:    ").append(s.note.isEmpty() ? "--" : s.note);
        tvHwStats.setText(hw.toString());
    }

    private void copyCoords() {
        if (getContext() == null) return;
        if (!currentStatus.gpsFix) {
            Toast.makeText(getContext(), "No GPS fix yet", Toast.LENGTH_SHORT).show();
            return;
        }
        String coords = currentStatus.lat + ", " + currentStatus.lon;
        ClipboardManager cm = (ClipboardManager) getContext().getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("FIELDHUB GPS", coords));
            Toast.makeText(getContext(), "Copied " + coords, Toast.LENGTH_SHORT).show();
        }
    }

    private void openInMaps() {
        if (getContext() == null) return;
        if (!currentStatus.gpsFix) {
            Toast.makeText(getContext(), "No GPS fix yet", Toast.LENGTH_SHORT).show();
            return;
        }
        String uriStr = String.format(Locale.US, "geo:%s,%s?q=%s,%s(FIELDHUB)",
                currentStatus.lat, currentStatus.lon, currentStatus.lat, currentStatus.lon);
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

    private TextView fieldLabel(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        tv.setPadding(0, dp(8), 0, dp(4));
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

    private EditText darkEdit(Context ctx, String hint, int inputType) {
        EditText et = new EditText(ctx);
        et.setHint(hint);
        et.setInputType(inputType);
        et.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        et.setHintTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        et.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_bg));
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
