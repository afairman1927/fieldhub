package com.fieldhub.ble;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.Locale;

/** Reads user-selected files (HTML portals or OUI CSV databases) for chunked BLE upload. */
public final class FileUploadHelper {
    private FileUploadHelper() {}

    public static byte[] readUriBytes(Context ctx, Uri uri, int maxBytes) throws Exception {
        try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IllegalStateException("Cannot open selected file");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            int total = 0;
            while ((n = in.read(buf)) >= 0) {
                total += n;
                if (total > maxBytes) {
                    throw new IllegalArgumentException("File exceeds " + (maxBytes / 1024) + " KB limit");
                }
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    public static String getDisplayName(Context ctx, Uri uri, String fallback) {
        String name = null;
        try (Cursor c = ctx.getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) name = c.getString(idx);
            }
        } catch (Exception ignored) {}
        if (name == null || name.trim().isEmpty()) return fallback;
        return name.trim();
    }

    public static String sanitizeHtmlName(String rawName) {
        String base = rawName == null ? "portal.html" : rawName.trim();
        int slash = Math.max(base.lastIndexOf('/'), base.lastIndexOf('\\'));
        if (slash >= 0) base = base.substring(slash + 1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < base.length(); i++) {
            char c = base.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '.') {
                sb.append(c);
            } else if (c == ' ') {
                sb.append('_');
            }
        }
        String out = sb.toString();
        if (out.isEmpty()) out = "portal.html";
        if (!out.toLowerCase(Locale.US).endsWith(".html")) out = out + ".html";
        if (out.length() > 36) out = out.substring(0, 31) + ".html";
        return out;
    }
}
