package com.fieldhub.ble;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.view.KeyEvent;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

// Live console over BLE for FIELDHUB (esp32_marauder_heltec). Talks to the
// CMD (write) and CONSOLE (notify) characteristics wired to cliIO on the Heltec.
public class MainActivity extends Activity {
    static final UUID SERVICE = UUID.fromString("7f1d0001-5b7a-4c2e-9a3e-2f6c1d8a4b10");
    static final UUID CMD     = UUID.fromString("7f1d0002-5b7a-4c2e-9a3e-2f6c1d8a4b10");
    static final UUID CONSOLE = UUID.fromString("7f1d0004-5b7a-4c2e-9a3e-2f6c1d8a4b10");
    static final UUID CCCD    = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    final Handler ui = new Handler(Looper.getMainLooper());
    TextView status;
    TextView log;
    EditText input;
    BluetoothLeScanner scanner;
    BluetoothGatt gatt;
    BluetoothGattCharacteristic cmd;
    boolean scanning, visible;
    final StringBuilder console = new StringBuilder();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setOnApplyWindowInsetsListener((v, in) -> {
            android.graphics.Insets b = in.getInsets(WindowInsets.Type.systemBars());
            v.setPadding(b.left + 40, b.top + 40, b.right + 40, b.bottom + 40);
            return in;
        });
        status = new TextView(this);
        status.setTextSize(20);
        status.setText("Starting...");

        log = new TextView(this);
        log.setTextSize(14);
        log.setTypeface(android.graphics.Typeface.MONOSPACE);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(log);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        scroll.setLayoutParams(scrollLp);

        input = new EditText(this);
        input.setHint("command, e.g. scanall / stopscan / help");
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        input.setSingleLine(true);
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                sendInput();
                return true;
            }
            return false;
        });
        Button send = new Button(this);
        send.setText("Send");
        send.setOnClickListener(v -> sendInput());

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(input, inputLp);
        row.addView(send);

        root.addView(status);
        root.addView(scroll);
        root.addView(row);
        setContentView(root);
    }

    void sendInput() {
        String text = input.getText().toString();
        if (text.isEmpty()) return;
        say("> " + text);
        send(text);
        input.setText("");
    }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT}, 1);
        } else startScan();
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        for (int r : res) if (r != PackageManager.PERMISSION_GRANTED) {
            status.setText("Allow Nearby devices in app settings");
            return;
        }
        if (res.length > 0) startScan();
    }

    @Override protected void onStop() {
        visible = false;
        ui.removeCallbacksAndMessages(null);
        stopScan();
        if (gatt != null) { gatt.close(); gatt = null; }
        super.onStop();
    }

    void say(String s) {
        ui.post(() -> {
            console.append(s).append("\n");
            // keep the on-screen log from growing without bound
            if (console.length() > 20000) console.delete(0, console.length() - 16000);
            log.setText(console.toString());
        });
    }

    void startScan() {
        if (!visible || scanning || gatt != null) return;
        BluetoothAdapter adapter = getSystemService(BluetoothManager.class).getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            status.setText("Turn Bluetooth on");
            ui.postDelayed(this::startScan, 3000);
            return;
        }
        scanner = adapter.getBluetoothLeScanner();
        ScanFilter filter = new ScanFilter.Builder().setServiceUuid(new ParcelUuid(SERVICE)).build();
        scanner.startScan(Collections.singletonList(filter),
                new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), found);
        scanning = true;
        status.setText("Looking for FIELDHUB...");
    }

    void stopScan() {
        if (scanning && scanner != null) scanner.stopScan(found);
        scanning = false;
    }

    final ScanCallback found = new ScanCallback() {
        @Override public void onScanResult(int type, ScanResult result) {
            if (gatt != null) return;
            stopScan();
            status.setText("Connecting...");
            gatt = result.getDevice().connectGatt(MainActivity.this, false, link, BluetoothDevice.TRANSPORT_LE);
        }
        @Override public void onScanFailed(int error) {
            scanning = false;
            status.setText("Scan failed " + error);
        }
    };

    void drop(BluetoothGatt g) {
        ui.post(() -> {
            g.close();
            if (gatt != g) return;
            gatt = null;
            cmd = null;
            status.setText("Disconnected, retrying...");
            ui.postDelayed(this::startScan, 2000);
        });
    }

    void send(String text) {
        if (gatt == null || cmd == null) return;
        if (!text.endsWith("\n")) text = text + "\n";
        cmd.setValue(text.getBytes(StandardCharsets.UTF_8));
        if (!gatt.writeCharacteristic(cmd)) say("(command not sent, try again)");
    }

    final BluetoothGattCallback link = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int st, int state) {
            if (state == BluetoothProfile.STATE_CONNECTED && st == BluetoothGatt.GATT_SUCCESS) g.requestMtu(247);
            else drop(g);
        }
        @Override public void onMtuChanged(BluetoothGatt g, int mtu, int st) { g.discoverServices(); }
        @Override public void onServicesDiscovered(BluetoothGatt g, int st) {
            BluetoothGattService s = g.getService(SERVICE);
            if (s == null) { g.disconnect(); return; }
            cmd = s.getCharacteristic(CMD);
            BluetoothGattCharacteristic console = s.getCharacteristic(CONSOLE);
            if (cmd == null || console == null) { say("Service missing characteristics"); g.disconnect(); return; }
            g.setCharacteristicNotification(console, true);
            BluetoothGattDescriptor d = console.getDescriptor(CCCD);
            d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            g.writeDescriptor(d);
        }
        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int st) {
            ui.post(() -> { status.setText("Connected"); say("(connected)"); });
        }
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            byte[] p = c.getValue().clone();
            String text = new String(p, StandardCharsets.UTF_8);
            ui.post(() -> {
                console.append(text);
                if (console.length() > 20000) console.delete(0, console.length() - 16000);
                log.setText(console.toString());
            });
        }
    };
}
