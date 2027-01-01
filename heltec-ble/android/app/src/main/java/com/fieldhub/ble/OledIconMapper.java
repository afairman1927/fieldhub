package com.fieldhub.ble;

import androidx.annotation.DrawableRes;

/** Maps Heltec OLED icon identifiers to matching Android vector drawables. */
public final class OledIconMapper {
    private OledIconMapper() {}

    @DrawableRes
    public static int resolve(String iconId) {
        if (iconId == null) return R.drawable.ic_fh_wardriver;
        switch (iconId) {
            case "wardriver": return R.drawable.ic_fh_wardriver;
            case "wifi":      return R.drawable.ic_fh_wifi;
            case "bluetooth": return R.drawable.ic_fh_bluetooth;
            case "portal":    return R.drawable.ic_fh_portal;
            case "lora":      return R.drawable.ic_fh_lora;
            case "mac":       return R.drawable.ic_fh_mac;
            case "macro":     return R.drawable.ic_fh_macro;
            case "system":    return R.drawable.ic_fh_system;
            case "shield":    return R.drawable.ic_fh_shield;
            case "radar":     return R.drawable.ic_fh_radar;
            case "play":      return R.drawable.ic_fh_play;
            case "stop":      return R.drawable.ic_fh_stop;
            case "back":      return R.drawable.ic_fh_back;
            case "announce":  return R.drawable.ic_fh_announce;
            case "canbus":    return R.drawable.ic_fh_canbus;
            default:          return R.drawable.ic_fh_wardriver;
        }
    }
}
