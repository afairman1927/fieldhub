package com.fieldhub.ble;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/** Typed state models decoded from FIELDHUB @FH:* BLE and Wi-Fi Bridge CTRL JSON frames. */
public final class FieldhubModels {
    private FieldhubModels() {}

    public static final class ScanCounts {
        public int ap = 0;
        public int sta = 0;
        public int ble = 0;
        public int ip = 0;
        public int probe = 0;
        public int bcn = 0;
        public int mgmt = 0;
        public int data = 0;
        public int eapol = 0;
        public int auth4 = 0;
        public int flock = 0;
        public int rid = 0;
        public int canIds = 0;
        public int canFps = 0;
    }

    public static final class DeviceStatus {
        public String hw = "Heltec V4.3";
        public String fw = "v3.1.1";
        public String ver = "";
        public int scanMode = 0;
        public String scan = "";
        public boolean btPaused = false;
        public boolean wifiBridge = false;
        public String wifiSsid = "";
        public int btTimer = 0;
        public int btRem = 0;
        public boolean stealth = false;
        public boolean canActive = false;
        public int canKbps = 500;
        public int watchCount = 0;
        public boolean sentryOn = false;
        public String sentryPeer = "";
        public boolean flockActive = false;
        public boolean flockMuted = false;
        public int flockHold = 10;
        public String focus = "";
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
        public ScanCounts counts = new ScanCounts();
        public int[] chHist = new int[13];

        public static DeviceStatus fromJson(JSONObject o) {
            DeviceStatus s = new DeviceStatus();
            s.hw = o.optString("hw", s.hw);
            s.fw = o.optString("fw", s.fw);
            s.ver = o.optString("ver", "");
            s.scanMode = o.optInt("scanMode", 0);
            s.scan = o.optString("scan", "");
            s.btPaused = o.optBoolean("btPaused", false);
            s.wifiBridge = o.optBoolean("wifiBridge", false);
            s.wifiSsid = o.optString("wifiSsid", "");
            s.btTimer = o.optInt("btTimer", 0);
            s.btRem = o.optInt("btRem", 0);
            s.stealth = o.optBoolean("stealth", false);
            s.canActive = o.optBoolean("canActive", false);
            s.canKbps = o.optInt("canKbps", 500);
            s.watchCount = o.optInt("watchCount", 0);
            s.sentryOn = o.optBoolean("sentryOn", false);
            s.sentryPeer = o.optString("sentryPeer", "");
            s.flockActive = o.optBoolean("flockActive", false);
            s.flockMuted = o.optBoolean("flockMuted", false);
            s.flockHold = o.optInt("flockHold", 10);
            s.focus = o.optString("focus", "");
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

            JSONObject c = o.optJSONObject("counts");
            if (c != null) {
                s.counts.ap = c.optInt("ap", 0);
                s.counts.sta = c.optInt("sta", 0);
                s.counts.ble = c.optInt("ble", 0);
                s.counts.ip = c.optInt("ip", 0);
                s.counts.probe = c.optInt("probe", 0);
                s.counts.bcn = c.optInt("bcn", 0);
                s.counts.mgmt = c.optInt("mgmt", 0);
                s.counts.data = c.optInt("data", 0);
                s.counts.eapol = c.optInt("eapol", 0);
                s.counts.auth4 = c.optInt("auth4", 0);
                s.counts.flock = c.optInt("flock", 0);
                s.counts.rid = c.optInt("rid", 0);
                s.counts.canIds = c.optInt("canIds", 0);
                s.counts.canFps = c.optInt("canFps", 0);
            }
            JSONArray ch = o.optJSONArray("chHist");
            if (ch != null) {
                for (int i = 0; i < Math.min(13, ch.length()); i++) {
                    s.chHist[i] = ch.optInt(i, 0);
                }
            }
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
        public String kind = "scan"; // "wardrive", "scan", "pcap", "export", "can"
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
        public int catCount = 9;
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
        public boolean stealth = false;
        public String toast = "";

        public static UiSyncState fromJson(JSONObject o) {
            UiSyncState u = new UiSyncState();
            u.seq = o.optLong("seq", 0);
            u.src = o.optString("src", "board");
            u.cat = o.optInt("cat", 0);
            u.catCount = o.optInt("catCount", 9);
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
            u.stealth = o.optBoolean("stealth", false);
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
        public String kind = "ap"; // "ap", "sta", "ble", "ip"
        public String mac = "";
        public String name = "";
        public int channel = 0;
        public int rssi = -100;
        public int packets = 0;
        public int authCount = 0;
        public String vendor = "Unknown";
        public String model = "Generic";
        public String category = "Unknown";
        public boolean isProtected = false;
        public boolean isWatched = false;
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
                    d.kind = "ap";
                    d.mac = ao.optString("mac", "");
                    d.name = ao.optString("ssid", "");
                    d.channel = ao.optInt("ch", 0);
                    d.rssi = ao.optInt("rssi", -100);
                    d.vendor = ao.optString("vendor", "Unknown");
                    d.model = ao.optString("model", "Generic");
                    d.category = ao.optString("cat", "Unknown");
                    d.isProtected = ao.optBoolean("prot", false);
                    d.isWatched = ao.optBoolean("watch", false);
                    d.isRandomized = ao.optBoolean("rand", false);
                    d.authCount = ao.optInt("auth", 0);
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
                    d.kind = "ble";
                    d.mac = bo.optString("mac", "");
                    d.name = bo.optString("name", "");
                    d.rssi = bo.optInt("rssi", -100);
                    d.vendor = bo.optString("vendor", "Unknown");
                    d.model = bo.optString("model", "Generic");
                    d.category = bo.optString("cat", "Unknown");
                    d.isProtected = bo.optBoolean("prot", false);
                    d.isWatched = bo.optBoolean("watch", false);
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

    /** Post-scan last-10 paged snapshot across APs, Stations, BLE devices, and LAN IPs. */
    public static final class ScanResults {
        public final List<TargetDevice> aps = new ArrayList<>();
        public final List<TargetDevice> stas = new ArrayList<>();
        public final List<TargetDevice> ble = new ArrayList<>();
        public final List<TargetDevice> ips = new ArrayList<>();
        public final int[] chHist = new int[13];
        public String focus = "";

        public static ScanResults fromJson(JSONObject o) {
            ScanResults r = new ScanResults();
            r.focus = o.optString("focus", "");
            JSONArray apsArr = o.optJSONArray("aps");
            if (apsArr != null) {
                for (int i = 0; i < apsArr.length(); i++) {
                    JSONObject ao = apsArr.optJSONObject(i);
                    if (ao == null) continue;
                    TargetDevice d = new TargetDevice();
                    d.index = ao.optInt("i", i);
                    d.kind = "ap";
                    d.mac = ao.optString("mac", "");
                    d.name = ao.optString("ssid", "");
                    d.channel = ao.optInt("ch", 0);
                    d.rssi = ao.optInt("rssi", -100);
                    d.vendor = ao.optString("vendor", "Unknown");
                    d.model = ao.optString("model", "Generic");
                    d.category = ao.optString("cat", "Unknown");
                    d.isProtected = ao.optBoolean("prot", false);
                    d.isWatched = ao.optBoolean("watch", false);
                    d.authCount = ao.optInt("auth", 0);
                    d.selected = ao.optBoolean("sel", false);
                    r.aps.add(d);
                }
            }
            JSONArray staArr = o.optJSONArray("stas");
            if (staArr != null) {
                for (int i = 0; i < staArr.length(); i++) {
                    JSONObject so = staArr.optJSONObject(i);
                    if (so == null) continue;
                    TargetDevice d = new TargetDevice();
                    d.index = so.optInt("i", i);
                    d.kind = "sta";
                    d.mac = so.optString("mac", "");
                    d.name = d.mac;
                    d.packets = so.optInt("pkts", 0);
                    d.vendor = so.optString("vendor", "Unknown");
                    d.model = so.optString("model", "Generic");
                    d.category = so.optString("cat", "Unknown");
                    d.isProtected = so.optBoolean("prot", false);
                    d.isWatched = so.optBoolean("watch", false);
                    d.selected = so.optBoolean("sel", false);
                    r.stas.add(d);
                }
            }
            JSONArray bleArr = o.optJSONArray("ble");
            if (bleArr != null) {
                for (int i = 0; i < bleArr.length(); i++) {
                    JSONObject bo = bleArr.optJSONObject(i);
                    if (bo == null) continue;
                    TargetDevice d = new TargetDevice();
                    d.index = bo.optInt("i", i);
                    d.kind = "ble";
                    d.isBle = true;
                    d.mac = bo.optString("mac", "");
                    d.name = bo.optString("name", "");
                    d.rssi = bo.optInt("rssi", -100);
                    d.vendor = bo.optString("vendor", "Unknown");
                    d.model = bo.optString("model", "Generic");
                    d.category = bo.optString("cat", "Unknown");
                    d.isProtected = bo.optBoolean("prot", false);
                    d.isWatched = bo.optBoolean("watch", false);
                    r.ble.add(d);
                }
            }
            JSONArray ipArr = o.optJSONArray("ips");
            if (ipArr != null) {
                for (int i = 0; i < ipArr.length(); i++) {
                    JSONObject io = ipArr.optJSONObject(i);
                    if (io == null) continue;
                    TargetDevice d = new TargetDevice();
                    d.index = io.optInt("i", i);
                    d.kind = "ip";
                    d.mac = io.optString("ip", "");
                    d.name = d.mac;
                    d.category = "LAN Host";
                    r.ips.add(d);
                }
            }
            JSONArray ch = o.optJSONArray("chHist");
            if (ch != null) {
                for (int i = 0; i < Math.min(13, ch.length()); i++) {
                    r.chHist[i] = ch.optInt(i, 0);
                }
            }
            return r;
        }
    }

    public static final class FoxHuntState {
        public boolean active = false;
        public String name = "";
        public String mac = "";
        public int rssi = -100;
        public int pct = 0;
        public int ch = 0;
        public boolean bt = false;

        public static FoxHuntState fromJson(JSONObject o) {
            FoxHuntState f = new FoxHuntState();
            f.active = o.optBoolean("active", false);
            f.name = o.optString("name", "");
            f.mac = o.optString("mac", "");
            f.rssi = o.optInt("rssi", -100);
            f.pct = o.optInt("pct", 0);
            f.ch = o.optInt("ch", 0);
            f.bt = o.optBoolean("bt", false);
            return f;
        }
    }

    public static final class CanIdEntry {
        public String id = "";
        public boolean ext = false;
        public int dlc = 0;
        public String data = "";
        public long count = 0;
        public int dtMs = 0;
    }

    public static final class CanState {
        public boolean active = false;
        public String mode = "listen";
        public int kbps = 500;
        public int txPin = 4;
        public int rxPin = 6;
        public long rxTotal = 0;
        public int fps = 0;
        public int uniq = 0;
        public String filter = "";
        public int obdRpm = -1;
        public int obdKph = -1;
        public int obdCoolant = -999;
        public int obdThrottle = -1;
        public int obdLoad = -1;
        public final List<CanIdEntry> ids = new ArrayList<>();

        public static CanState fromJson(JSONObject o) {
            CanState c = new CanState();
            c.active = o.optBoolean("active", false);
            c.mode = o.optString("mode", "listen");
            c.kbps = o.optInt("kbps", 500);
            c.txPin = o.optInt("txPin", 4);
            c.rxPin = o.optInt("rxPin", 6);
            c.rxTotal = o.optLong("rxTotal", 0);
            c.fps = o.optInt("fps", 0);
            c.uniq = o.optInt("uniq", 0);
            c.filter = o.optString("filter", "");
            JSONObject obd = o.optJSONObject("obd");
            if (obd != null) {
                c.obdRpm = obd.optInt("rpm", -1);
                c.obdKph = obd.optInt("kph", -1);
                c.obdCoolant = obd.optInt("coolant", -999);
                c.obdThrottle = obd.optInt("throttle", -1);
                c.obdLoad = obd.optInt("load", -1);
            }
            JSONArray arr = o.optJSONArray("ids");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject io = arr.optJSONObject(i);
                    if (io == null) continue;
                    CanIdEntry e = new CanIdEntry();
                    e.id = io.optString("id", "");
                    e.ext = io.optBoolean("ext", false);
                    e.dlc = io.optInt("dlc", 0);
                    e.data = io.optString("data", "");
                    e.count = io.optLong("cnt", 0);
                    e.dtMs = io.optInt("dt", 0);
                    c.ids.add(e);
                }
            }
            return c;
        }
    }

    public static final class WatchEntry {
        public String key = "";
        public String label = "";
    }

    public static final class WatchlistState {
        public boolean sentry = false;
        public String peer = "";
        public final List<WatchEntry> items = new ArrayList<>();

        public static WatchlistState fromJson(JSONObject o) {
            WatchlistState w = new WatchlistState();
            w.sentry = o.optBoolean("sentry", false);
            w.peer = o.optString("peer", "");
            JSONArray arr = o.optJSONArray("items");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject io = arr.optJSONObject(i);
                    if (io == null) continue;
                    WatchEntry e = new WatchEntry();
                    e.key = io.optString("key", "");
                    e.label = io.optString("label", "");
                    w.items.add(e);
                }
            }
            return w;
        }
    }

    public static final class AlertEvent {
        public String type = ""; // "auth_4of4", "watch_hit", "low_bat"
        public String title = "";
        public String detail = "";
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
