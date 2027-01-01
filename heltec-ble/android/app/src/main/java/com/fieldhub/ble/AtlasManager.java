package com.fieldhub.ble;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Persistent Multi-Session Regional Wardrive Atlas manager for FIELDHUB v3.1.1.
 *
 * Combines unlimited wardrive CSV sessions into named regional Atlases (towns, cities, counties,
 * states) stored under <filesDir>/atlases/<name>.json. Deduplicates by normalized MAC/BSSID while
 * preserving the strongest RSSI fix, cumulative sighting count, non-empty SSID/auth, offline
 * 46,521-entry IEEE OUI vendor classification, and Flock/ALPR/LPRD alerts.
 */
public final class AtlasManager {

    public static final class AtlasSummary {
        public String name = "";
        public File file;
        public int sessionCount = 0;
        public int pointCount = 0;
        public int flockCount = 0;
        public long updatedMs = 0L;
    }

    public static final class AtlasData {
        public String name = "Regional Atlas";
        public long updatedMs = System.currentTimeMillis();
        public final List<String> sessions = new ArrayList<>();
        public final List<ExportHelper.MapPoint> points = new ArrayList<>();
    }

    private final File atlasDir;
    private final LocalOuiDatabase ouiDb;

    public AtlasManager(Context ctx) {
        this.atlasDir = new File(ctx.getFilesDir(), "atlases");
        if (!atlasDir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            atlasDir.mkdirs();
        }
        this.ouiDb = LocalOuiDatabase.get(ctx);
    }

    public List<AtlasSummary> listAtlases() {
        List<AtlasSummary> out = new ArrayList<>();
        File[] files = atlasDir.listFiles((dir, name) -> name.endsWith(".json"));
        if (files == null) return out;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
        for (File f : files) {
            try {
                AtlasData d = loadAtlasFile(f);
                AtlasSummary s = new AtlasSummary();
                s.name = d.name;
                s.file = f;
                s.sessionCount = d.sessions.size();
                s.pointCount = d.points.size();
                s.updatedMs = d.updatedMs > 0 ? d.updatedMs : f.lastModified();
                for (ExportHelper.MapPoint p : d.points) {
                    if ("Flock".equals(p.category)) s.flockCount++;
                }
                out.add(s);
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    public AtlasData loadAtlas(String name) throws Exception {
        File f = fileForName(name);
        if (!f.exists()) {
            AtlasData empty = new AtlasData();
            empty.name = cleanDisplayName(name);
            return empty;
        }
        return loadAtlasFile(f);
    }

    public AtlasData loadAtlasFile(File f) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
        }
        JSONObject root = new JSONObject(sb.toString());
        AtlasData d = new AtlasData();
        d.name = root.optString("name", f.getName().replace(".json", ""));
        d.updatedMs = root.optLong("updatedMs", f.lastModified());

        JSONArray sArr = root.optJSONArray("sessions");
        if (sArr != null) {
            for (int i = 0; i < sArr.length(); i++) {
                String s = sArr.optString(i, "");
                if (!s.isEmpty()) d.sessions.add(s);
            }
        }
        JSONArray pArr = root.optJSONArray("points");
        if (pArr != null) {
            for (int i = 0; i < pArr.length(); i++) {
                JSONObject po = pArr.optJSONObject(i);
                if (po == null) continue;
                ExportHelper.MapPoint p = new ExportHelper.MapPoint();
                p.mac = po.optString("mac", "");
                p.ssid = po.optString("ssid", "");
                p.auth = po.optString("auth", "");
                p.firstSeen = po.optString("seenAt", "");
                p.channel = po.optInt("ch", 0);
                p.rssi = po.optInt("rssi", -90);
                p.lat = po.optDouble("lat", 0.0);
                p.lon = po.optDouble("lon", 0.0);
                p.alt = po.optDouble("alt", 0.0);
                p.type = po.optString("type", "WIFI");
                p.category = po.optString("cat", "Other");
                p.vendor = po.optString("vendor", "");
                p.seen = Math.max(1, po.optInt("seen", 1));
                p.source = po.optString("src", "");
                d.points.add(p);
            }
        }
        return d;
    }

    public File saveAtlas(AtlasData atlas) throws Exception {
        atlas.name = cleanDisplayName(atlas.name);
        atlas.updatedMs = System.currentTimeMillis();

        JSONObject root = new JSONObject();
        root.put("name", atlas.name);
        root.put("updatedMs", atlas.updatedMs);

        JSONArray sArr = new JSONArray();
        for (String s : atlas.sessions) sArr.put(s);
        root.put("sessions", sArr);

        JSONArray pArr = new JSONArray();
        for (ExportHelper.MapPoint p : atlas.points) {
            JSONObject po = new JSONObject();
            po.put("mac", p.mac);
            po.put("ssid", p.ssid);
            po.put("auth", p.auth);
            po.put("seenAt", p.firstSeen);
            po.put("ch", p.channel);
            po.put("rssi", p.rssi);
            po.put("lat", p.lat);
            po.put("lon", p.lon);
            po.put("alt", p.alt);
            po.put("type", p.type);
            po.put("cat", p.category);
            po.put("vendor", p.vendor);
            po.put("seen", p.seen);
            po.put("src", p.source);
            pArr.put(po);
        }
        root.put("points", pArr);

        File out = fileForName(atlas.name);
        try (OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(out), StandardCharsets.UTF_8)) {
            w.write(root.toString());
        }
        return out;
    }

    public boolean deleteAtlas(String name) {
        File f = fileForName(name);
        return f.exists() && f.delete();
    }

    /**
     * Merges a list of WiGLE CSV files into a named Atlas (creating or appending to it).
     * Deduplicates by MAC/BSSID, keeping the strongest RSSI GPS coordinate and incrementing seen count.
     */
    public AtlasData mergeCsvFiles(String atlasName, List<File> csvFiles) throws Exception {
        AtlasData atlas = loadAtlas(atlasName);
        Map<String, ExportHelper.MapPoint> byKey = new LinkedHashMap<>();
        for (ExportHelper.MapPoint existing : atlas.points) {
            byKey.put(pointKey(existing), existing);
        }
        Set<String> sessionSet = new LinkedHashSet<>(atlas.sessions);

        for (File csv : csvFiles) {
            if (csv == null || !csv.exists()) continue;
            try (InputStream is = new FileInputStream(csv)) {
                List<ExportHelper.MapPoint> parsed = ExportHelper.parseWigleCsv(is, ouiDb);
                mergePointList(byKey, parsed, csv.getName());
                sessionSet.add(csv.getName());
            }
        }

        atlas.sessions.clear();
        atlas.sessions.addAll(sessionSet);
        atlas.points.clear();
        atlas.points.addAll(byKey.values());
        saveAtlas(atlas);
        return atlas;
    }

    /** Merges an arbitrary parsed CSV stream (e.g. external dropped file) into an existing or new Atlas. */
    public AtlasData mergeStream(String atlasName, String sessionLabel, InputStream is) throws Exception {
        AtlasData atlas = loadAtlas(atlasName);
        Map<String, ExportHelper.MapPoint> byKey = new LinkedHashMap<>();
        for (ExportHelper.MapPoint existing : atlas.points) {
            byKey.put(pointKey(existing), existing);
        }
        Set<String> sessionSet = new LinkedHashSet<>(atlas.sessions);

        List<ExportHelper.MapPoint> parsed = ExportHelper.parseWigleCsv(is, ouiDb);
        mergePointList(byKey, parsed, sessionLabel);
        if (sessionLabel != null && !sessionLabel.isEmpty()) sessionSet.add(sessionLabel);

        atlas.sessions.clear();
        atlas.sessions.addAll(sessionSet);
        atlas.points.clear();
        atlas.points.addAll(byKey.values());
        saveAtlas(atlas);
        return atlas;
    }

    private void mergePointList(Map<String, ExportHelper.MapPoint> byKey,
                                List<ExportHelper.MapPoint> incoming,
                                String sourceName) {
        for (ExportHelper.MapPoint p : incoming) {
            p.source = sourceName != null ? sourceName : "";
            String k = pointKey(p);
            ExportHelper.MapPoint cur = byKey.get(k);
            if (cur == null) {
                p.seen = Math.max(1, p.seen);
                byKey.put(k, p);
            } else {
                cur.seen += Math.max(1, p.seen);
                // Keep coordinates & channel from the strongest RSSI sighting (closer to emitter)
                if (p.rssi > cur.rssi && p.rssi < 0) {
                    cur.rssi = p.rssi;
                    cur.lat = p.lat;
                    cur.lon = p.lon;
                    cur.alt = p.alt;
                    if (p.channel > 0) cur.channel = p.channel;
                }
                if (cur.ssid.isEmpty() && !p.ssid.isEmpty()) cur.ssid = p.ssid;
                if (cur.auth.isEmpty() && !p.auth.isEmpty()) cur.auth = p.auth;
                if (cur.firstSeen.isEmpty() && !p.firstSeen.isEmpty()) cur.firstSeen = p.firstSeen;
                if ("Flock".equals(p.category)) {
                    cur.category = "Flock";
                    if (!p.vendor.isEmpty()) cur.vendor = p.vendor;
                } else if (cur.vendor.isEmpty() && !p.vendor.isEmpty()) {
                    cur.vendor = p.vendor;
                }
            }
        }
    }

    private static String pointKey(ExportHelper.MapPoint p) {
        if (p.mac != null && !p.mac.isEmpty()) {
            return p.mac.toUpperCase(Locale.US);
        }
        return String.format(Locale.US, "%s@%.5f,%.5f", p.ssid, p.lat, p.lon);
    }

    private File fileForName(String name) {
        String safe = cleanDisplayName(name)
                .toLowerCase(Locale.US)
                .replaceAll("[^a-z0-9._-]+", "_");
        if (safe.isEmpty()) safe = "regional_atlas";
        return new File(atlasDir, safe + ".json");
    }

    private static String cleanDisplayName(String name) {
        if (name == null || name.trim().isEmpty()) return "Regional Atlas";
        return name.trim();
    }
}
