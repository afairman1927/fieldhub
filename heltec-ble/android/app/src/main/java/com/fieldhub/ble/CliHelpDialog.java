package com.fieldhub.ble;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import java.util.Locale;

/**
 * Interactive searchable CLI Help & Syntax Reference dialog for FIELDHUB v2.0.0.
 * Tapping any command inserts its syntax template directly into the console input bar.
 */
public final class CliHelpDialog {
    private CliHelpDialog() {}

    public interface OnPickCommand {
        void onPick(String template);
    }

    private static final String[][] ENTRIES = {
            // Wi-Fi Discovery & Monitoring
            {"Wi-Fi", "scanall", "scanall", "Scan 2.4 GHz APs and associated client stations"},
            {"Wi-Fi", "scanap", "scanap", "Scan access points only (SSID, BSSID, Ch, RSSI)"},
            {"Wi-Fi", "sniffbeacon", "sniffbeacon", "Passive beacon monitor (used by Phone GPS Wardrive)"},
            {"Wi-Fi", "sniffprobe", "sniffprobe", "Capture client probe requests and sought SSIDs"},
            {"Wi-Fi", "sniffpmkid", "sniffpmkid", "Passive auth / EAPOL 4-way handshake monitor (triggers 4/4 OLED alert)"},
            {"Wi-Fi", "sniffraw", "sniffraw", "Capture all raw 802.11 management + data frames"},
            {"Wi-Fi", "packetcount", "packetcount", "Live management/beacon/data frame rate monitor"},
            {"Wi-Fi", "sniffpinescan", "sniffpinescan", "Detect anomalous multi-BSSID rogue AP patterns"},
            {"Wi-Fi", "sniffmultissid", "sniffmultissid", "Detect single radios broadcasting multiple SSIDs"},
            {"Wi-Fi", "mactrack", "mactrack", "Track unique nearby Wi-Fi MACs & repeat appearances"},
            {"Wi-Fi", "csimotion start <idx>", "csimotion start 0", "Wi-Fi Channel State Information motion monitor on AP index"},
            {"Wi-Fi", "channel -s <1-14>", "channel -s 6", "Lock Wi-Fi radio to a specific 2.4 GHz channel"},
            // Targeting & Lists
            {"Target", "list -a / -c / -s / -b / -i", "list -a", "List discovered APs (-a), stations (-c), SSIDs (-s), BLE (-b), LAN IPs (-i)"},
            {"Target", "select -a <idx>", "select -a 0", "Select a specific AP index for targeted inspection"},
            {"Target", "select -c <idx>", "select -c 0", "Select a specific client station MAC index"},
            {"Target", "info -a <idx>", "info -a 0", "Display detailed beacon/auth/station info for one AP"},
            {"Target", "foxhunt -w <idx>", "foxhunt -w 0", "Live RSSI foxhunt gauge (OLED + Haptic Geiger counter) on AP index"},
            {"Target", "foxhunt -b <idx>", "foxhunt -b 0", "Live RSSI foxhunt on a BLE device index"},
            {"Target", "fh focus <kind> <id>", "fh focus ap 0", "Lock interaction onto one target (ap|sta|ble|ip|clear)"},
            {"Target", "fh results", "fh results", "Refresh post-scan last-10 paged JSON results"},
            {"Target", "clearlist -a / -c / -b", "clearlist -a", "Clear discovered AP, station, or BLE table"},
            // Bluetooth & RF Sensors (Concurrent Live BLE — stays connected!)
            {"BLE", "sniffbt [--dur N]", "sniffbt", "Live concurrent BLE scan (untimed until STOP, or optional --dur sec)"},
            {"BLE", "sniffbt -t flock [--dur N]", "sniffbt -t flock", "Dual-radio BLE + Wi-Fi global Flock / ALPR / LPRD detector (live BLE)"},
            {"BLE", "fh flock_test", "fh flock_test", "Trigger 10s bench test of Flock/LPRD LED strobe, OLED, radar SFX & haptics"},
            {"BLE", "fh flock_mute <0|1>", "fh flock_mute 1", "Mute Heltec strobing LED + Android radar/haptics (OLED keeps flashing!)"},
            {"BLE", "fh flock_hold <5-60>", "fh flock_hold 10", "Set Flock/LPRD auto-clear hold window in seconds (default 10s)"},
            {"BLE", "sniffbt -t airtag [--dur N]", "sniffbt -t airtag", "Detect Apple AirTag / FindMy / DULT trackers (live BLE)"},
            {"BLE", "sniffbt -t flipper [--dur N]", "sniffbt -t flipper", "Detect nearby Flipper Zero BLE advertisements (live BLE)"},
            {"BLE", "sniffbt -t meta [--dur N]", "sniffbt -t meta", "Detect smart-glasses / wearable BLE broadcasts (live BLE)"},
            {"BLE", "sniffskim [--dur N]", "sniffskim", "Detect HC-03/HC-05 Bluetooth card skimmer signatures (live BLE)"},
            {"BLE", "remoteid scan", "remoteid scan", "Receive FAA/ASTM OpenDroneID UAS broadcasts (BLE + Wi-Fi)"},
            {"BLE", "recon wifi / ble", "recon wifi", "Structured passive RF recon mission log"},
            // LAN Discovery
            {"LAN", "pingscan", "pingscan", "Ping-sweep the joined Wi-Fi subnet and populate IP list"},
            {"LAN", "arpscan", "arpscan", "ARP neighbor discovery on joined Wi-Fi subnet"},
            {"LAN", "portscan -a -t <ipIdx>", "portscan -a -t 0", "Audit common TCP ports on a specific LAN IP index"},
            // CANBus (Header J3: Pin 4 TX, Pin 6 RX — dormant until started)
            {"CANBus", "fh can pinout", "fh can pinout", "Show CANH->Pin 4 (TX) / CANL->Pin 6 (RX) diagram on OLED"},
            {"CANBus", "fh can start <kbps>", "fh can start 500 listen", "Start safe Listen-Only CANBus sniffer (125/250/500/1000 kbps)"},
            {"CANBus", "fh can obd [kbps]", "fh can obd 500", "Read-only SAE J1979 Mode 01 OBD-II telemetry (RPM/Speed/Coolant)"},
            {"CANBus", "fh can filter <hex|clear>", "fh can filter 7E8", "Focus CANBus output onto one arbitration ID"},
            {"CANBus", "fh can stop", "fh can stop", "Stop ESP32-S3 TWAI CANBus driver cleanly"},
            // Watchlist, OUI, LoRa & System
            {"System", "fh auth <4-digit-PIN>", "fh auth ", "Authenticate wireless BLE link with the 4-digit OLED Pairing PIN"},
            {"System", "fh oui <MAC|OUI>", "fh oui 60:60:1F", "Resolve MAC/OUI via Heltec custom DB + 46.5k offline IEEE OUI DB"},
            {"System", "fh protect <MAC> <0|1> [lbl]", "fh protect AA:BB:CC:11:22:33 1 Sensor", "Toggle Protected IoT Sensor guardrail for a MAC"},
            {"System", "fh watch <key> <0|1> [lbl]", "fh watch AA:BB:CC 1 Perimeter", "Add/remove MAC, OUI, or SSID to Watchlist alerts"},
            {"System", "fh sentry <0|1> [peerHex]", "fh sentry 1 ", "Enable/disable 915 MHz LoRa Sentry push alerts"},
            {"System", "fh stealth <0|1>", "fh stealth 1", "Blank Heltec OLED after 3s idle once unlocked (tap PRG to wake)"},
            {"System", "fh bt_timer <sec>", "fh bt_timer 0", "Set default BT auto-stop timer (0 = untimed live BLE until STOP)"},
            {"System", "fh announce", "fh announce", "Broadcast Reticulum 915 MHz LoRa node announce"},
            {"System", "fh stop / stopscan", "stopscan", "Immediately stop all active scans, CAN, Flock alarm, and logging"}
    };

    public static void show(Context ctx, OnPickCommand onPick) {
        float d = ctx.getResources().getDisplayMetrics().density;
        int pad = Math.round(12 * d);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, Math.round(8 * d), pad, Math.round(8 * d));
        root.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_surface));

        EditText etFilter = new EditText(ctx);
        etFilter.setHint("Search commands, flags, CAN, OUI, BT, Wi-Fi...");
        etFilter.setSingleLine(true);
        etFilter.setTextSize(13);
        etFilter.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        etFilter.setHintTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        etFilter.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_bg));
        etFilter.setPadding(pad, Math.round(8 * d), pad, Math.round(8 * d));
        root.addView(etFilter);

        ScrollView sv = new ScrollView(ctx);
        LinearLayout listBox = new LinearLayout(ctx);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(0, Math.round(6 * d), 0, 0);
        sv.addView(listBox);
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(380 * d)));

        AlertDialog dialog = new AlertDialog.Builder(ctx)
                .setTitle("FIELDHUB CLI Help & Syntax (tap to insert)")
                .setView(root)
                .setNegativeButton("Close", null)
                .create();

        Runnable populate = () -> {
            String q = etFilter.getText().toString().trim().toLowerCase(Locale.US);
            listBox.removeAllViews();
            for (String[] e : ENTRIES) {
                if (!q.isEmpty()) {
                    String hay = (e[0] + " " + e[1] + " " + e[2] + " " + e[3]).toLowerCase(Locale.US);
                    if (!hay.contains(q)) continue;
                }
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_bg));
                row.setPadding(Math.round(8 * d), Math.round(6 * d), Math.round(8 * d), Math.round(6 * d));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.bottomMargin = Math.round(4 * d);
                row.setLayoutParams(lp);

                TextView t1 = new TextView(ctx);
                t1.setText("[" + e[0] + "] " + e[1]);
                t1.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
                t1.setTextSize(12);
                t1.setTextColor(ContextCompat.getColor(ctx, R.color.fh_primary));
                row.addView(t1);

                TextView t2 = new TextView(ctx);
                t2.setText(e[3]);
                t2.setTextSize(11);
                t2.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
                row.addView(t2);

                final String template = e[2];
                row.setOnClickListener(v -> {
                    dialog.dismiss();
                    if (onPick != null) onPick.onPick(template);
                });
                listBox.addView(row);
            }
        };

        etFilter.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { populate.run(); }
            @Override public void afterTextChanged(Editable s) {}
        });

        populate.run();
        dialog.show();
    }
}
