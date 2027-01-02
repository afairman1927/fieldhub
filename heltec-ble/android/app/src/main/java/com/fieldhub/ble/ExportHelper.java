package com.fieldhub.ble;

import androidx.annotation.Nullable;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * WiGLE CSV parser, offline IEEE OUI classifier (including Flock/ALPR/LPRD flagging),
 * KML/GPX/WiGLE-CSV map exporter, and Session ZIP archive builder.
 */
public final class ExportHelper {
    private ExportHelper() {}

    public static final class MapPoint {
        public String mac = "";
        public String ssid = "";
        public String auth = "";
        public String firstSeen = "";
        public int channel = 0;
        public int rssi = -90;
        public double lat = 0.0;
        public double lon = 0.0;
        public double alt = 0.0;
        public String type = "WIFI";
        public String category = "Other"; // Flock, IoT, UAS, Camera, Router, Other
        public String vendor = "";
        public int seen = 1;
        public String source = "";
    }

    public static List<MapPoint> parseWigleCsv(InputStream is) throws Exception {
        return parseWigleCsv(is, null);
    }

    public static List<MapPoint> parseWigleCsv(InputStream is, @Nullable LocalOuiDatabase ouiDb) throws Exception {
        List<MapPoint> pts = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            int idxMac = 0, idxSsid = 1, idxAuth = 2, idxSeen = 3, idxCh = 4, idxRssi = 6,
                    idxLat = 7, idxLon = 8, idxAlt = 9, idxType = 13;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("WigleWifi-")) continue;
                List<String> cols = splitCsvLine(line);
                if (cols.size() < 8) continue;

                if ("MAC".equalsIgnoreCase(cols.get(0))) {
                    for (int i = 0; i < cols.size(); i++) {
                        String h = cols.get(i).trim().toLowerCase(Locale.US);
                        if ("mac".equals(h)) idxMac = i;
                        else if ("ssid".equals(h)) idxSsid = i;
                        else if ("authmode".equals(h)) idxAuth = i;
                        else if ("firstseen".equals(h)) idxSeen = i;
                        else if ("channel".equals(h)) idxCh = i;
                        else if ("rssi".equals(h)) idxRssi = i;
                        else if ("currentlatitude".equals(h)) idxLat = i;
                        else if ("currentlongitude".equals(h)) idxLon = i;
                        else if ("altitudemeters".equals(h)) idxAlt = i;
                        else if ("type".equals(h)) idxType = i;
                    }
                    continue;
                }

                double lat = parseDoubleSafe(colAt(cols, idxLat), Double.NaN);
                double lon = parseDoubleSafe(colAt(cols, idxLon), Double.NaN);
                if (Double.isNaN(lat) || Double.isNaN(lon) || (lat == 0.0 && lon == 0.0)) continue;
                if (lat < -90.0 || lat > 90.0 || lon < -180.0 || lon > 180.0) continue;

                MapPoint p = new MapPoint();
                p.mac = colAt(cols, idxMac).toUpperCase(Locale.US);
                p.ssid = colAt(cols, idxSsid);
                p.auth = colAt(cols, idxAuth);
                p.firstSeen = colAt(cols, idxSeen);
                p.channel = (int) parseDoubleSafe(colAt(cols, idxCh), 0);
                p.rssi = (int) parseDoubleSafe(colAt(cols, idxRssi), -90);
                p.lat = lat;
                p.lon = lon;
                p.alt = parseDoubleSafe(colAt(cols, idxAlt), 0.0);
                p.type = colAt(cols, idxType).isEmpty() ? "WIFI" : colAt(cols, idxType);
                classifyCategory(p, ouiDb);
                pts.add(p);
                if (pts.size() >= 25000) break;
            }
        }
        return pts;
    }

    public static void classifyCategory(MapPoint p) {
        classifyCategory(p, null);
    }

    public static void classifyCategory(MapPoint p, @Nullable LocalOuiDatabase ouiDb) {
        String typeUp = p.type != null ? p.type.trim().toUpperCase(Locale.US) : "";
        if ("CELL_ALERT".equals(typeUp)) {
            p.category = "CellAlert";
            if (p.vendor == null || p.vendor.isEmpty()) p.vendor = "Cellular Anomaly (Heuristic)";
            return;
        }
        if ("CELL".equals(typeUp) || "GSM".equals(typeUp) || "LTE".equals(typeUp)
                || "NR".equals(typeUp) || "WCDMA".equals(typeUp)) {
            p.category = "Cell";
            if (p.vendor == null || p.vendor.isEmpty()) p.vendor = "Cell Tower (" + typeUp + ")";
            return;
        }

        String mac = p.mac != null ? p.mac.toUpperCase(Locale.US) : "";
        String ssid = p.ssid != null ? p.ssid.toLowerCase(Locale.US) : "";

        // 1. Check offline 46.5k IEEE OUI + curated ALPR/Drone/IoT DB first when available
        if (ouiDb != null && mac.length() >= 8) {
            FieldhubModels.OuiLookupResult res = ouiDb.lookup(mac);
            if (res != null && res.vendor != null
                    && !"Invalid MAC/OUI".equals(res.vendor)
                    && !"Unassigned IEEE OUI".equals(res.vendor)) {
                p.vendor = res.vendor;
                if ("Surveillance".equalsIgnoreCase(res.category)) {
                    p.category = "Flock";
                    return;
                } else if ("Drone".equalsIgnoreCase(res.category)) {
                    p.category = "UAS";
                    return;
                } else if ("Camera".equalsIgnoreCase(res.category)) {
                    p.category = "Camera";
                    return;
                } else if ("IoT".equalsIgnoreCase(res.category)) {
                    p.category = "IoT";
                    return;
                } else if ("Router".equalsIgnoreCase(res.category)) {
                    p.category = "Router";
                    return;
                }
            }
        }

        // 2. Worldwide Flock / ALPR / LPRD SSID & OUI fallback
        if (ssid.contains("flock") || ssid.contains("penguin-") || ssid.contains("alpr")
                || ssid.contains("anpr") || ssid.contains("lprd") || ssid.contains("axon")
                || ssid.contains("autovu") || ssid.contains("genetec") || ssid.contains("vigilant")
                || ssid.contains("elsag") || ssid.contains("tattile") || ssid.contains("neology")
                || mac.startsWith("EC:1B:BD") || mac.startsWith("58:8E:81")
                || mac.startsWith("90:35:EA") || mac.startsWith("B4:E3:F9")
                || mac.startsWith("00:25:DF") || mac.startsWith("00:1D:20")) {
            p.category = "Flock";
            if (p.vendor.isEmpty()) p.vendor = "Flock / ALPR / LPRD";
        } else if (ssid.contains("ring") || ssid.contains("cam") || ssid.contains("arlo")
                || ssid.contains("hikvision") || ssid.contains("reolink")
                || mac.startsWith("54:E0:19") || mac.startsWith("34:3E:A4")) {
            p.category = "Camera";
            if (p.vendor.isEmpty()) p.vendor = "Camera/Sensor";
        } else if (ssid.contains("dji") || ssid.contains("mavic") || ssid.contains("skydio")
                || ssid.contains("autel") || ssid.contains("parrot")
                || mac.startsWith("60:60:1F") || mac.startsWith("34:D2:62")
                || mac.startsWith("48:1C:B9") || mac.startsWith("A0:14:3D")) {
            p.category = "UAS";
            if (p.vendor.isEmpty()) p.vendor = "UAS / Radio";
        } else if (ssid.contains("shelly") || ssid.contains("esp") || ssid.contains("tuya")
                || ssid.contains("wyze") || ssid.contains("sonoff") || ssid.contains("tasmota")
                || ssid.contains("govee")
                || mac.startsWith("24:6F:28") || mac.startsWith("30:AE:A4")
                || mac.startsWith("A4:CF:12") || mac.startsWith("7C:9E:BD")
                || mac.startsWith("DC:A6:32") || mac.startsWith("B8:27:EB")) {
            p.category = "IoT";
            if (p.vendor.isEmpty()) p.vendor = "IoT / Sensor";
        } else if (!p.ssid.isEmpty()) {
            p.category = "Router";
            if (p.vendor.isEmpty()) p.vendor = "Wi-Fi AP";
        } else {
            p.category = "Other";
            if (p.vendor.isEmpty()) p.vendor = "Unknown";
        }
    }

    public static File exportKml(File outDir, String baseName, List<MapPoint> points) throws Exception {
        String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        String clean = sanitizeBase(baseName);
        File out = new File(outDir, clean + "_" + ts + ".kml");
        try (OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(out), StandardCharsets.UTF_8)) {
            w.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
            w.write("<kml xmlns=\"http://www.opengis.net/kml/2.2\">\n<Document>\n");
            w.write("<name>FIELDHUB " + xmlEsc(clean) + "</name>\n");
            writeKmlStyle(w, "Flock", "ff3c2aff");
            writeKmlStyle(w, "CellAlert", "ff2a2aff");
            writeKmlStyle(w, "Cell", "ffffe500");
            writeKmlStyle(w, "IoT", "ffd4f500");
            writeKmlStyle(w, "UAS", "ff00b0ff");
            writeKmlStyle(w, "Camera", "ff5050ff");
            writeKmlStyle(w, "Router", "ffffe500");
            writeKmlStyle(w, "Other", "ffb09a3c");

            for (MapPoint p : points) {
                String label = (p.ssid == null || p.ssid.isEmpty()) ? p.mac : p.ssid;
                w.write("<Placemark>\n");
                w.write("  <name>" + xmlEsc(label) + "</name>\n");
                w.write("  <styleUrl>#" + xmlEsc(p.category) + "</styleUrl>\n");
                w.write("  <description>" + xmlEsc(
                        "MAC: " + p.mac + " | Vendor: " + p.vendor + " | Cat: " + p.category +
                        " | Ch: " + p.channel + " | Best RSSI: " + p.rssi + " dBm" +
                        " | Seen: " + p.seen + "x | Auth: " + p.auth + " | First: " + p.firstSeen) + "</description>\n");
                w.write(String.format(Locale.US,
                        "  <Point><coordinates>%.7f,%.7f,%.1f</coordinates></Point>\n",
                        p.lon, p.lat, p.alt));
                w.write("</Placemark>\n");
            }
            w.write("</Document>\n</kml>\n");
        }
        return out;
    }

    private static void writeKmlStyle(OutputStreamWriter w, String id, String abgr) throws Exception {
        w.write("<Style id=\"" + id + "\"><IconStyle><color>" + abgr
                + "</color><scale>1.0</scale><Icon><href>http://maps.google.com/mapfiles/kml/paddle/wht-blank.png</href></Icon></IconStyle></Style>\n");
    }

    public static File exportGpx(File outDir, String baseName, List<MapPoint> points) throws Exception {
        String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        String clean = sanitizeBase(baseName);
        File out = new File(outDir, clean + "_" + ts + ".gpx");
        try (OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(out), StandardCharsets.UTF_8)) {
            w.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
            w.write("<gpx version=\"1.1\" creator=\"FIELDHUB v3.1.3\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n");
            w.write("<metadata><name>FIELDHUB " + xmlEsc(clean) + "</name></metadata>\n");
            for (MapPoint p : points) {
                String label = (p.ssid == null || p.ssid.isEmpty()) ? p.mac : p.ssid;
                w.write(String.format(Locale.US, "<wpt lat=\"%.7f\" lon=\"%.7f\">\n", p.lat, p.lon));
                w.write(String.format(Locale.US, "  <ele>%.1f</ele>\n", p.alt));
                w.write("  <name>" + xmlEsc(label) + "</name>\n");
                w.write("  <desc>" + xmlEsc(p.mac + " | " + p.vendor + " | " + p.category
                        + " | Ch " + p.channel + " | " + p.rssi + " dBm | " + p.seen + "x | " + p.auth) + "</desc>\n");
                w.write("  <type>" + xmlEsc(p.category) + "</type>\n");
                w.write("</wpt>\n");
            }
            w.write("</gpx>\n");
        }
        return out;
    }

    /** Export a single session or merged multi-session Regional Atlas as a standard WiGLE-1.4 CSV. */
    public static File exportWigleCsv(File outDir, String baseName, List<MapPoint> points) throws Exception {
        String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        String clean = sanitizeBase(baseName);
        File out = new File(outDir, clean + "_merged_" + ts + ".csv");
        try (OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(out), StandardCharsets.UTF_8)) {
            w.write("WigleWifi-1.4,appRelease=FIELDHUB-3.1.3,model=HeltecV4.3,release=3.1.3,device=FIELDHUB,display=OLED,board=ESP32S3,brand=FIELDHUB\n");
            w.write("MAC,SSID,AuthMode,FirstSeen,Channel,Frequency,RSSI,CurrentLatitude,CurrentLongitude,AltitudeMeters,AccuracyMeters,RCOIs,MfgrId,Type\n");
            for (MapPoint p : points) {
                int freq = (p.channel >= 1 && p.channel <= 13) ? (2407 + p.channel * 5)
                        : (p.channel == 14 ? 2484 : 0);
                w.write(csvEsc(p.mac) + ","
                        + csvEsc(p.ssid) + ","
                        + csvEsc(p.auth) + ","
                        + csvEsc(p.firstSeen) + ","
                        + p.channel + ","
                        + freq + ","
                        + p.rssi + ","
                        + String.format(Locale.US, "%.7f,%.7f,%.1f,5.0,,,", p.lat, p.lon, p.alt)
                        + csvEsc(p.type.isEmpty() ? "WIFI" : p.type) + "\n");
            }
        }
        return out;
    }

    public static File createSessionZip(File storageDir, List<FieldhubModels.LocalLogFile> files) throws Exception {
        String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        File zipFile = new File(storageDir, "fieldhub_session_" + ts + ".zip");
        byte[] buf = new byte[8192];
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zipFile))) {
            for (FieldhubModels.LocalLogFile lf : files) {
                File f = new File(lf.path);
                if (!f.exists() || !f.isFile() || f.getName().endsWith(".zip")) continue;
                zos.putNextEntry(new ZipEntry(f.getName()));
                try (FileInputStream fis = new FileInputStream(f)) {
                    int n;
                    while ((n = fis.read(buf)) > 0) zos.write(buf, 0, n);
                }
                zos.closeEntry();
            }
        }
        return zipFile;
    }

    private static List<String> splitCsvLine(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                if (inQuotes && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cur.append('"');
                    i++;
                } else {
                    inQuotes = !inQuotes;
                }
            } else if (c == ',' && !inQuotes) {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        out.add(cur.toString());
        return out;
    }

    private static String colAt(List<String> cols, int idx) {
        return (idx >= 0 && idx < cols.size()) ? cols.get(idx).trim() : "";
    }

    private static double parseDoubleSafe(String s, double def) {
        try { return Double.parseDouble(s); } catch (Exception e) { return def; }
    }

    private static String sanitizeBase(String s) {
        if (s == null || s.trim().isEmpty()) return "wardrive";
        String c = s.replaceAll("\\.[^.]+$", "").replaceAll("[^A-Za-z0-9._-]", "_");
        return c.isEmpty() ? "wardrive" : c;
    }

    private static String csvEsc(String s) {
        if (s == null) return "";
        if (s.contains(",") || s.contains("\"") || s.contains("\n")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    private static String xmlEsc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
