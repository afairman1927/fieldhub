package com.fieldhub.ble;

import android.app.AlertDialog;
import android.content.Context;
import android.widget.Toast;

/**
 * One-tap Field Operations Profiles that configure Heltec OLED, BT bridge mode,
 * logging, and active scanner in a single tap.
 */
public final class FieldProfilesManager {
    private FieldProfilesManager() {}

    public static void showPicker(Context ctx, FieldhubBleManager ble, MainActivity mainActivity) {
        String[] labels = {
                "Wardrive — Phone GPS + WiGLE CSV + Beacon Sniff",
                "Home IoT Audit — Scan AP+STA + Refresh OUI & Protected List",
                "Flock & Tracker Sweep — Continuous BT via Wi-Fi SoftAP Bridge",
                "Auth Handshake Watch — Passive sniffpmkid (4/4 OLED Alert)",
                "Stealth LoRa Sentry — Blank OLED + Enable 915 MHz Sentry + Scan",
                "CAN Bus Bench (500k) — Listen-Only Passive Monitor on Pin 4 / Pin 6"
        };
        new AlertDialog.Builder(ctx)
                .setTitle("Field Profiles (One-Tap Preset)")
                .setItems(labels, (d, which) -> applyProfile(ctx, ble, mainActivity, which))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static void applyProfile(Context ctx, FieldhubBleManager ble, MainActivity mainActivity, int idx) {
        switch (idx) {
            case 0:
                ble.sendControl("fh stealth 0");
                if (mainActivity != null) mainActivity.requestLocationAndStartWardrive();
                else ble.startPhoneWardrive();
                Toast.makeText(ctx, "Profile: Wardrive active", Toast.LENGTH_SHORT).show();
                break;
            case 1:
                ble.sendControl("fh stealth 0");
                ble.sendCliCommand("scanall", true);
                ble.sendControl("fh targets");
                Toast.makeText(ctx, "Profile: Home IoT Audit started", Toast.LENGTH_SHORT).show();
                break;
            case 2:
                ble.sendControl("fh bt_timer 0");
                ble.sendCliCommand("sniffbt -t flock --dur 0", true);
                Toast.makeText(ctx, "Profile: Continuous BT Sweep (SoftAP Wi-Fi bridge)", Toast.LENGTH_LONG).show();
                break;
            case 3:
                ble.sendControl("fh stealth 0");
                ble.sendCliCommand("sniffpmkid", true);
                Toast.makeText(ctx, "Profile: Auth 4/4 Watch active", Toast.LENGTH_SHORT).show();
                break;
            case 4:
                ble.sendControl("fh stealth 1");
                ble.sendControl("fh sentry 1");
                ble.sendCliCommand("scanall", true);
                Toast.makeText(ctx, "Profile: Stealth LoRa Sentry enabled", Toast.LENGTH_SHORT).show();
                break;
            case 5:
                ble.sendControl("fh can start 500 listen");
                ble.sendControl("fh ui nav canbus 0");
                Toast.makeText(ctx, "Profile: CAN Bus 500k Listen-Only (Pin 4 / Pin 6)", Toast.LENGTH_SHORT).show();
                break;
        }
    }
}
