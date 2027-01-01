package com.fieldhub.ble;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiNetworkSpecifier;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Temporary Heltec SoftAP Wi-Fi TCP bridge transport (port 7337) for long (>60s)
 * or untimed Bluetooth scans while NimBLE is dedicated to Marauder BLE scanning.
 */
public final class WifiBridgeTransport {

    public interface Callback {
        void onWifiBridgeConnected(String ssid);
        void onWifiBridgeLine(String line);
        void onWifiBridgeDisconnected(String reason);
    }

    private final Context appContext;
    private final Callback callback;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService ioExec = Executors.newCachedThreadPool();

    private ConnectivityManager.NetworkCallback netCallback;
    private Runnable pendingRequestTask;
    private volatile Socket socket;
    private volatile OutputStream outStream;
    private volatile boolean active = false;
    private volatile boolean connected = false;
    private String currentSsid = "";
    private String targetPass = "";
    private String targetIp = "192.168.4.1";
    private int targetPort = 7337;
    private int retryCount = 0;
    private long attemptStartedMs = 0;

    public WifiBridgeTransport(Context ctx, Callback callback) {
        this.appContext = ctx.getApplicationContext();
        this.callback = callback;
    }

    public boolean isActive() { return active; }
    public boolean isConnected() { return connected; }
    public String getSsid() { return currentSsid; }

    public synchronized void connect(String ssid, String pass, String ip, int port) {
        disconnectSilent();
        active = true;
        connected = false;
        currentSsid = ssid != null ? ssid : "";
        targetPass = pass != null ? pass : "";
        targetIp = (ip != null && !ip.isEmpty()) ? ip : "192.168.4.1";
        targetPort = port > 0 ? port : 7337;
        retryCount = 0;

        // Allow Heltec ~650ms to finish NimBLEDevice::deinit(true) and start SoftAP beaconing cleanly
        scheduleNetworkRequest(650);
    }

    private synchronized void scheduleNetworkRequest(long delayMs) {
        if (pendingRequestTask != null) {
            ui.removeCallbacks(pendingRequestTask);
            pendingRequestTask = null;
        }
        if (!active) return;
        pendingRequestTask = () -> {
            synchronized (WifiBridgeTransport.this) {
                pendingRequestTask = null;
                if (!active) return;
                issueNetworkRequest();
            }
        };
        ui.postDelayed(pendingRequestTask, delayMs);
    }

    private synchronized void issueNetworkRequest() {
        ConnectivityManager cm = appContext.getSystemService(ConnectivityManager.class);
        if (cm == null) {
            fail("ConnectivityManager unavailable");
            return;
        }

        unregisterCallbackQuietly();

        WifiNetworkSpecifier.Builder spec = new WifiNetworkSpecifier.Builder().setSsid(currentSsid);
        if (!targetPass.isEmpty()) {
            spec.setWpa2Passphrase(targetPass);
        }

        NetworkRequest req = new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(spec.build())
                .build();

        attemptStartedMs = System.currentTimeMillis();
        final ConnectivityManager.NetworkCallback thisCb = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(@NonNull Network network) {
                if (!active) return;
                openTcpStream(network, targetIp, targetPort);
            }

            @Override
            public void onUnavailable() {
                synchronized (WifiBridgeTransport.this) {
                    if (!active || netCallback != this) return;
                    long elapsed = System.currentTimeMillis() - attemptStartedMs;
                    if (retryCount == 0 && elapsed < 5000) {
                        retryCount = 1;
                        unregisterCallbackQuietly();
                        scheduleNetworkRequest(1100);
                        return;
                    }
                }
                fail("Heltec Wi-Fi bridge declined or timed out");
            }

            @Override
            public void onLost(@NonNull Network network) {
                if (active && netCallback == this) {
                    disconnect("Heltec SoftAP Wi-Fi bridge closed");
                }
            }
        };
        netCallback = thisCb;

        try {
            cm.requestNetwork(req, thisCb, 25000);
        } catch (Exception e) {
            fail("Wi-Fi bridge request error: " + e.getMessage());
        }
    }

    private void openTcpStream(Network network, String ip, int port) {
        ioExec.execute(() -> {
            Socket s = null;
            for (int attempt = 0; attempt < 10 && active; attempt++) {
                try {
                    s = network.getSocketFactory().createSocket();
                    s.setTcpNoDelay(true);
                    s.connect(new InetSocketAddress(ip, port), 3500);
                    break;
                } catch (Exception e) {
                    try { if (s != null) s.close(); } catch (Exception ignored) {}
                    s = null;
                    try { Thread.sleep(350); } catch (InterruptedException ignored) { break; }
                }
            }

            if (s == null || !active) {
                fail("Could not reach Heltec TCP bridge " + ip + ":" + port);
                return;
            }

            socket = s;
            try {
                outStream = s.getOutputStream();
                connected = true;
                final String ssidSnap = currentSsid;
                ui.post(() -> callback.onWifiBridgeConnected(ssidSnap));

                BufferedReader br = new BufferedReader(
                        new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                String line;
                while (active && (line = br.readLine()) != null) {
                    final String clean = line.replace("\r", "");
                    ui.post(() -> callback.onWifiBridgeLine(clean));
                }
            } catch (Exception ignored) {
            } finally {
                if (active) {
                    disconnect("Wi-Fi bridge stream ended");
                }
            }
        });
    }

    public void sendLine(String line) {
        if (!connected || line == null) return;
        final byte[] data = (line + "\n").getBytes(StandardCharsets.UTF_8);
        ioExec.execute(() -> {
            try {
                OutputStream os = outStream;
                if (os != null) {
                    os.write(data);
                    os.flush();
                }
            } catch (Exception ignored) {
            }
        });
    }

    public void disconnect(String reason) {
        boolean wasActive = active;
        disconnectSilent();
        if (wasActive) {
            ui.post(() -> callback.onWifiBridgeDisconnected(reason != null ? reason : "Disconnected"));
        }
    }

    public synchronized void disconnectSilent() {
        active = false;
        connected = false;
        if (pendingRequestTask != null) {
            ui.removeCallbacks(pendingRequestTask);
            pendingRequestTask = null;
        }
        Socket s = socket;
        socket = null;
        outStream = null;
        if (s != null) {
            try { s.close(); } catch (Exception ignored) {}
        }
        unregisterCallbackQuietly();
    }

    private synchronized void unregisterCallbackQuietly() {
        ConnectivityManager.NetworkCallback cb = netCallback;
        netCallback = null;
        if (cb != null) {
            try {
                ConnectivityManager cm = appContext.getSystemService(ConnectivityManager.class);
                if (cm != null) cm.unregisterNetworkCallback(cb);
            } catch (Exception ignored) {}
        }
    }

    private void fail(String msg) {
        disconnect(msg);
    }
}
