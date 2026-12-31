package com.fieldhub.ble;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.*;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;

import java.util.List;
import java.util.Locale;

/**
 * Live Marauder CLI console, Phone-GPS Wardriving banner, categorized Wi-Fi, Flock/Tracker/BT,
 * and List/Info quick-scan chips, interactive Tools picker (Foxhunt, CSI Motion, RemoteID,
 * Recon, Channel/Lists, LAN Discovery), BT auto-stop timer selector, and 6 editable NVS macros.
 */
public class ConsoleFragment extends Fragment implements FieldhubBleManager.Listener {

    private FieldhubBleManager ble;
    private TextView tvLog;
    private ScrollView scrollView;
    private EditText etCmd;
    private LinearLayout macrosRow;
    private TextView tvBtTimer;
    private TextView tvWardriveBanner;
    private MaterialButton btnWardriveToggle;
    private boolean autoScroll = true;

    private FieldhubModels.LoggingState latestLogging = new FieldhubModels.LoggingState();
    private FieldhubModels.PhoneGpsState latestPhoneGps = new FieldhubModels.PhoneGpsState();

    private static final String[] WIFI_CMDS = {
            "scanall", "sniffbeacon", "sniffprobe", "sniffdeauth", "sniffraw",
            "sniffpinescan", "sniffmultissid", "mactrack", "packetcount", "recon wifi"
    };
    private static final String[] TRACKER_BT_CMDS = {
            "sniffbt -t flock", "sniffbt -t airtag", "sniffbt -t flipper",
            "sniffbt -t meta", "sniffbt -t ibeacon", "sniffbt",
            "sniffskim", "remoteid scan", "recon ble"
    };
    private static final String[] INFO_CMDS = {
            "list -a", "list -c", "list -s", "list -p", "list -b",
            "list -t", "list -f", "list -x", "list -m", "list -i",
            "remoteid list", "recon status", "csimotion status",
            "info", "settings", "help"
    };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        Context ctx = requireContext();
        ble = FieldhubBleManager.get(ctx);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(10), dp(8), dp(10), dp(8));

        // Phone-GPS Wardrive + Local Logging action strip
        LinearLayout wdBar = new LinearLayout(ctx);
        wdBar.setOrientation(LinearLayout.HORIZONTAL);
        wdBar.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_surface));
        wdBar.setPadding(dp(8), dp(6), dp(8), dp(6));
        LinearLayout.LayoutParams wdBarLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wdBarLp.bottomMargin = dp(4);
        wdBar.setLayoutParams(wdBarLp);

        btnWardriveToggle = smallBtn(ctx, "Start Wardrive (Phone GPS)", R.color.fh_green);
        btnWardriveToggle.setOnClickListener(v -> {
            if (latestLogging.wardriveActive) {
                ble.stopAllScans();
            } else if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).requestLocationAndStartWardrive();
            } else {
                ble.startPhoneWardrive();
            }
        });
        wdBar.addView(btnWardriveToggle);

        tvWardriveBanner = new TextView(ctx);
        tvWardriveBanner.setText("Local logging ON (phone storage)");
        tvWardriveBanner.setTextSize(11);
        tvWardriveBanner.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        tvWardriveBanner.setPadding(dp(6), dp(4), 0, dp(4));
        wdBar.addView(tvWardriveBanner, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(wdBar);

        // Quick-scan chips rows
        root.addView(makeChipRow(ctx, "Wi-Fi", WIFI_CMDS, R.color.fh_primary));
        root.addView(makeChipRow(ctx, "Flock/BT", TRACKER_BT_CMDS, R.color.fh_amber));
        root.addView(makeChipRow(ctx, "Lists", INFO_CMDS, R.color.fh_surface_alt));

        // Tools + BT timer + log actions toolbar
        LinearLayout tools = new LinearLayout(ctx);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        tools.setPadding(0, dp(4), 0, dp(4));

        MaterialButton btnTools = smallBtn(ctx, "Tools", R.color.fh_primary);
        btnTools.setOnClickListener(v -> showToolsMenu());
        tools.addView(btnTools);

        tvBtTimer = new TextView(ctx);
        tvBtTimer.setText("BT: 45s");
        tvBtTimer.setTextColor(ContextCompat.getColor(ctx, R.color.fh_amber));
        tvBtTimer.setTextSize(12);
        tvBtTimer.setPadding(dp(4), dp(6), dp(8), dp(6));
        tvBtTimer.setOnClickListener(v -> showBtTimerPicker());
        tools.addView(tvBtTimer);

        MaterialButton btnClear = smallBtn(ctx, "Clear", R.color.fh_surface_alt);
        btnClear.setOnClickListener(v -> ble.clearConsole());
        tools.addView(btnClear);

        MaterialButton btnCopy = smallBtn(ctx, "Copy", R.color.fh_surface_alt);
        btnCopy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("FIELDHUB Log", ble.getConsoleText()));
                Toast.makeText(ctx, "Console copied", Toast.LENGTH_SHORT).show();
            }
        });
        tools.addView(btnCopy);

        CheckBox cbAuto = new CheckBox(ctx);
        cbAuto.setText("Scroll");
        cbAuto.setChecked(true);
        cbAuto.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        cbAuto.setTextSize(11);
        cbAuto.setOnCheckedChangeListener((b, checked) -> autoScroll = checked);
        tools.addView(cbAuto);
        root.addView(tools);

        // Macros horizontal strip (tap to run, long-press to edit)
        HorizontalScrollView macroScroll = new HorizontalScrollView(ctx);
        macroScroll.setHorizontalScrollBarEnabled(false);
        macrosRow = new LinearLayout(ctx);
        macrosRow.setOrientation(LinearLayout.HORIZONTAL);
        macroScroll.addView(macrosRow);
        root.addView(macroScroll);

        // Monospace terminal view
        scrollView = new ScrollView(ctx);
        scrollView.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_terminal_bg));
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollLp.topMargin = dp(4);
        scrollLp.bottomMargin = dp(6);
        scrollView.setLayoutParams(scrollLp);

        tvLog = new TextView(ctx);
        tvLog.setTypeface(Typeface.MONOSPACE);
        tvLog.setTextSize(12);
        tvLog.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        tvLog.setPadding(dp(8), dp(8), dp(8), dp(8));
        tvLog.setTextIsSelectable(true);
        scrollView.addView(tvLog);
        root.addView(scrollView);

        // Command input bar
        LinearLayout inputRow = new LinearLayout(ctx);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);

        etCmd = new EditText(ctx);
        etCmd.setHint("Marauder or fh command (e.g. sniffbt -t flock)");
        etCmd.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        etCmd.setHintTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        etCmd.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_surface));
        etCmd.setPadding(dp(10), dp(8), dp(10), dp(8));
        etCmd.setSingleLine(true);
        etCmd.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        etCmd.setImeOptions(EditorInfo.IME_ACTION_SEND);
        etCmd.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                sendInput();
                return true;
            }
            return false;
        });
        inputRow.addView(etCmd, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        MaterialButton btnSend = smallBtn(ctx, "Send", R.color.fh_primary);
        btnSend.setOnClickListener(v -> sendInput());
        inputRow.addView(btnSend);
        root.addView(inputRow);

        return root;
    }

    private void showToolsMenu() {
        String[] items = {
                "Flock & Tracker Detectors",
                "Foxhunt (Signal Strength)",
                "CSI Motion Monitor",
                "RemoteID Drone Tracker",
                "Recon Mission",
                "Channel, Lists & Geofence",
                "LAN Discovery (Ping / ARP / Ports)"
        };
        new AlertDialog.Builder(requireContext())
                .setTitle("FIELDHUB Marauder Tools")
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0: showFlockTrackerDialog(); break;
                        case 1: showFoxhuntDialog(); break;
                        case 2: showCsiMotionDialog(); break;
                        case 3: showRemoteIdDialog(); break;
                        case 4: showReconDialog(); break;
                        case 5: showListsChannelDialog(); break;
                        case 6: showLanDiscoveryDialog(); break;
                    }
                })
                .show();
    }

    private void showFlockTrackerDialog() {
        String[] labels = {
                "Flock Camera Detector (sniffbt -t flock)",
                "AirTag / FindMy Detector (sniffbt -t airtag)",
                "Flipper Zero Detector (sniffbt -t flipper)",
                "Meta Glasses Detector (sniffbt -t meta)",
                "iBeacon Detector (sniffbt -t ibeacon)",
                "BLE Card Skimmer Detector (sniffskim)",
                "Wi-Fi Pineapple Detector (sniffpinescan)",
                "Multi-SSID Beacon Detector (sniffmultissid)",
                "Follower / MAC Tracker (mactrack)"
        };
        String[] cmds = {
                "sniffbt -t flock", "sniffbt -t airtag", "sniffbt -t flipper",
                "sniffbt -t meta", "sniffbt -t ibeacon", "sniffskim",
                "sniffpinescan", "sniffmultissid", "mactrack"
        };
        new AlertDialog.Builder(requireContext())
                .setTitle("Flock & Tracker Detectors")
                .setItems(labels, (d, which) -> ble.sendCliCommand(cmds[which], true))
                .show();
    }

    private void showFoxhuntDialog() {
        Context ctx = requireContext();
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(10));

        String[] types = {
                "Wi-Fi AP (-w <ap_idx>)",
                "Wi-Fi Station (-s <ap_idx> <sta_idx>)",
                "BLE Device (-b <ble_idx>)",
                "FindMy / AirTag (-t <idx>)",
                "Flipper Zero (-f <idx>)",
                "PineScan (-p <idx>)",
                "MultiSSID (-m <idx>)"
        };
        String[] flags = {"-w", "-s", "-b", "-t", "-f", "-p", "-m"};

        Spinner spType = new Spinner(ctx);
        ArrayAdapter<String> ad = new ArrayAdapter<>(ctx, android.R.layout.simple_spinner_item, types);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spType.setAdapter(ad);
        box.addView(spType);

        EditText etIdx = new EditText(ctx);
        etIdx.setHint("Index (or 'apIdx staIdx' for -s)");
        etIdx.setInputType(InputType.TYPE_CLASS_TEXT);
        box.addView(etIdx);

        new AlertDialog.Builder(ctx)
                .setTitle("Foxhunt (RSSI Tracker)")
                .setView(box)
                .setPositiveButton("Start Foxhunt", (d, w) -> {
                    String args = etIdx.getText().toString().trim();
                    if (args.isEmpty()) {
                        Toast.makeText(ctx, "Enter a target index (run list first)", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    String flag = flags[spType.getSelectedItemPosition()];
                    ble.sendCliCommand("foxhunt " + flag + " " + args, true);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showCsiMotionDialog() {
        Context ctx = requireContext();
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(10));

        EditText etApIdx = new EditText(ctx);
        etApIdx.setHint("AP index from 'list -a' (e.g. 0)");
        etApIdx.setInputType(InputType.TYPE_CLASS_NUMBER);
        box.addView(etApIdx);

        new AlertDialog.Builder(ctx)
                .setTitle("CSI Motion Monitor")
                .setMessage("Run scanall + stopscan + list -a first, then enter a nearby AP index. Keep Heltec still for 30s to calibrate.")
                .setView(box)
                .setPositiveButton("Start", (d, w) -> {
                    String idx = etApIdx.getText().toString().trim();
                    if (idx.isEmpty()) idx = "0";
                    ble.sendCliCommand("csimotion start " + idx, true);
                })
                .setNeutralButton("Recalibrate", (d, w) -> ble.sendCliCommand("csimotion recalibrate", true))
                .setNegativeButton("Status", (d, w) -> ble.sendCliCommand("csimotion status", true))
                .show();
    }

    private void showRemoteIdDialog() {
        Context ctx = requireContext();
        String[] labels = {
                "Scan all RemoteID drones (remoteid scan)",
                "List detected drones (remoteid list)",
                "Track drone by index (remoteid track <idx>)",
                "Clear RemoteID list (remoteid clear)"
        };
        new AlertDialog.Builder(ctx)
                .setTitle("RemoteID Drone Receiver")
                .setItems(labels, (d, which) -> {
                    if (which == 0) ble.sendCliCommand("remoteid scan", true);
                    else if (which == 1) ble.sendCliCommand("remoteid list", true);
                    else if (which == 3) ble.sendCliCommand("remoteid clear", true);
                    else promptSingleArg("Track RemoteID Index", "Drone index (from remoteid list)",
                            InputType.TYPE_CLASS_NUMBER, idx -> ble.sendCliCommand("remoteid track " + idx, true));
                })
                .show();
    }

    private void showReconDialog() {
        String[] labels = {
                "Start Wi-Fi Recon (recon wifi)",
                "Start BLE Recon (recon ble)",
                "Recon Status (recon status)",
                "Stop Recon (recon stop)"
        };
        String[] cmds = {"recon wifi", "recon ble", "recon status", "recon stop"};
        new AlertDialog.Builder(requireContext())
                .setTitle("Recon Mission")
                .setItems(labels, (d, which) -> ble.sendCliCommand(cmds[which], true))
                .show();
    }

    private void showListsChannelDialog() {
        String[] labels = {
                "Set Wi-Fi Channel (channel -s <1-14>)",
                "Show Current Channel (channel)",
                "AP Detailed Info (info -a <idx>)",
                "Select AP Index(es) (select -a <idx>)",
                "Clear AP List (clearlist -a)",
                "Clear Station List (clearlist -c)",
                "Clear SSID List (clearlist -s)",
                "List Geofences (geofence list)"
        };
        new AlertDialog.Builder(requireContext())
                .setTitle("Channel, Lists & Geofence")
                .setItems(labels, (d, which) -> {
                    switch (which) {
                        case 0:
                            promptSingleArg("Set Wi-Fi Channel", "Channel 1-14", InputType.TYPE_CLASS_NUMBER,
                                    ch -> ble.sendCliCommand("channel -s " + ch, true));
                            break;
                        case 1: ble.sendCliCommand("channel", true); break;
                        case 2:
                            promptSingleArg("AP Info", "AP index from list -a", InputType.TYPE_CLASS_NUMBER,
                                    idx -> ble.sendCliCommand("info -a " + idx, true));
                            break;
                        case 3:
                            promptSingleArg("Select APs", "Comma-separated indices (e.g. 0,2)", InputType.TYPE_CLASS_TEXT,
                                    idx -> ble.sendCliCommand("select -a " + idx, true));
                            break;
                        case 4: ble.sendCliCommand("clearlist -a", true); break;
                        case 5: ble.sendCliCommand("clearlist -c", true); break;
                        case 6: ble.sendCliCommand("clearlist -s", true); break;
                        case 7: ble.sendCliCommand("geofence list", true); break;
                    }
                })
                .show();
    }

    private void showLanDiscoveryDialog() {
        String[] labels = {
                "Ping Scan Subnet (pingscan)",
                "ARP Discovery (arpscan)",
                "List Discovered IPs (list -i)",
                "Port Scan Host by IP Index (portscan -a -t <idx>)",
                "Port Scan Subnet Service (portscan -s http/ssh/https)"
        };
        new AlertDialog.Builder(requireContext())
                .setTitle("LAN Discovery (after join)")
                .setItems(labels, (d, which) -> {
                    switch (which) {
                        case 0: ble.sendCliCommand("pingscan", true); break;
                        case 1: ble.sendCliCommand("arpscan", true); break;
                        case 2: ble.sendCliCommand("list -i", true); break;
                        case 3:
                            promptSingleArg("Port Scan Host", "IP index from list -i", InputType.TYPE_CLASS_NUMBER,
                                    idx -> ble.sendCliCommand("portscan -a -t " + idx, true));
                            break;
                        case 4:
                            promptSingleArg("Port Scan Service", "ssh / telnet / dns / http / smtp / https / rdp",
                                    InputType.TYPE_CLASS_TEXT,
                                    svc -> ble.sendCliCommand("portscan -s " + svc, true));
                            break;
                    }
                })
                .show();
    }

    private interface ArgCallback {
        void onSubmit(String value);
    }

    private void promptSingleArg(String title, String hint, int inputType, ArgCallback cb) {
        Context ctx = requireContext();
        EditText et = new EditText(ctx);
        et.setHint(hint);
        et.setInputType(inputType);
        et.setPadding(dp(16), dp(10), dp(16), dp(10));
        new AlertDialog.Builder(ctx)
                .setTitle(title)
                .setView(et)
                .setPositiveButton("Run", (d, w) -> {
                    String val = et.getText().toString().trim();
                    if (!val.isEmpty()) cb.onSubmit(val);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private View makeChipRow(Context ctx, String label, String[] cmds, int bgColorRes) {
        LinearLayout wrap = new LinearLayout(ctx);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        wrap.setPadding(0, dp(2), 0, dp(2));

        TextView tv = new TextView(ctx);
        tv.setText(label + ": ");
        tv.setTextSize(11);
        tv.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        tv.setPadding(0, dp(6), dp(4), dp(6));
        wrap.addView(tv);

        HorizontalScrollView hsv = new HorizontalScrollView(ctx);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (String cmd : cmds) {
            MaterialButton b = smallBtn(ctx, cmd, bgColorRes);
            b.setOnClickListener(v -> ble.sendCliCommand(cmd, true));
            row.addView(b);
        }
        hsv.addView(row);
        wrap.addView(hsv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return wrap;
    }

    private MaterialButton smallBtn(Context ctx, String text, int bgColorRes) {
        MaterialButton b = new MaterialButton(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(11);
        b.setTextColor(0xFFFFFFFF);
        b.setBackgroundTintList(ContextCompat.getColorStateList(ctx, bgColorRes));
        b.setMinHeight(0);
        b.setMinWidth(0);
        b.setMinimumHeight(dp(30));
        b.setMinimumWidth(0);
        b.setInsetTop(0);
        b.setInsetBottom(0);
        b.setPadding(dp(10), dp(4), dp(10), dp(4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(4);
        b.setLayoutParams(lp);
        return b;
    }

    private void sendInput() {
        String text = etCmd.getText().toString().trim();
        if (text.isEmpty()) return;
        String low = text.toLowerCase(Locale.US);
        if ("wardrive".equals(low) && getActivity() instanceof MainActivity) {
            etCmd.setText("");
            ((MainActivity) getActivity()).requestLocationAndStartWardrive();
            return;
        }
        ble.sendCliCommand(text, true);
        etCmd.setText("");
    }

    private void showBtTimerPicker() {
        final int[] options = {0, 20, 30, 45, 60, 120, 300};
        String[] labels = {
                "Manual (hold PRG 5s to resume BLE)",
                "20 seconds auto-resume",
                "30 seconds auto-resume",
                "45 seconds auto-resume (default)",
                "60 seconds auto-resume",
                "120 seconds auto-resume",
                "300 seconds auto-resume"
        };
        new AlertDialog.Builder(requireContext())
                .setTitle("BT Scan Auto-Stop Timer")
                .setItems(labels, (d, which) -> ble.sendControl("fh bt_timer " + options[which]))
                .show();
    }

    private void showMacroEditor(FieldhubModels.MacroSlot slot) {
        Context ctx = requireContext();
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(10));

        EditText etName = new EditText(ctx);
        etName.setHint("Macro name (max 20 chars)");
        etName.setText(slot.name);
        box.addView(etName);

        EditText etCmds = new EditText(ctx);
        etCmds.setHint("One command per line, e.g.\nscanall\nwait 15000\nstopscan");
        etCmds.setLines(5);
        etCmds.setGravity(android.view.Gravity.TOP);
        etCmds.setText(slot.cmds);
        box.addView(etCmds);

        new AlertDialog.Builder(ctx)
                .setTitle("Edit Macro " + (slot.index + 1))
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    String name = etName.getText().toString().trim().replace("|", "");
                    String cmds = etCmds.getText().toString().replace("\r", "").replace("\n", "\\n");
                    ble.sendControl("fh macro_set " + slot.index + " " + name + "|" + cmds);
                })
                .setNeutralButton("Run", (d, w) -> ble.sendControl("fh macro_run " + slot.index))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void updateWardriveBanner() {
        if (tvWardriveBanner == null || btnWardriveToggle == null || getContext() == null) return;
        Context ctx = getContext();
        if (latestLogging.wardriveActive) {
            btnWardriveToggle.setText("Stop Wardrive");
            btnWardriveToggle.setBackgroundTintList(ContextCompat.getColorStateList(ctx, R.color.fh_red));
            String gpsStr = latestPhoneGps.hasFix
                    ? String.format(Locale.US, "GPS ±%.0fm (%d sat)", latestPhoneGps.accuracy, latestPhoneGps.satsUsed)
                    : "Acquiring GPS fix...";
            String extra = latestLogging.wardriveUnfixedAps > 0
                    ? (" · " + latestLogging.wardriveUnfixedAps + " awaiting fix")
                    : "";
            tvWardriveBanner.setText(latestLogging.wardriveLoggedAps + " APs logged" + extra + " · " + gpsStr);
            tvWardriveBanner.setTextColor(ContextCompat.getColor(ctx,
                    latestPhoneGps.hasFix ? R.color.fh_green : R.color.fh_amber));
        } else {
            btnWardriveToggle.setText("Start Wardrive (Phone GPS)");
            btnWardriveToggle.setBackgroundTintList(ContextCompat.getColorStateList(ctx, R.color.fh_green));
            if (latestLogging.scanLogActive) {
                tvWardriveBanner.setText("Logging -> " + latestLogging.activeScanFile
                        + " (" + latestLogging.scanLinesLogged + " lines)");
                tvWardriveBanner.setTextColor(ContextCompat.getColor(ctx, R.color.fh_primary));
            } else {
                tvWardriveBanner.setText(latestLogging.phoneOnlyMode
                        ? "Phone-only logging ON (Heltec flash unused)"
                        : "Heltec flash logging enabled");
                tvWardriveBanner.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
            }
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
    public void onConsoleUpdated(String fullText) {
        if (tvLog == null) return;
        tvLog.setText(fullText);
        if (autoScroll && scrollView != null) {
            scrollView.post(() -> scrollView.fullScroll(View.FOCUS_DOWN));
        }
    }

    @Override
    public void onStatusUpdated(FieldhubModels.DeviceStatus status) {
        if (tvBtTimer != null) {
            tvBtTimer.setText(status.btTimer == 0 ? "BT: Manual" : ("BT: " + status.btTimer + "s"));
        }
    }

    @Override
    public void onLoggingUpdated(FieldhubModels.LoggingState logging) {
        latestLogging = logging;
        updateWardriveBanner();
    }

    @Override
    public void onPhoneGpsUpdated(FieldhubModels.PhoneGpsState gps) {
        latestPhoneGps = gps;
        updateWardriveBanner();
    }

    @Override
    public void onMacrosUpdated(List<FieldhubModels.MacroSlot> macros) {
        if (macrosRow == null || getContext() == null) return;
        macrosRow.removeAllViews();
        Context ctx = getContext();
        TextView lbl = new TextView(ctx);
        lbl.setText("Macros (hold=edit): ");
        lbl.setTextSize(11);
        lbl.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        lbl.setPadding(0, dp(6), dp(4), dp(6));
        macrosRow.addView(lbl);
        for (FieldhubModels.MacroSlot slot : macros) {
            String title = slot.name.isEmpty() ? ("M" + (slot.index + 1)) : slot.name;
            MaterialButton b = smallBtn(ctx, title, R.color.fh_surface_alt);
            b.setOnClickListener(v -> ble.sendControl("fh macro_run " + slot.index));
            b.setOnLongClickListener(v -> {
                showMacroEditor(slot);
                return true;
            });
            macrosRow.addView(b);
        }
    }

    private int dp(int v) {
        return Math.round(v * requireContext().getResources().getDisplayMetrics().density);
    }
}
