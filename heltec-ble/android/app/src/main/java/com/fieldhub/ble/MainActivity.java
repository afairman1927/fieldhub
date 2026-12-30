package com.fieldhub.ble;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.button.MaterialButton;

import java.util.Locale;

/**
 * FIELDHUB companion app for standalone Heltec WiFi LoRa 32 V4.3 R2.
 * Hosts a persistent status + STOP bar and 4 tabs: Console, LoRa RNS, Captures, and System/GPS.
 */
public class MainActivity extends AppCompatActivity implements FieldhubBleManager.Listener {

    private static final int REQ_BLE_PERMS = 101;

    private FieldhubBleManager ble;
    private TextView tvConnBadge;
    private TextView tvSubStatus;
    private MaterialButton btnReconnect;
    private MaterialButton btnStopAll;

    private Fragment consoleFragment;
    private Fragment reticulumFragment;
    private Fragment capturesFragment;
    private Fragment telemetryFragment;
    private Fragment activeFragment;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main_root), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        ble = FieldhubBleManager.get(this);
        tvConnBadge = findViewById(R.id.tv_conn_badge);
        tvSubStatus = findViewById(R.id.tv_sub_status);
        btnReconnect = findViewById(R.id.btn_reconnect);
        btnStopAll = findViewById(R.id.btn_stop_all);

        btnReconnect.setOnClickListener(v -> ensurePermsAndConnect(true));
        btnStopAll.setOnClickListener(v -> {
            ble.sendControl("fh stop");
            Toast.makeText(this, "STOP SCAN sent", Toast.LENGTH_SHORT).show();
        });

        if (savedInstanceState == null) {
            consoleFragment = new ConsoleFragment();
            reticulumFragment = new ReticulumFragment();
            capturesFragment = new CapturesFragment();
            telemetryFragment = new TelemetryFragment();
            getSupportFragmentManager().beginTransaction()
                    .add(R.id.fragment_container, telemetryFragment, "telemetry").hide(telemetryFragment)
                    .add(R.id.fragment_container, capturesFragment, "captures").hide(capturesFragment)
                    .add(R.id.fragment_container, reticulumFragment, "reticulum").hide(reticulumFragment)
                    .add(R.id.fragment_container, consoleFragment, "console")
                    .commit();
            activeFragment = consoleFragment;
        } else {
            consoleFragment = getSupportFragmentManager().findFragmentByTag("console");
            reticulumFragment = getSupportFragmentManager().findFragmentByTag("reticulum");
            capturesFragment = getSupportFragmentManager().findFragmentByTag("captures");
            telemetryFragment = getSupportFragmentManager().findFragmentByTag("telemetry");
            if (consoleFragment == null) consoleFragment = new ConsoleFragment();
            if (reticulumFragment == null) reticulumFragment = new ReticulumFragment();
            if (capturesFragment == null) capturesFragment = new CapturesFragment();
            if (telemetryFragment == null) telemetryFragment = new TelemetryFragment();
            activeFragment = consoleFragment;
            for (Fragment f : new Fragment[]{consoleFragment, reticulumFragment, capturesFragment, telemetryFragment}) {
                if (f.isAdded() && !f.isHidden()) {
                    activeFragment = f;
                    break;
                }
            }
        }

        BottomNavigationView nav = findViewById(R.id.bottom_nav);
        nav.setOnItemSelectedListener(item -> {
            int id = item.getItemId();
            if (id == R.id.nav_console) {
                switchFragment(consoleFragment);
                return true;
            } else if (id == R.id.nav_reticulum) {
                switchFragment(reticulumFragment);
                if (ble.getConnState() == FieldhubBleManager.ConnState.CONNECTED) ble.sendControl("fh net");
                return true;
            } else if (id == R.id.nav_captures) {
                switchFragment(capturesFragment);
                if (ble.getConnState() == FieldhubBleManager.ConnState.CONNECTED) ble.sendControl("fh files");
                return true;
            } else if (id == R.id.nav_telemetry) {
                switchFragment(telemetryFragment);
                if (ble.getConnState() == FieldhubBleManager.ConnState.CONNECTED) ble.sendControl("fh status");
                return true;
            }
            return false;
        });
    }

    private void switchFragment(Fragment target) {
        if (target == activeFragment) return;
        getSupportFragmentManager().beginTransaction()
                .hide(activeFragment)
                .show(target)
                .commit();
        activeFragment = target;
    }

    @Override
    protected void onStart() {
        super.onStart();
        ble.addListener(this);
        ensurePermsAndConnect(false);
    }

    @Override
    protected void onStop() {
        ble.removeListener(this);
        super.onStop();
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
        if (requestCode != REQ_BLE_PERMS) return;
        for (int r : grantResults) {
            if (r != PackageManager.PERMISSION_GRANTED) {
                tvConnBadge.setText("No Perm");
                tvConnBadge.setTextColor(ContextCompat.getColor(this, R.color.fh_red));
                tvSubStatus.setText("Grant Nearby Devices permission in Settings");
                return;
            }
        }
        ble.start();
    }

    @Override
    public void onConnectionChanged(FieldhubBleManager.ConnState state, String detail) {
        int color;
        String badge;
        switch (state) {
            case CONNECTED:
                badge = "BLE OK";
                color = R.color.fh_green;
                btnReconnect.setText("Re-link");
                break;
            case BT_PAUSED:
                badge = "BT Scan";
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
        if (state != FieldhubBleManager.ConnState.CONNECTED) {
            tvSubStatus.setText(detail);
        }
    }

    @Override
    public void onStatusUpdated(FieldhubModels.DeviceStatus s) {
        if (ble.getConnState() != FieldhubBleManager.ConnState.CONNECTED) return;
        StringBuilder sb = new StringBuilder();
        sb.append(s.scan.isEmpty() ? "Idle" : s.scan);
        if (s.batPct >= 0) {
            sb.append(" · ").append(s.batPct).append("%");
            if (s.batMv > 0) sb.append(String.format(Locale.US, " (%.2fV)", s.batMv / 1000.0));
        }
        sb.append(" · ");
        if (s.gpsFix) sb.append("GPS ").append(s.gpsSats).append("sat");
        else if (s.gpsOk) sb.append("GPS search");
        else sb.append("GPS --");
        if (!s.rns.isEmpty()) sb.append(" · ").append(s.rns);
        tvSubStatus.setText(sb.toString());
    }

    @Override
    public void onToast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
