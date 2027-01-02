package com.fieldhub.ble;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

/**
 * Unified FIELDHUB background foreground service (v3.1.4):
 * - Keeps Phone GPS Wardriving and/or Non-Root Cell Guard running reliably when the app is
 *   backgrounded or the screen turns off.
 * - Publishes a silent ongoing status notification plus an IMPORTANCE_HIGH heads-up alert channel
 *   for Armed Zone new cells, Transient Drive-By detections, and LOCK TOWER breaches with quick
 *   Approve Cell, Airplane Mode cutoff, and Mute SFX actions.
 */
public class WardriveForegroundService extends Service {

    private static final String CHANNEL_STATUS_ID = "fieldhub_wardrive";
    private static final String CHANNEL_CELL_ALERT_ID = "fieldhub_cell_alerts";
    private static final int NOTIF_STATUS_ID = 4301;
    private static final int NOTIF_CELL_ALERT_ID = 4302;

    public static final String EXTRA_OPEN_CELL_GUARD = "open_cell_guard";

    private static final String ACTION_UPDATE = "com.fieldhub.ble.ACTION_FG_UPDATE";
    private static final String ACTION_STOP_CELL_GUARD = "com.fieldhub.ble.ACTION_STOP_CELL_GUARD";
    private static final String ACTION_MUTE_CELL_ALERT = "com.fieldhub.ble.ACTION_MUTE_CELL_ALERT";
    private static final String ACTION_APPROVE_CELL = "com.fieldhub.ble.ACTION_APPROVE_CELL";

    private static volatile boolean wardriveActive = false;
    private static volatile String wardriveStatus = "";
    private static volatile boolean cellGuardActive = false;
    private static volatile String cellGuardStatus = "";

    public static void startOrUpdate(Context ctx, String statusText) {
        wardriveActive = true;
        wardriveStatus = statusText != null ? statusText : "Phone GPS wardriving active";
        syncService(ctx);
    }

    public static void stop(Context ctx) {
        wardriveActive = false;
        wardriveStatus = "";
        syncService(ctx);
    }

    public static void updateCellGuard(Context ctx, boolean active, String statusText) {
        cellGuardActive = active;
        cellGuardStatus = active ? (statusText != null ? statusText : "Cell Guard active") : "";
        syncService(ctx);
    }

    private static void syncService(Context ctx) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        if (!wardriveActive && !cellGuardActive) {
            try {
                app.stopService(new Intent(app, WardriveForegroundService.class));
            } catch (Exception ignored) {}
            return;
        }
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        Intent i = new Intent(app, WardriveForegroundService.class);
        i.setAction(ACTION_UPDATE);
        try {
            ContextCompat.startForegroundService(app, i);
        } catch (Exception ignored) {}
    }

    public static void postCellAlert(Context ctx, String title, String detail, boolean muted) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        NotificationManager nm = app.getSystemService(NotificationManager.class);
        if (nm == null) return;
        ensureChannels(nm);

        Intent open = new Intent(app, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        open.putExtra(EXTRA_OPEN_CELL_GUARD, true);
        PendingIntent openPi = PendingIntent.getActivity(
                app, 4310, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Intent approveIntent = new Intent(app, WardriveForegroundService.class);
        approveIntent.setAction(ACTION_APPROVE_CELL);
        PendingIntent approvePi = PendingIntent.getService(
                app, 4314, approveIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Intent airplaneIntent = new Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS);
        airplaneIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent airplanePi = PendingIntent.getActivity(
                app, 4315, airplaneIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Intent muteIntent = new Intent(app, WardriveForegroundService.class);
        muteIntent.setAction(ACTION_MUTE_CELL_ALERT);
        PendingIntent mutePi = PendingIntent.getService(
                app, 4311, muteIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        NotificationCompat.Builder b = new NotificationCompat.Builder(app, CHANNEL_CELL_ALERT_ID)
                .setSmallIcon(R.drawable.ic_tab_telemetry)
                .setContentTitle(title != null && !title.isEmpty() ? title : "FIELDHUB Cell Guard Anomaly")
                .setContentText(detail != null ? detail : "Suspicious cellular network anomaly detected")
                .setStyle(new NotificationCompat.BigTextStyle().bigText(
                        (detail != null ? detail : "") + "\nTap to inspect, Approve Cell if legit, or Cutoff via Airplane Mode."))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setSilent(muted)
                .setAutoCancel(true)
                .setContentIntent(openPi)
                .addAction(0, "Approve Cell", approvePi)
                .addAction(0, "Airplane Mode", airplanePi)
                .addAction(0, muted ? "Muted" : "Mute SFX", mutePi);

        try {
            nm.notify(NOTIF_CELL_ALERT_ID, b.build());
        } catch (SecurityException ignored) {}
    }

    public static void cancelCellAlert(Context ctx) {
        if (ctx == null) return;
        NotificationManager nm = ctx.getApplicationContext().getSystemService(NotificationManager.class);
        if (nm != null) {
            try { nm.cancel(NOTIF_CELL_ALERT_ID); } catch (Exception ignored) {}
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) ensureChannels(nm);

        String action = intent != null ? intent.getAction() : ACTION_UPDATE;
        if (ACTION_MUTE_CELL_ALERT.equals(action)) {
            CellSentinelEngine.get(this).setMuted(true);
            cancelCellAlert(this);
        } else if (ACTION_APPROVE_CELL.equals(action)) {
            CellSentinelEngine.get(this).approveFlaggedCells();
            cancelCellAlert(this);
        } else if (ACTION_STOP_CELL_GUARD.equals(action)) {
            CellSentinelEngine.get(this).stop();
            cancelCellAlert(this);
        }

        if (!wardriveActive && !cellGuardActive) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }

        Notification notif = buildStatusNotification();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_STATUS_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
        } else {
            startForeground(NOTIF_STATUS_ID, notif);
        }
        return START_STICKY;
    }

    private static void ensureChannels(NotificationManager nm) {
        if (nm.getNotificationChannel(CHANNEL_STATUS_ID) == null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_STATUS_ID,
                    "FIELDHUB Background Monitor",
                    NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Keeps Phone GPS wardriving and Cell Guard active in the background");
            nm.createNotificationChannel(ch);
        }
        if (nm.getNotificationChannel(CHANNEL_CELL_ALERT_ID) == null) {
            NotificationChannel alertCh = new NotificationChannel(
                    CHANNEL_CELL_ALERT_ID,
                    "FIELDHUB Cell Guard Alerts",
                    NotificationManager.IMPORTANCE_HIGH);
            alertCh.setDescription("High-priority heads-up alerts for Armed Zone new cells, Drive-By simulators, and LOCK TOWER breaches");
            alertCh.enableVibration(true);
            alertCh.setVibrationPattern(new long[]{0, 180, 90, 180, 90, 260});
            alertCh.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            nm.createNotificationChannel(alertCh);
        }
    }

    private Notification buildStatusNotification() {
        Intent launch = new Intent(this, MainActivity.class);
        launch.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (cellGuardActive && !wardriveActive) {
            launch.putExtra(EXTRA_OPEN_CELL_GUARD, true);
        }
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, launch, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        String title;
        String body;
        if (wardriveActive && cellGuardActive) {
            title = "FIELDHUB · Wardrive + Cell Guard";
            body = "WD: " + wardriveStatus + " | Cell: " + cellGuardStatus;
        } else if (cellGuardActive) {
            title = "FIELDHUB Cell Guard Active";
            body = cellGuardStatus.isEmpty() ? "Monitoring serving & neighbor towers" : cellGuardStatus;
        } else {
            title = "FIELDHUB Wardriving (Phone GPS)";
            body = wardriveStatus.isEmpty() ? "Phone GPS wardriving active" : wardriveStatus;
        }

        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL_STATUS_ID)
                .setSmallIcon(R.drawable.ic_tab_telemetry)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setOngoing(true)
                .setContentIntent(pi);

        if (cellGuardActive) {
            Intent stopCell = new Intent(this, WardriveForegroundService.class);
            stopCell.setAction(ACTION_STOP_CELL_GUARD);
            PendingIntent stopPi = PendingIntent.getService(
                    this, 4313, stopCell, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            b.addAction(0, "Stop Cell Guard", stopPi);
        }
        return b.build();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
