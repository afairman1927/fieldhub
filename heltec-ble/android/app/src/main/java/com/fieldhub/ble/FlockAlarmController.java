package com.fieldhub.ble;

import android.content.Context;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;

/**
 * Non-blocking Android Proximity Alarm controller for Worldwide FLOCK / ALPR / LPRD alerts.
 *
 * - Repeats continuously (radar sound + intense haptics + flashing banner) for as long as the
 *   Heltec continues detecting the stationary or vehicle-mounted LPRD unit.
 * - Auto-clears cleanly when Heltec sends flock_clear OR after holdMs (default 10 s) of silence.
 * - Mute mode silences radar sound + haptics (and Heltec strobing LED via fh flock_mute 1)
 *   WITHOUT stopping the Heltec OLED or clearing the visual proximity tracker.
 */
public final class FlockAlarmController {

    public interface UiCallback {
        void onFlockBannerUpdate(boolean visible, boolean flashInverted, boolean muted,
                                 String kind, String radio, String mac, String label,
                                 int rssi, int hits, int remSec);
    }

    private final Context appContext;
    private final UiCallback callback;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private ToneGenerator toneGenerator;
    private boolean active = false;
    private boolean muted = false;
    private boolean flashState = false;

    private String kind = "FLOCK CAM";
    private String radio = "BLE";
    private String mac = "";
    private String label = "";
    private int rssi = -70;
    private int hits = 0;
    private long holdMs = 10_000L;
    private long lastHitAtMs = 0L;
    private long lastPulseAtMs = 0L;

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!active) return;
            long now = System.currentTimeMillis();
            long elapsed = now - lastHitAtMs;
            // Small +1.5s grace beyond firmware holdMs so firmware flock_clear arrives first
            if (elapsed >= holdMs + 1500L) {
                clearNow();
                return;
            }

            flashState = !flashState;
            long remMs = Math.max(0L, holdMs - elapsed);
            int remSec = (int) ((remMs + 999L) / 1000L);

            if (!muted && (now - lastPulseAtMs >= 1050L)) {
                lastPulseAtMs = now;
                fireRadarAndHaptics();
            }

            callback.onFlockBannerUpdate(true, flashState, muted, kind, radio, mac, label, rssi, hits, remSec);
            handler.postDelayed(this, 280L);
        }
    };

    public FlockAlarmController(Context context, UiCallback callback) {
        this.appContext = context.getApplicationContext();
        this.callback = callback;
    }

    public boolean isActive() {
        return active;
    }

    public boolean isMuted() {
        return muted;
    }

    public void onFlockHit(String kind, String radio, String mac, String label,
                           int rssi, int hits, int holdSec, boolean remoteMuted) {
        boolean wasActive = this.active;
        this.active = true;
        this.kind = (kind != null && !kind.isEmpty()) ? kind : "FLOCK CAM";
        this.radio = (radio != null && !radio.isEmpty()) ? radio : "RF";
        this.mac = (mac != null) ? mac : "";
        this.label = (label != null) ? label : "";
        this.rssi = rssi;
        this.hits = hits;
        this.holdMs = Math.max(5, Math.min(60, holdSec > 0 ? holdSec : 10)) * 1000L;
        this.lastHitAtMs = System.currentTimeMillis();

        if (!wasActive) {
            this.muted = remoteMuted;
            this.lastPulseAtMs = 0L; // Trigger radar + haptic immediately on first contact
            this.flashState = true;
            handler.removeCallbacks(tickRunnable);
            handler.post(tickRunnable);
        } else {
            this.muted = remoteMuted;
            if (remoteMuted) {
                stopToneAndVibe();
            }
            long remMs = Math.max(0L, this.holdMs);
            int remSec = (int) ((remMs + 999L) / 1000L);
            callback.onFlockBannerUpdate(true, flashState, muted, this.kind, this.radio,
                    this.mac, this.label, this.rssi, this.hits, remSec);
        }
    }

    public void setMutedLocal(boolean mute) {
        this.muted = mute;
        if (mute) {
            stopToneAndVibe();
        } else if (active) {
            lastPulseAtMs = 0L;
        }
        if (active) {
            long remMs = Math.max(0L, holdMs - (System.currentTimeMillis() - lastHitAtMs));
            int remSec = (int) ((remMs + 999L) / 1000L);
            callback.onFlockBannerUpdate(true, flashState, muted, kind, radio, mac, label, rssi, hits, remSec);
        }
    }

    public void clearNow() {
        boolean wasActive = this.active;
        this.active = false;
        this.muted = false;
        handler.removeCallbacks(tickRunnable);
        stopToneAndVibe();
        if (wasActive) {
            callback.onFlockBannerUpdate(false, false, false, "", "", "", "", 0, 0, 0);
        }
    }

    public void release() {
        clearNow();
        if (toneGenerator != null) {
            try {
                toneGenerator.release();
            } catch (Exception ignored) {
            }
            toneGenerator = null;
        }
    }

    private void fireRadarAndHaptics() {
        // 1. Distinct tactical radar double-ping (non-blocking ToneGenerator)
        try {
            if (toneGenerator == null) {
                toneGenerator = new ToneGenerator(AudioManager.STREAM_MUSIC, 95);
            }
            toneGenerator.startTone(ToneGenerator.TONE_PROP_BEEP2, 240);
        } catch (Exception ignored) {
        }

        // 2. Strong non-blocking haptic double-pulse burst
        try {
            Vibrator vib = getVibrator();
            if (vib != null && vib.hasVibrator()) {
                long[] timings = {0, 170, 75, 220};
                int[] amps = {0, 255, 0, 255};
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vib.vibrate(VibrationEffect.createWaveform(timings, amps, -1));
                } else {
                    vib.vibrate(timings, -1);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void stopToneAndVibe() {
        try {
            if (toneGenerator != null) toneGenerator.stopTone();
        } catch (Exception ignored) {
        }
        try {
            Vibrator vib = getVibrator();
            if (vib != null) vib.cancel();
        } catch (Exception ignored) {
        }
    }

    private Vibrator getVibrator() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager vm = (VibratorManager) appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            return vm != null ? vm.getDefaultVibrator() : null;
        }
        return (Vibrator) appContext.getSystemService(Context.VIBRATOR_SERVICE);
    }
}
