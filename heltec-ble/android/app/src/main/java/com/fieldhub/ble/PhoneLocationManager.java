package com.fieldhub.ble;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.GnssStatus;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Pure Android LocationManager + GnssStatus provider (no Google Play Services required).
 * Supplies live 1 Hz phone GPS coordinates for local WiGLE wardriving without wiring
 * an external GPS module to the Heltec board.
 */
public final class PhoneLocationManager {

    public interface Listener {
        void onPhoneGpsUpdated(FieldhubModels.PhoneGpsState state);
    }

    private static final long STALE_FIX_MS = 30_000L;

    private final Context appContext;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final FieldhubModels.PhoneGpsState state = new FieldhubModels.PhoneGpsState();

    private LocationManager locationManager;
    private Location lastBestLocation;
    private boolean running = false;

    public PhoneLocationManager(Context context) {
        this.appContext = context.getApplicationContext();
        this.locationManager = (LocationManager) appContext.getSystemService(Context.LOCATION_SERVICE);
    }

    public boolean hasLocationPermission() {
        return ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    public void addListener(Listener l) {
        listeners.addIfAbsent(l);
        l.onPhoneGpsUpdated(getSnapshot());
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    public FieldhubModels.PhoneGpsState getSnapshot() {
        synchronized (state) {
            FieldhubModels.PhoneGpsState snap = state.copy();
            if (snap.hasFix && snap.fixTimeMs > 0 &&
                    (System.currentTimeMillis() - snap.fixTimeMs) > STALE_FIX_MS) {
                snap.hasFix = false;
            }
            return snap;
        }
    }

    public boolean isRunning() {
        return running;
    }

    @SuppressLint("MissingPermission")
    public boolean start() {
        if (!hasLocationPermission()) {
            synchronized (state) {
                state.active = false;
                state.error = "Location permission required";
            }
            notifyListeners();
            return false;
        }
        if (locationManager == null) {
            synchronized (state) {
                state.active = false;
                state.error = "Location service unavailable";
            }
            notifyListeners();
            return false;
        }
        if (running) return true;

        synchronized (state) {
            state.active = true;
            state.error = "";
        }

        boolean anyProvider = false;
        try {
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER, 1000L, 0f, locationListener, Looper.getMainLooper());
                anyProvider = true;
            }
        } catch (Exception ignored) {}

        try {
            if (locationManager.isProviderEnabled(LocationManager.FUSED_PROVIDER)) {
                locationManager.requestLocationUpdates(
                        LocationManager.FUSED_PROVIDER, 1000L, 0f, locationListener, Looper.getMainLooper());
                anyProvider = true;
            }
        } catch (Exception ignored) {}

        if (!anyProvider) {
            try {
                if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                    locationManager.requestLocationUpdates(
                            LocationManager.NETWORK_PROVIDER, 2000L, 0f, locationListener, Looper.getMainLooper());
                    anyProvider = true;
                }
            } catch (Exception ignored) {}
        }

        if (!anyProvider) {
            synchronized (state) {
                state.active = false;
                state.error = "Turn Phone Location / GPS on";
            }
            notifyListeners();
            return false;
        }

        try {
            locationManager.registerGnssStatusCallback(gnssCallback, ui);
        } catch (Exception ignored) {}

        // Seed with a fresh last-known GPS fix (< 20 s old) if immediately available.
        try {
            Location last = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            if (last == null) last = locationManager.getLastKnownLocation(LocationManager.FUSED_PROVIDER);
            if (last != null && (System.currentTimeMillis() - last.getTime()) < 20_000L) {
                applyLocation(last);
            }
        } catch (Exception ignored) {}

        running = true;
        notifyListeners();
        return true;
    }

    public void stop() {
        if (locationManager != null && running) {
            try { locationManager.removeUpdates(locationListener); } catch (Exception ignored) {}
            try { locationManager.unregisterGnssStatusCallback(gnssCallback); } catch (Exception ignored) {}
        }
        running = false;
        synchronized (state) {
            state.active = false;
        }
        notifyListeners();
    }

    private final LocationListener locationListener = new LocationListener() {
        @Override
        public void onLocationChanged(@NonNull Location location) {
            applyLocation(location);
        }

        @Override
        public void onProviderDisabled(@NonNull String provider) {
            if (LocationManager.GPS_PROVIDER.equals(provider)) {
                synchronized (state) {
                    state.error = "Phone GPS disabled";
                }
                notifyListeners();
            }
        }

        @Override
        public void onProviderEnabled(@NonNull String provider) {
            synchronized (state) {
                state.error = "";
            }
            notifyListeners();
        }

        @Override
        public void onStatusChanged(String provider, int status, Bundle extras) {}
    };

    private final GnssStatus.Callback gnssCallback = new GnssStatus.Callback() {
        @Override
        public void onSatelliteStatusChanged(@NonNull GnssStatus status) {
            int visible = status.getSatelliteCount();
            int used = 0;
            for (int i = 0; i < visible; i++) {
                if (status.usedInFix(i)) used++;
            }
            synchronized (state) {
                state.satsVisible = visible;
                state.satsUsed = used;
            }
            notifyListeners();
        }
    };

    private void applyLocation(Location loc) {
        if (loc == null) return;
        // Prefer pure GPS over network/fused when GPS had a fix within the last 5 seconds.
        if (lastBestLocation != null
                && LocationManager.GPS_PROVIDER.equals(lastBestLocation.getProvider())
                && !LocationManager.GPS_PROVIDER.equals(loc.getProvider())
                && (System.currentTimeMillis() - lastBestLocation.getTime()) < 5_000L) {
            return;
        }
        lastBestLocation = loc;
        synchronized (state) {
            state.hasFix = true;
            state.latitude = loc.getLatitude();
            state.longitude = loc.getLongitude();
            state.altitude = loc.hasAltitude() ? loc.getAltitude() : 0.0;
            state.accuracy = loc.hasAccuracy() ? loc.getAccuracy() : 0.0f;
            state.speedMps = loc.hasSpeed() ? loc.getSpeed() : 0.0f;
            state.provider = loc.getProvider() != null ? loc.getProvider() : "gps";
            state.fixTimeMs = System.currentTimeMillis();
            state.error = "";
        }
        notifyListeners();
    }

    private void notifyListeners() {
        FieldhubModels.PhoneGpsState snap = getSnapshot();
        ui.post(() -> {
            for (Listener l : listeners) l.onPhoneGpsUpdated(snap);
        });
    }
}
