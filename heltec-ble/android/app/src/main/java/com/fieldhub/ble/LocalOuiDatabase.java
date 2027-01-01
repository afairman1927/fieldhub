package com.fieldhub.ble;

import android.content.Context;

import androidx.annotation.Nullable;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Full offline IEEE OUI (MA-L / MA-M / MA-S / IAB — 46,500+ official vendors) +
 * worldwide ALPR/LPRD/Drone/IoT classifier bundled inside the FIELDHUB APK.
 *
 * Loads lazily on a background thread (or on first lookup) in ~60 ms and resolves
 * any MAC or OUI prefix in O(1) without needing network access or Heltec connectivity.
 */
public final class LocalOuiDatabase {

    private static volatile LocalOuiDatabase instance;

    private final Context appContext;
    private final Map<String, String> ouiMap = new HashMap<>(65536);
    private volatile boolean loaded = false;

    private static final Map<String, String[]> CURATED_MODELS = new HashMap<>();
    static {
        // Flock Safety ALPR / Penguin / Raven OUIs
        String[] flock = {"Flock Safety", "ALPR / Penguin / Falcon Camera", "Surveillance"};
        for (String o : new String[]{
                "EC1BBD", "588E81", "9035EA", "B4E3F9", "040D84", "F082C0", "1C34F1",
                "385B44", "943469", "D8F3BC", "744CA1", "145AFC", "E4AAEA", "3C9180",
                "803049", "083A88", "70C94E", "9C2F9D", "940853", "B41E52", "D411D6",
                "C03532", "F46ADD", "24B2B9", "00F48D", "D03957", "E8D0FC", "B81EA4",
                "700894", "5800E3", "5C93A2", "646E69", "14B5CD", "E00AF6", "F8A2D6"
        }) {
            CURATED_MODELS.put(o, flock);
        }
        // Global Patrol Car / Stationary ALPR & ANPR Vendors
        CURATED_MODELS.put("0025DF", new String[]{"Axon Enterprise", "Fleet ALPR / Signal / BodyWorn", "Surveillance"});
        CURATED_MODELS.put("001D20", new String[]{"Genetec", "AutoVu ALPR System", "Surveillance"});
        CURATED_MODELS.put("001885", new String[]{"Avigilon", "ALPR / Security Camera", "Surveillance"});
        CURATED_MODELS.put("701AD5", new String[]{"Avigilon", "ALPR / Security Camera", "Surveillance"});
        CURATED_MODELS.put("001497", new String[]{"Tattile", "Vega / Stark ANPR Camera", "Surveillance"});
        CURATED_MODELS.put("000A8D", new String[]{"Neology / PIPS", "PIPS ALPR Camera", "Surveillance"});
        CURATED_MODELS.put("00113B", new String[]{"Jenoptik", "TraffiStar / Vector ANPR", "Surveillance"});
        CURATED_MODELS.put("001B1B", new String[]{"Kapsch TrafficCom", "ANPR / Tolling Enforcement", "Surveillance"});
        CURATED_MODELS.put("003044", new String[]{"Cradlepoint", "Mobile Patrol / Fleet Router", "Vehicle"});
        CURATED_MODELS.put("00A0D5", new String[]{"Sierra Wireless", "AirLink Mobile Fleet Router", "Vehicle"});
        CURATED_MODELS.put("00143E", new String[]{"Sierra Wireless", "AirLink Mobile Gateway", "Vehicle"});
        // Drones / UAS
        for (String o : new String[]{"60601F", "34D262", "481CB9", "04A85A", "E47A2C", "58B858", "D43A2E", "ACB57D"}) {
            CURATED_MODELS.put(o, new String[]{"DJI", "Mavic / Mini / Matrice UAV", "Drone"});
        }
        for (String o : new String[]{"9003B7", "A0143D", "00121C", "00267E"}) {
            CURATED_MODELS.put(o, new String[]{"Parrot", "Anafi / Bebop UAV", "Drone"});
        }
        CURATED_MODELS.put("EC5BCD", new String[]{"Autel Robotics", "EVO Series UAV", "Drone"});
        CURATED_MODELS.put("70886B", new String[]{"Autel Robotics", "EVO Series UAV", "Drone"});
        CURATED_MODELS.put("381D14", new String[]{"Skydio", "Skydio 2/X2/X10 UAV", "Drone"});
        // RF Tools & Smart Home / IoT
        CURATED_MODELS.put("80E126", new String[]{"Flipper Devices", "Flipper Zero BLE", "RF-Tool"});
        CURATED_MODELS.put("80E127", new String[]{"Flipper Devices", "Flipper Zero BLE", "RF-Tool"});
        CURATED_MODELS.put("0CFA22", new String[]{"Flipper Devices", "Flipper Zero", "RF-Tool"});
        CURATED_MODELS.put("A4C138", new String[]{"Telink / Govee", "Smart LED / BLE Sensor", "IoT"});
        CURATED_MODELS.put("6074F4", new String[]{"Govee", "Smart LED / Sensor", "IoT"});
        CURATED_MODELS.put("D4ADFC", new String[]{"Govee", "Smart LED / Sensor", "IoT"});
    }

    private LocalOuiDatabase(Context ctx) {
        this.appContext = ctx.getApplicationContext();
    }

    public static LocalOuiDatabase get(Context ctx) {
        if (instance == null) {
            synchronized (LocalOuiDatabase.class) {
                if (instance == null) {
                    instance = new LocalOuiDatabase(ctx);
                }
            }
        }
        return instance;
    }

    public void preloadAsync() {
        if (loaded) return;
        new Thread(this::ensureLoaded, "fieldhub-oui-load").start();
    }

    public synchronized void ensureLoaded() {
        if (loaded) return;
        try (InputStream is = appContext.getAssets().open("oui_ieee.tsv.gz");
             GZIPInputStream gz = new GZIPInputStream(is);
             BufferedReader br = new BufferedReader(new InputStreamReader(gz, StandardCharsets.UTF_8), 16384)) {
            String line;
            while ((line = br.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (tab > 0 && tab + 1 < line.length()) {
                    ouiMap.put(line.substring(0, tab), line.substring(tab + 1));
                }
            }
        } catch (Exception ignored) {
        }
        loaded = true;
    }

    public int entryCount() {
        ensureLoaded();
        return ouiMap.size();
    }

    public static String normalizeHex(String raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder(12);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if ((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F')) {
                sb.append(Character.toUpperCase(c));
            }
        }
        return sb.toString();
    }

    public static String formatMac(String hex) {
        if (hex == null || (hex.length() != 6 && hex.length() != 12)) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < hex.length(); i += 2) {
            if (i > 0) sb.append(':');
            sb.append(hex.charAt(i)).append(hex.charAt(i + 1));
        }
        return sb.toString();
    }

    public FieldhubModels.OuiLookupResult lookup(String rawMacOrOui) {
        ensureLoaded();
        FieldhubModels.OuiLookupResult res = new FieldhubModels.OuiLookupResult();
        String hex = normalizeHex(rawMacOrOui);
        if (hex.length() < 6) {
            res.mac = rawMacOrOui != null ? rawMacOrOui.trim() : "";
            res.vendor = "Invalid MAC/OUI";
            res.model = "Enter 6 or 12 hex digits (e.g. 60:60:1F)";
            res.category = "Unknown";
            return res;
        }
        if (hex.length() > 12) hex = hex.substring(0, 12);
        String keyLenHex = (hex.length() >= 12) ? hex.substring(0, 12) : hex.substring(0, 6);
        res.mac = formatMac(keyLenHex);
        String p6 = hex.substring(0, 6);

        // 1. Check curated ALPR/LPRD/Drone/IoT model overrides
        String[] cur = CURATED_MODELS.get(p6);
        if (cur != null) {
            res.vendor = cur[0];
            res.model = cur[1];
            res.category = cur[2];
            return res;
        }

        // 2. Check IEEE MA-S (9 hex), MA-M (7 hex), then MA-L (6 hex)
        String org = null;
        if (hex.length() >= 9) org = ouiMap.get(hex.substring(0, 9));
        if (org == null && hex.length() >= 7) org = ouiMap.get(hex.substring(0, 7));
        if (org == null) org = ouiMap.get(p6);

        if (org != null && !org.isEmpty()) {
            res.vendor = org;
            res.category = inferCategory(org);
            res.model = "IEEE OUI " + formatMac(p6);
            return res;
        }

        // 3. Check Locally Administered / Randomized MAC bit (bit 1 of first octet)
        int firstOctet = Integer.parseInt(p6.substring(0, 2), 16);
        if ((firstOctet & 0x02) != 0) {
            res.vendor = "Private / Randomized MAC";
            res.model = "Locally Administered Address (LAA)";
            res.category = "Randomized";
            res.isRandomized = true;
            return res;
        }

        res.vendor = "Unassigned IEEE OUI";
        res.model = "OUI " + formatMac(p6);
        res.category = "Unknown";
        return res;
    }

    /**
     * Enrich an existing Heltec OuiLookupResult when Heltec's small flash table returned Unknown.
     */
    public FieldhubModels.OuiLookupResult enrich(@Nullable FieldhubModels.OuiLookupResult heltecRes) {
        if (heltecRes == null) return new FieldhubModels.OuiLookupResult();
        boolean isUnknown = heltecRes.vendor == null || heltecRes.vendor.isEmpty()
                || "Unknown".equalsIgnoreCase(heltecRes.vendor)
                || heltecRes.vendor.startsWith("Private/Random");
        if (!isUnknown) return heltecRes;

        FieldhubModels.OuiLookupResult local = lookup(heltecRes.mac);
        if (!"Unassigned IEEE OUI".equals(local.vendor) && !"Invalid MAC/OUI".equals(local.vendor)) {
            heltecRes.vendor = local.vendor;
            if (heltecRes.model == null || heltecRes.model.isEmpty() || heltecRes.model.startsWith("OUI ")) {
                heltecRes.model = local.model;
            }
            if (heltecRes.category == null || heltecRes.category.isEmpty() || "Unknown".equalsIgnoreCase(heltecRes.category)) {
                heltecRes.category = local.category;
            }
            heltecRes.isRandomized = local.isRandomized;
        }
        return heltecRes;
    }

    private static String inferCategory(String org) {
        String low = org.toLowerCase(Locale.US);
        if (low.contains("flock") || low.contains("axon") || low.contains("taser") ||
                low.contains("genetec") || low.contains("vigilant") || low.contains("elsag") ||
                low.contains("jenoptik") || low.contains("kapsch") || low.contains("tattile") ||
                low.contains("neology") || low.contains("avigilon") || low.contains("verkada")) {
            return "Surveillance";
        }
        if (low.contains("dji") || low.contains("parrot") || low.contains("autel") ||
                low.contains("skydio") || low.contains("yuneec")) {
            return "Drone";
        }
        if (low.contains("hikvision") || low.contains("dahua") || low.contains("axis") ||
                low.contains("hanwha") || low.contains("bosch security") || low.contains("reolink") ||
                low.contains("arlo") || low.contains("ring ") || low.contains("wyze") || low.contains("amcrest")) {
            return "Camera";
        }
        if (low.contains("espressif") || low.contains("tuya") || low.contains("shelly") ||
                low.contains("govee") || low.contains("telink") || low.contains("nordic") ||
                low.contains("texas instruments") || low.contains("silicon lab") ||
                low.contains("sonos") || low.contains("roku") || low.contains("ecobee") ||
                low.contains("philips") || low.contains("signify") || low.contains("nest") ||
                low.contains("amazon") || low.contains("aqara") || low.contains("lumi")) {
            return "IoT";
        }
        if (low.contains("cisco") || low.contains("ubiquiti") || low.contains("netgear") ||
                low.contains("tp-link") || low.contains("asus") || low.contains("aruba") ||
                low.contains("mikrotik") || low.contains("linksys") || low.contains("arris") ||
                low.contains("commscope") || low.contains("sagemcom") || low.contains("technicolor") ||
                low.contains("d-link") || low.contains("belkin") || low.contains("eero") ||
                low.contains("meraki") || low.contains("juniper") || low.contains("ruckus") ||
                low.contains("starlink") || low.contains("spacex")) {
            return "Router";
        }
        if (low.contains("tesla") || low.contains("cradlepoint") || low.contains("sierra wireless") ||
                low.contains("harman") || low.contains("continental automotive") || low.contains("bosch")) {
            return "Vehicle";
        }
        if (low.contains("apple") || low.contains("samsung") || low.contains("google") ||
                low.contains("intel") || low.contains("realtek") || low.contains("qualcomm") ||
                low.contains("broadcom") || low.contains("murata") || low.contains("xiaomi") ||
                low.contains("motorola") || low.contains("oneplus") || low.contains("lg elec") ||
                low.contains("sony") || low.contains("dell") || low.contains("hewlett") ||
                low.contains("lenovo") || low.contains("microsoft")) {
            return "Client";
        }
        return "IEEE";
    }
}
