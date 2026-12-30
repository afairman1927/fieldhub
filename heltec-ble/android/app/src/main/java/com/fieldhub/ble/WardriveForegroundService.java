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

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

/**
 * Lightweight location foreground service so phone GPS + local wardrive logging
 * keep running reliably even when the phone screen turns off.
 */
public class WardriveForegroundService extends Service {

    private static final String CHANNEL_ID = "fieldhub_wardrive";
    private static final int NOTIF_ID = 4301;
    private static final String EXTRA_TEXT = "status_text";

    public static void startOrUpdate(Context ctx, String statusText) {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        Intent i = new Intent(ctx, WardriveForegroundService.class);
        i.putExtra(EXTRA_TEXT, statusText);
        try {
            ContextCompat.startForegroundService(ctx, i);
        } catch (Exception ignored) {}
    }

    public static void stop(Context ctx) {
        try {
            ctx.stopService(new Intent(ctx, WardriveForegroundService.class));
        } catch (Exception ignored) {}
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        ensureChannel();
        String text = intent != null ? intent.getStringExtra(EXTRA_TEXT) : null;
        if (text == null || text.isEmpty()) text = "Phone GPS wardriving active";

        Notification notif = buildNotification(text);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
        } else {
            startForeground(NOTIF_ID, notif);
        }
        return START_NOT_STICKY;
    }

    private void ensureChannel() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "FIELDHUB Wardriving", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Keeps phone GPS active while logging wardriving sessions");
            nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String statusText) {
        Intent launch = new Intent(this, MainActivity.class);
        launch.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, launch, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_tab_telemetry)
                .setContentTitle("FIELDHUB Wardriving (Phone GPS)")
                .setContentText(statusText)
                .setOngoing(true)
                .setContentIntent(pi)
                .build();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
