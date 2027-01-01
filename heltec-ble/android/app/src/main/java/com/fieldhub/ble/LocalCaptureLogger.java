package com.fieldhub.ble;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Phone-local logger for FIELDHUB:
 * - Parses Marauder console scan output (sniffbeacon, scanap, scanall) into WiGLE 1.4 CSV
 *   tagged with live phone GPS coordinates (no external Heltec GPS module needed).
 * - Logs all network scan sessions locally to phone storage (.log) instead of Heltec flash.
 * - Stores pulled high-bandwidth packet capture PCAPs locally and exports finished files
 *   to Android's public Downloads/FIELDHUB folder.
 */
public final class LocalCaptureLogger {

    private static final String PREFS = "fieldhub_local_logger";
    private static final String KEY_PHONE_ONLY = "phone_only_mode";
    private static final String KEY_AUTO_PULL = "auto_pull_pcap";

    // Matches Marauder beacon/AP output:
    //   "-58 Ch: 6 aa:bb:cc:dd:ee:ff ESSID: MyNet 11 04" (scanap/scanall)
    //   "-58 Ch: 6 aa:bb:cc:dd:ee:ff ESSID: MyNet"       (sniffbeacon)
    private static final Pattern AP_LINE_PATTERN = Pattern.compile(
            "^\\s*(-?\\d+)\\s+Ch:\\s*(\\d+)\\s+([0-9A-Fa-f]{2}(?::[0-9A-Fa-f]{2}){5})\\s+ESSID:\\s*(.*)$");

    // Trailing 2-byte 802.11 capability hex printed by apSnifferCallbackFull (e.g. " 11 04")
    private static final Pattern CAP_SUFFIX_PATTERN = Pattern.compile(
            "^(.*?)\\s+([0-9A-Fa-f]{2})\\s+([0-9A-Fa-f]{2})\\s*$");

    private static final String WIGLE_HEADER_1 =
            "WigleWifi-1.4,appRelease=0.3.0,model=FIELDHUB-Heltec-V4.3," +
            "release=Android,device=FIELDHUB,display=BLE,board=ESP32-S3,brand=FIELDHUB";
    private static final String WIGLE_HEADER_2 =
            "MAC,SSID,AuthMode,FirstSeen,Channel,Frequency,RSSI," +
            "CurrentLatitude,CurrentLongitude,AltitudeMeters,AccuracyMeters," +
            "RCOIs,MfgrId,Type";

    private static final class WardriveRecord {
        String mac;
        String ssid;
        String authMode;
        String firstSeenUtc;
        int channel;
        int freqMhz;
        int rssi;
        double lat;
        double lon;
        double alt;
        float acc;
    }

    private final Context appContext;
    private final SharedPreferences prefs;
    private final File storageDir;
    private final FieldhubModels.LoggingState state = new FieldhubModels.LoggingState();

    // Active WiGLE wardrive session
    private File wardriveFile;
    private BufferedWriter wardriveWriter;
    private final Set<String> wardriveSeenMacs = new HashSet<>();
    private final LinkedHashMap<String, WardriveRecord> wardriveLogged = new LinkedHashMap<>();

    // Active raw scan log session
    private File scanLogFile;
    private BufferedWriter scanLogWriter;

    private final SimpleDateFormat fileTsFmt;
    private final SimpleDateFormat utcIsoFmt;
    private final SimpleDateFormat lineTimeFmt;

    public LocalCaptureLogger(Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);

        File base = appContext.getExternalFilesDir("FIELDHUB");
        if (base == null) base = new File(appContext.getFilesDir(), "FIELDHUB");
        if (!base.exists()) base.mkdirs();
        this.storageDir = base;

        state.phoneOnlyMode = prefs.getBoolean(KEY_PHONE_ONLY, true);
        state.autoPullPcap = prefs.getBoolean(KEY_AUTO_PULL, true);

        fileTsFmt = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);
        utcIsoFmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
        utcIsoFmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        lineTimeFmt = new SimpleDateFormat("HH:mm:ss", Locale.US);
    }

    public File getStorageDir() {
        return storageDir;
    }

    public synchronized FieldhubModels.LoggingState getStateSnapshot() {
        return state.copy();
    }

    public synchronized boolean isPhoneOnlyMode() {
        return state.phoneOnlyMode;
    }

    public synchronized void setPhoneOnlyMode(boolean enabled) {
        state.phoneOnlyMode = enabled;
        prefs.edit().putBoolean(KEY_PHONE_ONLY, enabled).apply();
    }

    public synchronized boolean isAutoPullPcap() {
        return state.autoPullPcap;
    }

    public synchronized void setAutoPullPcap(boolean enabled) {
        state.autoPullPcap = enabled;
        prefs.edit().putBoolean(KEY_AUTO_PULL, enabled).apply();
    }

    public synchronized boolean isWardriveActive() {
        return state.wardriveActive;
    }

    public synchronized String startWardriveSession() {
        if (state.wardriveActive) return state.activeWardriveFile;
        String name = "wardrive_" + fileTsFmt.format(new Date()) + ".csv";
        wardriveFile = new File(storageDir, name);
        wardriveSeenMacs.clear();
        wardriveLogged.clear();
        try {
            wardriveWriter = new BufferedWriter(
                    new OutputStreamWriter(new FileOutputStream(wardriveFile, false), StandardCharsets.UTF_8));
            wardriveWriter.write(WIGLE_HEADER_1);
            wardriveWriter.newLine();
            wardriveWriter.write(WIGLE_HEADER_2);
            wardriveWriter.newLine();
            wardriveWriter.flush();
            state.wardriveActive = true;
            state.activeWardriveFile = name;
            state.wardriveUniqueAps = 0;
            state.wardriveLoggedAps = 0;
            state.wardriveUnfixedAps = 0;
            state.statusNote = "Wardrive CSV open: " + name;
            return name;
        } catch (Exception e) {
            closeQuietly(wardriveWriter);
            wardriveWriter = null;
            wardriveFile = null;
            state.wardriveActive = false;
            state.statusNote = "Failed to open wardrive CSV: " + e.getMessage();
            return null;
        }
    }

    public synchronized String stopWardriveSession() {
        if (!state.wardriveActive) return "";
        closeQuietly(wardriveWriter);
        wardriveWriter = null;
        state.wardriveActive = false;

        String summary = "";
        if (wardriveFile != null) {
            if (wardriveLogged.isEmpty()) {
                // Keep empty headerless/zero-AP files from cluttering storage
                wardriveFile.delete();
                summary = "Wardrive stopped (0 GPS-tagged APs)";
            } else {
                // Rewrite clean deduplicated WiGLE CSV keeping strongest-RSSI coordinates per BSSID
                rewriteCleanWigleCsv(wardriveFile, wardriveLogged);
                String exported = exportToDownloads(wardriveFile, "text/csv");
                summary = "Saved " + wardriveFile.getName() + " (" + wardriveLogged.size() + " APs)"
                        + (exported != null ? " + Downloads/FIELDHUB" : "");
            }
        }
        state.activeWardriveFile = "";
        state.statusNote = summary;
        wardriveFile = null;
        return summary;
    }

    public synchronized void startScanSession(String command) {
        stopScanSession();
        String label = sanitizeLabel(command);
        String name = "scan_" + label + "_" + fileTsFmt.format(new Date()) + ".log";
        scanLogFile = new File(storageDir, name);
        try {
            scanLogWriter = new BufferedWriter(
                    new OutputStreamWriter(new FileOutputStream(scanLogFile, false), StandardCharsets.UTF_8));
            scanLogWriter.write("# FIELDHUB Phone-Local Scan Log");
            scanLogWriter.newLine();
            scanLogWriter.write("# Command: " + command);
            scanLogWriter.newLine();
            scanLogWriter.write("# Started UTC: " + utcIsoFmt.format(new Date()));
            scanLogWriter.newLine();
            scanLogWriter.flush();
            state.scanLogActive = true;
            state.activeScanFile = name;
            state.scanLinesLogged = 0;
        } catch (Exception e) {
            closeQuietly(scanLogWriter);
            scanLogWriter = null;
            scanLogFile = null;
            state.scanLogActive = false;
            state.activeScanFile = "";
        }
    }

    public synchronized String stopScanSession() {
        if (!state.scanLogActive) return "";
        closeQuietly(scanLogWriter);
        scanLogWriter = null;
        state.scanLogActive = false;
        String result = "";
        if (scanLogFile != null) {
            if (state.scanLinesLogged == 0) {
                scanLogFile.delete();
            } else {
                String exported = exportToDownloads(scanLogFile, "text/plain");
                result = "Saved " + scanLogFile.getName() + " (" + state.scanLinesLogged + " lines)"
                        + (exported != null ? " + Downloads/FIELDHUB" : "");
            }
        }
        state.activeScanFile = "";
        scanLogFile = null;
        return result;
    }

    /**
     * Feed a complete console line emitted by the Heltec over BLE CONSOLE.
     * Returns true if wardrive AP counters changed.
     */
    public synchronized boolean onConsoleLine(String rawLine, FieldhubModels.PhoneGpsState gps) {
        if (rawLine == null) return false;
        String line = rawLine.trim();
        if (line.isEmpty()) return false;

        boolean changed = false;

        if (state.scanLogActive && scanLogWriter != null) {
            try {
                String ts = lineTimeFmt.format(new Date());
                if (gps != null && gps.hasFix) {
                    scanLogWriter.write(String.format(Locale.US, "[%s %.6f,%.6f] %s",
                            ts, gps.latitude, gps.longitude, line));
                } else {
                    scanLogWriter.write("[" + ts + "] " + line);
                }
                scanLogWriter.newLine();
                state.scanLinesLogged++;
                if ((state.scanLinesLogged % 10) == 0) scanLogWriter.flush();
            } catch (Exception ignored) {}
        }

        if (state.wardriveActive) {
            changed = parseAndLogWardriveLine(line, gps);
        }
        return changed;
    }

    private boolean parseAndLogWardriveLine(String line, FieldhubModels.PhoneGpsState gps) {
        Matcher m = AP_LINE_PATTERN.matcher(line);
        if (!m.matches()) return false;

        int rssi;
        int channel;
        try {
            rssi = Integer.parseInt(m.group(1));
            channel = Integer.parseInt(m.group(2));
        } catch (NumberFormatException e) {
            return false;
        }
        String mac = m.group(3).toLowerCase(Locale.US);
        String tail = m.group(4) != null ? m.group(4).trim() : "";

        String authMode = "[ESS]";
        String ssid = tail;
        Matcher capM = CAP_SUFFIX_PATTERN.matcher(tail);
        if (capM.matches()) {
            ssid = capM.group(1).trim();
            try {
                int cap0 = Integer.parseInt(capM.group(2), 16);
                authMode = ((cap0 & 0x10) != 0) ? "[WPA/ESS]" : "[ESS]";
            } catch (NumberFormatException ignored) {}
        }
        // Marauder substitutes the BSSID string when SSID length is 0.
        if (ssid.equalsIgnoreCase(mac)) ssid = "";

        boolean isNewSeen = wardriveSeenMacs.add(mac);
        state.wardriveUniqueAps = wardriveSeenMacs.size();

        if (gps == null || !gps.hasFix) {
            state.wardriveUnfixedAps = Math.max(0, wardriveSeenMacs.size() - wardriveLogged.size());
            return isNewSeen;
        }

        WardriveRecord existing = wardriveLogged.get(mac);
        if (existing == null) {
            WardriveRecord rec = new WardriveRecord();
            rec.mac = mac;
            rec.ssid = ssid;
            rec.authMode = authMode;
            rec.firstSeenUtc = utcIsoFmt.format(new Date());
            rec.channel = channel;
            rec.freqMhz = wigleFrequencyMHz(channel);
            rec.rssi = rssi;
            rec.lat = gps.latitude;
            rec.lon = gps.longitude;
            rec.alt = gps.altitude;
            rec.acc = gps.accuracy;
            wardriveLogged.put(mac, rec);
            state.wardriveLoggedAps = wardriveLogged.size();
            state.wardriveUnfixedAps = Math.max(0, wardriveSeenMacs.size() - wardriveLogged.size());
            appendCsvRow(rec);
            return true;
        } else {
            // Update to strongest-RSSI coordinates & fill hidden SSID/auth if discovered
            boolean improved = false;
            if (rssi > existing.rssi) {
                existing.rssi = rssi;
                existing.lat = gps.latitude;
                existing.lon = gps.longitude;
                existing.alt = gps.altitude;
                existing.acc = gps.accuracy;
                existing.channel = channel;
                existing.freqMhz = wigleFrequencyMHz(channel);
                improved = true;
            }
            if (existing.ssid.isEmpty() && !ssid.isEmpty()) {
                existing.ssid = ssid;
                improved = true;
            }
            if ("[ESS]".equals(existing.authMode) && !"[ESS]".equals(authMode)) {
                existing.authMode = authMode;
                improved = true;
            }
            return improved;
        }
    }

    private void appendCsvRow(WardriveRecord r) {
        if (wardriveWriter == null) return;
        try {
            wardriveWriter.write(formatCsvRow(r));
            wardriveWriter.newLine();
            wardriveWriter.flush();
        } catch (Exception ignored) {}
    }

    private void rewriteCleanWigleCsv(File target, Map<String, WardriveRecord> records) {
        try (BufferedWriter bw = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(target, false), StandardCharsets.UTF_8))) {
            bw.write(WIGLE_HEADER_1);
            bw.newLine();
            bw.write(WIGLE_HEADER_2);
            bw.newLine();
            for (WardriveRecord r : records.values()) {
                bw.write(formatCsvRow(r));
                bw.newLine();
            }
            bw.flush();
        } catch (Exception ignored) {}
    }

    private static String formatCsvRow(WardriveRecord r) {
        return String.format(Locale.US,
                "%s,%s,%s,%s,%d,%d,%d,%.7f,%.7f,%.1f,%.1f,,,WIFI",
                r.mac,
                csvEscape(r.ssid),
                r.authMode,
                r.firstSeenUtc,
                r.channel,
                r.freqMhz,
                r.rssi,
                r.lat,
                r.lon,
                r.alt,
                r.acc);
    }

    private static String csvEscape(String value) {
        if (value == null || value.isEmpty()) return "";
        String clean = value.replace("\r", "").replace("\n", "");
        if (clean.contains(",") || clean.contains("\"")) {
            return "\"" + clean.replace("\"", "\"\"") + "\"";
        }
        return clean;
    }

    private static int wigleFrequencyMHz(int channel) {
        if (channel >= 1 && channel <= 13) return 2407 + (channel * 5);
        if (channel == 14) return 2484;
        if (channel >= 32 && channel <= 177) return 5000 + (channel * 5);
        return 0;
    }

    /** Save a post-scan Last-10 JSON snapshot to phone-local storage + Downloads/FIELDHUB. */
    public synchronized File saveScanResultsJson(String rawJson) {
        if (rawJson == null || rawJson.trim().isEmpty()) return null;
        String pretty = rawJson.trim();
        try {
            pretty = new org.json.JSONObject(pretty).toString(2);
        } catch (Exception ignored) {}
        String name = "scan_results_" + fileTsFmt.format(new Date()) + ".json";
        File out = new File(storageDir, name);
        try (FileOutputStream fos = new FileOutputStream(out)) {
            fos.write(pretty.getBytes(StandardCharsets.UTF_8));
            fos.flush();
            exportToDownloads(out, "application/json");
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    /** Save a PCAP or capture pulled from Heltec's temp buffer into phone-local storage + Downloads. */
    public synchronized File savePulledCapture(String remotePath, byte[] data) {
        String baseName = remotePath;
        int slash = baseName.lastIndexOf('/');
        if (slash >= 0) baseName = baseName.substring(slash + 1);
        if (baseName.isEmpty()) baseName = "capture_" + fileTsFmt.format(new Date()) + ".pcap";

        File out = new File(storageDir, baseName);
        if (out.exists()) {
            int dot = baseName.lastIndexOf('.');
            String stem = dot > 0 ? baseName.substring(0, dot) : baseName;
            String ext = dot > 0 ? baseName.substring(dot) : "";
            out = new File(storageDir, stem + "_" + fileTsFmt.format(new Date()) + ext);
        }
        try (FileOutputStream fos = new FileOutputStream(out)) {
            fos.write(data);
            fos.flush();
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    public synchronized List<FieldhubModels.LocalLogFile> listLocalFiles() {
        List<FieldhubModels.LocalLogFile> result = new ArrayList<>();
        File[] files = storageDir.listFiles();
        if (files == null) return result;
        Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (File f : files) {
            if (!f.isFile()) continue;
            FieldhubModels.LocalLogFile lf = new FieldhubModels.LocalLogFile();
            lf.name = f.getName();
            lf.path = f.getAbsolutePath();
            lf.size = f.length();
            lf.lastModifiedMs = f.lastModified();
            String low = lf.name.toLowerCase(Locale.US);
            if (low.startsWith("canbus_") || low.startsWith("can_") || low.startsWith("scan_can")) lf.kind = "can";
            else if (low.endsWith(".csv") || low.startsWith("wardrive_")) lf.kind = "wardrive";
            else if (low.endsWith(".json")) lf.kind = "json";
            else if (low.endsWith(".pcap")) lf.kind = "pcap";
            else if (low.endsWith(".kml") || low.endsWith(".gpx") || low.endsWith(".zip")) lf.kind = "export";
            else lf.kind = "scan";
            result.add(lf);
        }
        return result;
    }

    public synchronized long getTotalLocalBytes() {
        long sum = 0;
        File[] files = storageDir.listFiles();
        if (files != null) {
            for (File f : files) if (f.isFile()) sum += f.length();
        }
        return sum;
    }

    public synchronized boolean deleteLocalFile(String absPath) {
        if (absPath == null || absPath.isEmpty()) return false;
        File target = new File(absPath);
        if (!target.getAbsolutePath().startsWith(storageDir.getAbsolutePath())) return false;
        if (wardriveFile != null && target.getAbsolutePath().equals(wardriveFile.getAbsolutePath())) return false;
        if (scanLogFile != null && target.getAbsolutePath().equals(scanLogFile.getAbsolutePath())) return false;
        return target.delete();
    }

    public String readFullText(String absPath) {
        return readPreview(absPath, 256 * 1024);
    }

    public String readPreview(String absPath, int maxBytes) {
        try {
            File f = new File(absPath);
            if (!f.isFile()) return "";
            int toRead = (int) Math.min(f.length(), maxBytes);
            byte[] buf = new byte[toRead];
            try (FileInputStream fis = new FileInputStream(f)) {
                int got = fis.read(buf);
                if (got <= 0) return "";
                return new String(buf, 0, got, StandardCharsets.UTF_8);
            }
        } catch (Exception e) {
            return "Preview error: " + e.getMessage();
        }
    }

    public String exportToDownloads(File localFile, String mimeType) {
        if (localFile == null || !localFile.isFile()) return null;
        try {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, localFile.getName());
            cv.put(MediaStore.MediaColumns.MIME_TYPE, mimeType != null ? mimeType : "application/octet-stream");
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/FIELDHUB");

            ContentResolver cr = appContext.getContentResolver();
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) return null;
            try (OutputStream os = cr.openOutputStream(uri);
                 FileInputStream fis = new FileInputStream(localFile)) {
                if (os == null) return null;
                byte[] buf = new byte[8192];
                int n;
                while ((n = fis.read(buf)) > 0) os.write(buf, 0, n);
            }
            return uri.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static String sanitizeLabel(String cmd) {
        if (cmd == null || cmd.trim().isEmpty()) return "session";
        String first = cmd.trim().split("\\s+")[0].toLowerCase(Locale.US);
        String clean = first.replaceAll("[^a-z0-9_-]", "");
        return clean.isEmpty() ? "session" : clean;
    }

    private static void closeQuietly(BufferedWriter bw) {
        if (bw != null) {
            try { bw.flush(); } catch (Exception ignored) {}
            try { bw.close(); } catch (Exception ignored) {}
        }
    }
}
