package com.fieldhub.ble;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/** Typed state models decoded from FIELDHUB @FH:* BLE CTRL JSON frames. */
public final class FieldhubModels {
    private FieldhubModels() {}

    public static final class DeviceStatus {
        public String hw = "Heltec V4.3";
        public String ver = "";
        public int scanMode = 0;
        public String scan = "";
        public boolean btPaused = false;
        public int btTimer = 45;
        public int btRem = 0;
        public int batPct = -1;
        public int batMv = -1;
        public boolean gpsOk = false;
        public boolean gpsFix = false;
        public int gpsSats = 0;
        public String lat = "0";
        public String lon = "0";
        public double alt = 0.0;
        public double acc = 0.0;
        public String gpsDt = "";
        public long heap = 0;
        public long psram = 0;
        public long fsUsed = 0;
        public long fsTotal = 0;
        public long uptime = 0;
        public String wifiIp = "";
        public String rns = "";
        public String note = "";

        public static DeviceStatus fromJson(JSONObject o) {
            DeviceStatus s = new DeviceStatus();
            s.hw = o.optString("hw", s.hw);
            s.ver = o.optString("ver", "");
            s.scanMode = o.optInt("scanMode", 0);
            s.scan = o.optString("scan", "");
            s.btPaused = o.optBoolean("btPaused", false);
            s.btTimer = o.optInt("btTimer", 45);
            s.btRem = o.optInt("btRem", 0);
            s.batPct = o.optInt("batPct", -1);
            s.batMv = o.optInt("batMv", -1);
            s.gpsOk = o.optBoolean("gpsOk", false);
            s.gpsFix = o.optBoolean("gpsFix", false);
            s.gpsSats = o.optInt("gpsSats", 0);
            s.lat = o.optString("lat", "0");
            s.lon = o.optString("lon", "0");
            s.alt = o.optDouble("alt", 0.0);
            s.acc = o.optDouble("acc", 0.0);
            s.gpsDt = o.optString("gpsDt", "");
            s.heap = o.optLong("heap", 0);
            s.psram = o.optLong("psram", 0);
            s.fsUsed = o.optLong("fsUsed", 0);
            s.fsTotal = o.optLong("fsTotal", 0);
            s.uptime = o.optLong("uptime", 0);
            s.wifiIp = o.optString("wifiIp", "");
            s.rns = o.optString("rns", "");
            s.note = o.optString("note", "");
            return s;
        }
    }

    public static final class RadioConfig {
        public boolean on = false;
        public double freq = 915.0;
        public double bw = 125.0;
        public int sf = 8;
        public int cr = 5;
        public int power = 2;
        public boolean udp = true;
    }

    public static final class Peer {
        public String hash = "";
        public String name = "?";
        public long age = 0;
    }

    public static final class NetMessage {
        public long id = 0;
        public long at = 0;
        public String dir = "";
        public String peer = "";
        public String text = "";
        public String status = "";
    }

    public static final class ReticulumState {
        public String state = "unknown";
        public String lora = "off";
        public String hash = "";
        public String error = "";
        public long rx = 0;
        public long tx = 0;
        public long txerr = 0;
        public double rssi = 0;
        public double snr = 0;
        public RadioConfig cfg = new RadioConfig();
        public final List<Peer> peers = new ArrayList<>();
        public final List<NetMessage> msgs = new ArrayList<>();

        public static ReticulumState fromJson(JSONObject o) {
            ReticulumState n = new ReticulumState();
            n.state = o.optString("state", "unknown");
            n.lora = o.optString("lora", "off");
            n.hash = o.optString("hash", "");
            n.error = o.optString("error", "");
            n.rx = o.optLong("rx", 0);
            n.tx = o.optLong("tx", 0);
            n.txerr = o.optLong("txerr", 0);
            n.rssi = o.optDouble("rssi", 0);
            n.snr = o.optDouble("snr", 0);
            JSONObject c = o.optJSONObject("cfg");
            if (c != null) {
                n.cfg.on = c.optBoolean("on", false);
                n.cfg.freq = c.optDouble("freq", 915.0);
                n.cfg.bw = c.optDouble("bw", 125.0);
                n.cfg.sf = c.optInt("sf", 8);
                n.cfg.cr = c.optInt("cr", 5);
                n.cfg.power = c.optInt("power", 2);
                n.cfg.udp = c.optBoolean("udp", true);
            }
            JSONArray ps = o.optJSONArray("peers");
            if (ps != null) {
                for (int i = 0; i < ps.length(); i++) {
                    JSONObject po = ps.optJSONObject(i);
                    if (po == null) continue;
                    Peer p = new Peer();
                    p.hash = po.optString("hash", "");
                    p.name = po.optString("name", "?");
                    p.age = po.optLong("age", 0);
                    n.peers.add(p);
                }
            }
            JSONArray ms = o.optJSONArray("msgs");
            if (ms != null) {
                for (int i = 0; i < ms.length(); i++) {
                    JSONObject mo = ms.optJSONObject(i);
                    if (mo == null) continue;
                    NetMessage m = new NetMessage();
                    m.id = mo.optLong("id", 0);
                    m.at = mo.optLong("at", 0);
                    m.dir = mo.optString("dir", "");
                    m.peer = mo.optString("peer", "");
                    m.text = mo.optString("text", "");
                    m.status = mo.optString("status", "");
                    n.msgs.add(m);
                }
            }
            return n;
        }
    }

    public static final class CaptureFile {
        public String path = "";
        public long size = 0;

        public String baseName() {
            int idx = path.lastIndexOf('/');
            return idx >= 0 ? path.substring(idx + 1) : path;
        }
    }

    public static final class MacroSlot {
        public int index = 0;
        public String name = "";
        public String cmds = "";
    }

    public static final class DownloadProgress {
        public boolean active = false;
        public String path = "";
        public long received = 0;
        public long total = 0;
        public String message = "";
        public String savedUri = "";
    }

    public static final class PhoneGpsState {
        public boolean active = false;
        public boolean hasFix = false;
        public double latitude = 0.0;
        public double longitude = 0.0;
        public double altitude = 0.0;
        public float accuracy = 0.0f;
        public float speedMps = 0.0f;
        public int satsUsed = 0;
        public int satsVisible = 0;
        public String provider = "";
        public long fixTimeMs = 0;
        public String error = "";

        public PhoneGpsState copy() {
            PhoneGpsState c = new PhoneGpsState();
            c.active = active;
            c.hasFix = hasFix;
            c.latitude = latitude;
            c.longitude = longitude;
            c.altitude = altitude;
            c.accuracy = accuracy;
            c.speedMps = speedMps;
            c.satsUsed = satsUsed;
            c.satsVisible = satsVisible;
            c.provider = provider;
            c.fixTimeMs = fixTimeMs;
            c.error = error;
            return c;
        }
    }

    public static final class LocalLogFile {
        public String name = "";
        public String path = "";
        public long size = 0;
        public long lastModifiedMs = 0;
        public String kind = "scan"; // "wardrive", "scan", "pcap"
    }

    public static final class LoggingState {
        public boolean phoneOnlyMode = true;
        public boolean autoPullPcap = true;
        public boolean wardriveActive = false;
        public boolean scanLogActive = false;
        public String activeWardriveFile = "";
        public String activeScanFile = "";
        public int wardriveUniqueAps = 0;
        public int wardriveLoggedAps = 0;
        public int wardriveUnfixedAps = 0;
        public int scanLinesLogged = 0;
        public String statusNote = "";

        public LoggingState copy() {
            LoggingState c = new LoggingState();
            c.phoneOnlyMode = phoneOnlyMode;
            c.autoPullPcap = autoPullPcap;
            c.wardriveActive = wardriveActive;
            c.scanLogActive = scanLogActive;
            c.activeWardriveFile = activeWardriveFile;
            c.activeScanFile = activeScanFile;
            c.wardriveUniqueAps = wardriveUniqueAps;
            c.wardriveLoggedAps = wardriveLoggedAps;
            c.wardriveUnfixedAps = wardriveUnfixedAps;
            c.scanLinesLogged = scanLinesLogged;
            c.statusNote = statusNote;
            return c;
        }
    }

    public static final class UiSyncState {
        public long seq = 0;
        public String src = "board";
        public int cat = 0;
        public String catId = "wardriver";
        public String catLabel = "WarDriver";
        public boolean inSub = false;
        public int sub = 0;
        public int subCount = 0;
        public String item = "WarDriver";
        public String subLine = "";
        public String icon = "wardriver";
        public int tab = 0;
        public String portal = "";
        public String portalAp = "FIELDHUB-Lab";
        public boolean portalActive = false;
        public boolean phoneWd = false;
        public boolean telView = false;
        public String toast = "";

        public static UiSyncState fromJson(JSONObject o) {
            UiSyncState u = new UiSyncState();
            u.seq = o.optLong("seq", 0);
            u.src = o.optString("src", "board");
            u.cat = o.optInt("cat", 0);
            u.catId = o.optString("catId", "wardriver");
            u.catLabel = o.optString("catLabel", "WarDriver");
            u.inSub = o.optBoolean("inSub", false);
            u.sub = o.optInt("sub", 0);
            u.subCount = o.optInt("subCount", 0);
            u.item = o.optString("item", u.catLabel);
            u.subLine = o.optString("subLine", "");
            u.icon = o.optString("icon", "wardriver");
            u.tab = o.optInt("tab", 0);
            u.portal = o.optString("portal", "");
            u.portalAp = o.optString("portalAp", "FIELDHUB-Lab");
            u.portalActive = o.optBoolean("portalActive", false);
            u.phoneWd = o.optBoolean("phoneWd", false);
            u.telView = o.optBoolean("telView", false);
            u.toast = o.optString("toast", "");
            return u;
        }
    }

    public static final class PortalFile {
        public String name = "";
        public long size = 0;
    }

    public static final class PortalState {
        public String active = "";
        public String ap = "FIELDHUB-Lab";
        public boolean running = false;
        public final List<PortalFile> files = new ArrayList<>();

        public static PortalState fromJson(JSONObject o) {
            PortalState p = new PortalState();
            p.active = o.optString("active", "");
            p.ap = o.optString("ap", "FIELDHUB-Lab");
            p.running = o.optBoolean("running", false);
            JSONArray arr = o.optJSONArray("files");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject fo = arr.optJSONObject(i);
                    if (fo == null) continue;
                    PortalFile pf = new PortalFile();
                    pf.name = fo.optString("name", "");
                    pf.size = fo.optLong("size", 0);
                    p.files.add(pf);
                }
            }
            return p;
        }
    }

    public static final class TargetDevice {
        public int index = 0;
        public String mac = "";
        public String name = "";
        public int channel = 0;
        public int rssi = -100;
        public String vendor = "Unknown";
        public String model = "Generic";
        public String category = "Unknown";
        public boolean isProtected = false;
        public boolean isRandomized = false;
        public boolean selected = false;
        public boolean isBle = false;
    }

    public static final class ProtectedEntry {
        public String mac = "";
        public String label = "";
    }

    public static final class TargetInventory {
        public final List<TargetDevice> aps = new ArrayList<>();
        public final List<TargetDevice> ble = new ArrayList<>();
        public int ouiBuiltin = 0;
        public int ouiCustom = 0;
        public final List<ProtectedEntry> protectedList = new ArrayList<>();

        public static TargetInventory fromJson(JSONObject o) {
            TargetInventory inv = new TargetInventory();
            JSONArray apsArr = o.optJSONArray("aps");
            if (apsArr != null) {
                for (int i = 0; i < apsArr.length(); i++) {
                    JSONObject ao = apsArr.optJSONObject(i);
                    if (ao == null) continue;
                    TargetDevice d = new TargetDevice();
                    d.index = ao.optInt("i", i);
                    d.mac = ao.optString("mac", "");
                    d.name = ao.optString("ssid", "");
                    d.channel = ao.optInt("ch", 0);
                    d.rssi = ao.optInt("rssi", -100);
                    d.vendor = ao.optString("vendor", "Unknown");
                    d.model = ao.optString("model", "Generic");
                    d.category = ao.optString("cat", "Unknown");
                    d.isProtected = ao.optBoolean("prot", false);
                    d.isRandomized = ao.optBoolean("rand", false);
                    d.selected = ao.optBoolean("sel", false);
                    d.isBle = false;
                    inv.aps.add(d);
                }
            }
            JSONArray bleArr = o.optJSONArray("ble");
            if (bleArr != null) {
                for (int i = 0; i < bleArr.length(); i++) {
                    JSONObject bo = bleArr.optJSONObject(i);
                    if (bo == null) continue;
                    TargetDevice d = new TargetDevice();
                    d.index = bo.optInt("i", i);
                    d.mac = bo.optString("mac", "");
                    d.name = bo.optString("name", "");
                    d.rssi = bo.optInt("rssi", -100);
                    d.vendor = bo.optString("vendor", "Unknown");
                    d.model = bo.optString("model", "Generic");
                    d.category = bo.optString("cat", "Unknown");
                    d.isProtected = bo.optBoolean("prot", false);
                    d.isRandomized = bo.optBoolean("rand", false);
                    d.isBle = true;
                    inv.ble.add(d);
                }
            }
            JSONObject oui = o.optJSONObject("oui");
            if (oui != null) {
                inv.ouiBuiltin = oui.optInt("builtin", 0);
                inv.ouiCustom = oui.optInt("custom", 0);
                JSONArray pArr = oui.optJSONArray("protected");
                if (pArr != null) {
                    for (int i = 0; i < pArr.length(); i++) {
                        JSONObject po = pArr.optJSONObject(i);
                        if (po == null) continue;
                        ProtectedEntry pe = new ProtectedEntry();
                        pe.mac = po.optString("mac", "");
                        pe.label = po.optString("label", "");
                        inv.protectedList.add(pe);
                    }
                }
            }
            return inv;
        }
    }

    public static final class OuiLookupResult {
        public String mac = "";
        public String vendor = "Unknown";
        public String model = "Generic";
        public String category = "Unknown";
        public boolean isProtected = false;
        public boolean isRandomized = false;

        public static OuiLookupResult fromJson(JSONObject o) {
            OuiLookupResult r = new OuiLookupResult();
            r.mac = o.optString("mac", "");
            r.vendor = o.optString("vendor", "Unknown");
            r.model = o.optString("model", "Generic");
            r.category = o.optString("cat", "Unknown");
            r.isProtected = o.optBoolean("prot", false);
            r.isRandomized = o.optBoolean("rand", false);
            return r;
        }
    }
}
