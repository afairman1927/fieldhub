package com.fieldhub.ble;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;

import androidx.core.content.ContextCompat;
import androidx.core.content.res.ResourcesCompat;

import com.google.android.material.button.MaterialButton;

/**
 * Cached loader for the exact Heltec OLED ProFont typeface (MIT ProFontWindows.ttf)
 * and OLED turquoise-cyan on pure black button/contrast styling helpers.
 */
public final class OledFonts {
    private static volatile Typeface cached;

    private OledFonts() {}

    public static Typeface profont(Context ctx) {
        if (cached != null) return cached;
        synchronized (OledFonts.class) {
            if (cached == null && ctx != null) {
                try {
                    cached = ResourcesCompat.getFont(ctx, R.font.profont);
                } catch (Exception ignored) {
                }
                if (cached == null) cached = Typeface.MONOSPACE;
            }
        }
        return cached != null ? cached : Typeface.MONOSPACE;
    }

    /** Returns high-contrast ink color (dark on bright cyan/aqua/amber, bright cyan/white on dark/red). */
    public static int contrastTextColor(Context ctx, int bgColorRes) {
        if (bgColorRes == R.color.fh_primary
                || bgColorRes == R.color.fh_green
                || bgColorRes == R.color.fh_amber
                || bgColorRes == R.color.fh_oled_glow) {
            return ContextCompat.getColor(ctx, R.color.fh_on_cyan);
        }
        if (bgColorRes == R.color.fh_red) {
            return Color.WHITE;
        }
        return ContextCompat.getColor(ctx, R.color.fh_text);
    }

    /** Applies consistent OLED ProFont, sharp corners, contrast ink, and cyan border to buttons. */
    public static void styleOledButton(MaterialButton b, Context ctx, int bgColorRes) {
        float d = ctx.getResources().getDisplayMetrics().density;
        b.setTypeface(profont(ctx), Typeface.BOLD);
        b.setTextColor(contrastTextColor(ctx, bgColorRes));
        b.setBackgroundTintList(ContextCompat.getColorStateList(ctx, bgColorRes));
        b.setCornerRadius(Math.round(4f * d));
        if (bgColorRes == R.color.fh_surface || bgColorRes == R.color.fh_surface_alt
                || bgColorRes == R.color.fh_primary_dark || bgColorRes == R.color.fh_bg) {
            b.setStrokeColor(ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.fh_border)));
            b.setStrokeWidth(Math.round(1f * d));
        } else {
            b.setStrokeWidth(0);
        }
    }
}
