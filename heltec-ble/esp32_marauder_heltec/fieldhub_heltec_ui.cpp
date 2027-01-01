#include "configs.h"
#include "fieldhub_heltec_ui.h"
#include "fh_oled_carousel.h"
#include "fh_portal_sync.h"
#include "fh_wifi_bridge.h"
#include "fh_canbus.h"
#include "fh_watchlist.h"
#include "fh_flock_alarm.h"
#include "oui_db.h"
#include "net.h"
#include "WiFiScan.h"
#include "Buffer.h"
#include "settings.h"
#include "ReconMission.h"
#if defined(HAS_CSI_MOTION)
  #include "CsiMotionMonitor.h"
  extern CsiMotionMonitor csi_motion_obj;
#endif
#ifdef HAS_GPS
  #include "GpsInterface.h"
  extern GpsInterface gps_obj;
#endif
#ifdef HAS_BATTERY
  #include "BatteryInterface.h"
  extern BatteryInterface battery_obj;
#endif
#ifdef HAS_SD
  #include "SDInterface.h"
  extern SDInterface sd_obj;
#endif

#include <NimBLEDevice.h>
#include <Preferences.h>
#include <LittleFS.h>
#include <WiFi.h>

extern WiFiScan wifi_scan_obj;
extern Buffer buffer_obj;
extern Settings settings_obj;
extern ReconMission recon_obj;
extern LinkedList<AccessPoint>* access_points;
extern LinkedList<Station>* stations;
extern LinkedList<BleDevice>* ble_devices;
extern LinkedList<IPAddress>* ipList;
extern LinkedList<ProbeReqSsid>* probe_req_ssids;

static constexpr int FH_MACRO_SLOTS = 6;
static const char* FH_FW_VERSION = "v3.0.1";

CliIO cliIO;

static Preferences fhPrefs;

static String fhNote = "Ready";
static String fhActiveScanName = "";
static String fhFocusedTarget = "";
static bool fhBleInitialized = false;
static bool fhBleSuspended = false;
static uint32_t fhBtDefaultTimerSec = 0; // Default untimed -> seamless Wi-Fi bridge unless --dur <sec> given
static int32_t fhPendingBtDurSec = -1;
static uint32_t fhBtAutoStopAt = 0;
static uint32_t fhLastNetSeq = 0;
static volatile bool fhJustConnected = false;
static uint32_t fhConnectedAtMs = 0;
static uint8_t fhLastScanMode = WIFI_SCAN_OFF;

// Random 4-digit session pairing auth code (generated on every boot; anti-hijack lock)
static String fhAuthPin = "0000";
static String fhBootId = "0000";
static volatile bool fhSessionAuthed = false;
static volatile bool fhWifiAuthed = false;
static uint8_t fhAuthFailCount = 0;
static uint32_t fhAuthLockoutUntil = 0;
static uint32_t fhLastAuthReqMs = 0;
static uint32_t fhLastLockRejectMs = 0;

// v2.0.x monitors: 4/4 Auth capture, Foxhunt live RSSI, Low-battery safe flush
static uint32_t fhLastAuth4Count = 0;
static bool fhLastFoxActive = false;
static uint32_t fhLowBatSinceMs = 0;
static bool fhLowBatFlushed = false;
static bool fhLastWifiClient = false;
static uint32_t fhPendingTargetsAtMs = 0;

// Macro execution state
static String fhMacroQueue;
static uint32_t fhMacroNextAt = 0;

// Raw incoming line accumulators (wireless BLE/Wi-Fi gated by PIN; local USB CDC separate)
static String fhPartialLine;
static String fhUsbPartialLine;

// Active binary file download state over BLE DATA characteristic
static File fhDlFile;
static String fhDlPath;
static uint32_t fhDlSize = 0;
static uint32_t fhDlOffset = 0;
static uint32_t fhDlCrc = 0;
static bool fhDlActive = false;
static uint32_t fhDlLastChunkMs = 0;

static bool fhHasTransport() {
  return (cliIO.linked && !fhBleSuspended) || fhWifiBridgeClientConnected();
}

static bool fhHasAuthedTransport() {
  return (cliIO.linked && !fhBleSuspended && fhSessionAuthed) ||
         (fhWifiBridgeClientConnected() && fhWifiAuthed);
}

static uint32_t crc32Update(uint32_t crc, const uint8_t* p, size_t n) {
  crc = ~crc;
  while (n--) {
    crc ^= *p++;
    for (int k = 0; k < 8; k++) crc = (crc >> 1) ^ (0xEDB88320u & (0u - (crc & 1u)));
  }
  return ~crc;
}

static bool isInternalPath(const String& p) {
  if (p == "/settings.json") return true;
  if (p == "/oui_db.csv" || p == "/oui_db.csv.tmp") return true;
  if (p == "/protected_macs.txt" || p == "/protected_macs.txt.tmp") return true;
  if (p == "/watchlist.txt") return true;
  if (p == "/portals" || p.startsWith("/portals/")) return true;
  if (p == "/known_store" || p.startsWith("/known_store/")) return true;
  if (p == "/path_store" || p.startsWith("/path_store/")) return true;
  if (p == "/packet_hash_store" || p.startsWith("/packet_hash_store/")) return true;
  if (p == "/SCRIPTS" || p.startsWith("/SCRIPTS/")) return true;
  return false;
}

static String scanModeLabel(uint8_t mode) {
  if (mode == WIFI_SCAN_OFF) {
    if (fhCanIsActive()) return "can_" + String(fhCanKbps()) + "k";
    return "";
  }
  if (mode == WIFI_SCAN_EVIL_PORTAL) return "portal";
  if (fhActiveScanName.length()) return fhActiveScanName;
  return "mode_" + String(mode);
}

// ---------- BLE GATT Callbacks ----------
class FhCmdCb : public NimBLECharacteristicCallbacks {
  void onWrite(NimBLECharacteristic* c, NimBLEConnInfo&) override {
    std::string v = c->getValue();
    if (!v.empty()) cliIO.pushRawInput((const uint8_t*)v.data(), v.size());
  }
};

class FhServerCb : public NimBLEServerCallbacks {
  void onConnect(NimBLEServer*, NimBLEConnInfo&) override {
    cliIO.clearPendingBle();
    cliIO.linked = true;
    fhSessionAuthed = false; // Every new wireless connection must authenticate with the 4-digit PIN
    fhNote = "PIN required";
    fhJustConnected = true;
    fhConnectedAtMs = millis();
    fhLastAuthReqMs = 0;
  }
  void onDisconnect(NimBLEServer*, NimBLEConnInfo&, int) override {
    cliIO.linked = false;
    fhJustConnected = false;
    if (!fhBleSuspended) {
      fhSessionAuthed = false;
    }
    if (fhDlActive) {
      if (fhDlFile) fhDlFile.close();
      fhDlActive = false;
    }
    fhUploadAbort();
    if (!fhBleSuspended) {
      NimBLEDevice::startAdvertising();
    }
  }
};

static FhCmdCb fhCmdCb;
static FhServerCb fhServerCb;

static void startBleServer() {
  NimBLEDevice::init("FIELDHUB");
  NimBLEDevice::setMTU(247);
  NimBLEServer* server = NimBLEDevice::createServer();
  server->setCallbacks(&fhServerCb);

  NimBLEService* svc = server->createService(FH_SERVICE_UUID);
  NimBLECharacteristic* cmd = svc->createCharacteristic(
      FH_CMD_UUID, NIMBLE_PROPERTY::WRITE | NIMBLE_PROPERTY::WRITE_NR);
  cmd->setCallbacks(&fhCmdCb);

  cliIO.ctrlChar = svc->createCharacteristic(FH_CTRL_UUID, NIMBLE_PROPERTY::NOTIFY);
  cliIO.outChar  = svc->createCharacteristic(FH_CONSOLE_UUID, NIMBLE_PROPERTY::NOTIFY);
  cliIO.dataChar = svc->createCharacteristic(FH_DATA_UUID, NIMBLE_PROPERTY::NOTIFY);

  svc->start();
  NimBLEAdvertising* adv = NimBLEDevice::getAdvertising();
  adv->addServiceUUID(FH_SERVICE_UUID);
  adv->setName("FIELDHUB");
  NimBLEDevice::startAdvertising();
  cliIO.suspended = false;
}

// ---------- Concurrent BLE Scan Timer (zero disconnect, keeps Android GATT server alive) ----------
void fieldhubStartBtScanTimer(const char* reason) {
  uint32_t effDur = (fhPendingBtDurSec >= 0) ? (uint32_t)fhPendingBtDurSec : fhBtDefaultTimerSec;
  fhPendingBtDurSec = -1;

  if (effDur > 0) {
    fhBtAutoStopAt = millis() + effDur * 1000UL;
    cliIO.println("[FIELDHUB] Live BLE scan (" + String(reason ? reason : "bt") +
                  ") — auto-stop in " + String(effDur) + "s (BLE link stays connected)");
    fhCarouselShowToast("BLE Scan " + String(effDur) + "s", 1600);
    fhNote = "BLE " + String(effDur) + "s live";
  } else {
    fhBtAutoStopAt = 0;
    cliIO.println("[FIELDHUB] Live BLE scan (" + String(reason ? reason : "bt") +
                  ") — untimed until STOP (BLE link stays connected)");
    fhCarouselShowToast("BLE Scan Live", 1600);
    fhNote = "BLE scan live";
  }
}

// ---------- Exclusive BLE Suspend (only for advertising/central ops like FindMy chime) ----------
void fieldhubBleSuspendForBt(const char* reason) {
  if (!fhBleInitialized || fhBleSuspended) return;

  uint32_t effDur = (fhPendingBtDurSec >= 0) ? (uint32_t)fhPendingBtDurSec : fhBtDefaultTimerSec;
  fhPendingBtDurSec = -1;

  // Bounded countdown (15..60s, default 30s) so phone BLE always auto-resumes without SoftAP DRAM overhead
  uint32_t cdSec = (effDur > 0 && effDur <= 60) ? effDur : 30;
  cliIO.println("[FIELDHUB] Pausing phone BLE for exclusive " + String(reason ? reason : "BT op") +
                " (" + String(cdSec) + "s; or hold PRG 5s)");
  String ev = String("@FH:EVENT:{\"type\":\"bt_pause\",\"mode\":\"countdown\",\"reason\":") +
              jsonStr(reason ? String(reason) : String("bt")) +
              ",\"timeout\":" + String(cdSec) + "}";
  cliIO.sendCtrlLine(ev);
  fhCarouselShowToast("BT Op " + String(cdSec) + "s", 1800);

  uint32_t flushDeadline = millis() + 500;
  while (cliIO.linked && cliIO.pendingCtrlBytes() > 0 && (int32_t)(flushDeadline - millis()) > 0) {
    cliIO.flush();
    delay(15);
  }
  delay(40);

  if (fhDlActive) {
    if (fhDlFile) fhDlFile.close();
    fhDlActive = false;
  }

  fhBleSuspended = true;
  cliIO.suspended = true;
  cliIO.linked = false;
  cliIO.outChar = nullptr;
  cliIO.ctrlChar = nullptr;
  cliIO.dataChar = nullptr;

  // Explicitly disconnect any connected BLE peer BEFORE NimBLEDevice::deinit to avoid ESP-IDF 4.4 host panic
  NimBLEServer* srv = NimBLEDevice::getServer();
  if (srv && srv->getConnectedCount() > 0) {
    std::vector<uint16_t> peers = srv->getPeerDevices();
    for (uint16_t connId : peers) {
      srv->disconnect(connId);
    }
    uint32_t discWait = millis() + 250;
    while (srv->getConnectedCount() > 0 && (int32_t)(discWait - millis()) > 0) {
      delay(15);
    }
  }
  NimBLEDevice::stopAdvertising();
  delay(30);

  NimBLEDevice::deinit(true);
  delay(80);

  fhWifiAuthed = false;
  fhBtAutoStopAt = millis() + cdSec * 1000UL;
  fhNote = "BT op " + String(cdSec) + "s";
}

void fieldhubBleResumeAfterBt() {
  if (!fhBleInitialized || !fhBleSuspended) return;
  fhBtAutoStopAt = 0;

  if (fhWifiBridgeActive()) {
    if (fhWifiBridgeClientConnected()) {
      String bye = "@FH:EVENT:{\"type\":\"wifi_bridge_end\"}\n";
      fhWifiBridgeWrite((const uint8_t*)bye.c_str(), bye.length());
      delay(80);
    }
    fhWifiBridgeStop();
    fhLastWifiClient = false;
    fhWifiAuthed = false;
  }

  fhBleSuspended = false;
  delay(60);
  startBleServer();
  fhNote = "BLE resumed";
  fhCarouselShowToast("BLE Link Resumed", 1800);
  cliIO.println(F("[FIELDHUB] Phone BLE link resumed and advertising."));
}

bool fieldhubIsBleSuspended() { return fhBleSuspended; }
bool fieldhubHasActiveTransfer() { return fhDlActive || fhUploadActive(); }

// ---------- Telemetry & File Listing Helpers ----------
static void emitStatusJson(bool forceEmit = false) {
  if (!forceEmit && !fhHasTransport()) return;

  bool gpsFix = false;
  int gpsSats = 0;
  String gpsLat = "0", gpsLon = "0", gpsDt = "";
  float gpsAlt = 0.0f, gpsAcc = 0.0f;
  bool gpsPresent = false;
  #ifdef HAS_GPS
    gpsPresent = gps_obj.getGpsModuleStatus();
    gpsFix = gps_obj.getFixStatus();
    gpsSats = gps_obj.getNumSats();
    if (gpsFix) {
      gpsLat = gps_obj.getLat();
      gpsLon = gps_obj.getLon();
      gpsAlt = gps_obj.getAlt();
      gpsAcc = gps_obj.getAccuracy();
    }
    gpsDt = gps_obj.getDatetime();
  #endif

  int batPct = -1, batMv = -1;
  #ifdef HAS_BATTERY
    batPct = battery_obj.battery_level;
    batMv = battery_obj.getBatteryMillivolts();
  #endif

  uint32_t fsTotal = 0, fsUsed = 0;
  #ifdef HAS_FLASH_SD
    fsTotal = (uint32_t)LittleFS.totalBytes();
    fsUsed  = (uint32_t)LittleFS.usedBytes();
  #endif

  uint32_t btRem = 0;
  if (fhBtAutoStopAt != 0 && (int32_t)(fhBtAutoStopAt - millis()) > 0) {
    btRem = (fhBtAutoStopAt - millis()) / 1000UL;
  }

  int chHist[13] = {0};
  int apCnt = access_points ? access_points->size() : 0;
  if (access_points) {
    for (int i = 0; i < apCnt; i++) {
      uint8_t ch = access_points->get(i).channel;
      if (ch >= 1 && ch <= 13) chHist[ch - 1]++;
    }
  }
  int staCnt = stations ? stations->size() : 0;
  int bleCnt = ble_devices ? ble_devices->size() : 0;
  int ipCnt  = ipList ? ipList->size() : 0;
  int prbCnt = probe_req_ssids ? probe_req_ssids->size() : 0;
  uint32_t auth4 = wifi_scan_obj.getCompleteEapol();

  String j = "@FH:STATUS:{";
  j += "\"hw\":" + jsonStr(HARDWARE_NAME);
  j += ",\"fw\":" + jsonStr(FH_FW_VERSION);
  j += ",\"ver\":" + jsonStr(MARAUDER_VERSION);
  j += ",\"scanMode\":" + String(wifi_scan_obj.currentScanMode);
  j += ",\"scan\":" + jsonStr(scanModeLabel(wifi_scan_obj.currentScanMode));
  j += ",\"btPaused\":" + String(fhBleSuspended ? "true" : "false");
  j += ",\"wifiBridge\":" + String(fhWifiBridgeActive() ? "true" : "false");
  j += ",\"wifiSsid\":" + jsonStr(fhWifiBridgeSsid());
  j += ",\"btTimer\":" + String(fhBtDefaultTimerSec);
  j += ",\"btRem\":" + String(btRem);
  j += ",\"stealth\":" + String(fhCarouselIsStealth() ? "true" : "false");
  j += ",\"canActive\":" + String(fhCanIsActive() ? "true" : "false");
  j += ",\"canKbps\":" + String(fhCanKbps());
  j += ",\"watchCount\":" + String((unsigned)fhWatchCount());
  j += ",\"sentryOn\":" + String(fhSentryEnabled() ? "true" : "false");
  j += ",\"sentryPeer\":" + jsonStr(fhSentryPeer());
  j += ",\"flockActive\":" + String(fhFlockIsActive() ? "true" : "false");
  j += ",\"flockMuted\":" + String(fhFlockIsMuted() ? "true" : "false");
  j += ",\"flockHold\":" + String((unsigned long)fhFlockHoldSec());
  j += ",\"focus\":" + jsonStr(fhFocusedTarget);
  j += ",\"batPct\":" + String(batPct);
  j += ",\"batMv\":" + String(batMv);
  j += ",\"gpsOk\":" + String(gpsPresent ? "true" : "false");
  j += ",\"gpsFix\":" + String(gpsFix ? "true" : "false");
  j += ",\"gpsSats\":" + String(gpsSats);
  j += ",\"lat\":" + jsonStr(gpsLat);
  j += ",\"lon\":" + jsonStr(gpsLon);
  j += ",\"alt\":" + String(gpsAlt, 1);
  j += ",\"acc\":" + String(gpsAcc, 1);
  j += ",\"gpsDt\":" + jsonStr(gpsDt);
  j += ",\"heap\":" + String(ESP.getFreeHeap());
  j += ",\"psram\":" + String(ESP.getFreePsram());
  j += ",\"fsUsed\":" + String(fsUsed);
  j += ",\"fsTotal\":" + String(fsTotal);
  j += ",\"uptime\":" + String(millis() / 1000UL);
  j += ",\"wifiIp\":" + jsonStr(WiFi.status() == WL_CONNECTED ? WiFi.localIP().toString() : String(""));
  j += ",\"rns\":" + jsonStr(netSummary());
  j += ",\"note\":" + jsonStr(fhNote);
  j += ",\"counts\":{\"ap\":" + String(apCnt) +
       ",\"sta\":" + String(staCnt) +
       ",\"ble\":" + String(bleCnt) +
       ",\"ip\":" + String(ipCnt) +
       ",\"probe\":" + String(prbCnt) +
       ",\"bcn\":" + String(wifi_scan_obj.beacon_frames) +
       ",\"mgmt\":" + String(wifi_scan_obj.mgmt_frames) +
       ",\"data\":" + String(wifi_scan_obj.data_frames) +
       ",\"eapol\":" + String(wifi_scan_obj.eapol_frames) +
       ",\"auth4\":" + String(auth4) +
       ",\"flock\":" + String(wifi_scan_obj.flock_devices) +
       ",\"rid\":" + String((unsigned)wifi_scan_obj.remoteIdCount()) +
       ",\"canIds\":" + String(fhCanUniqueCount()) +
       ",\"canFps\":" + String(fhCanFps()) + "}";
  j += ",\"chHist\":[";
  for (int c = 0; c < 13; c++) j += String(c ? "," : "") + String(chHist[c]);
  j += "]}";
  cliIO.sendCtrlLine(j);
}

static void emitNetJson() {
  cliIO.sendCtrlLine("@FH:NET:" + netJson());
}

static void collectFilesJson(const String& dirPath, String& out, bool& first, int depth) {
  if (depth > 3) return;
  File dir = LittleFS.open(dirPath);
  if (!dir || !dir.isDirectory()) { if (dir) dir.close(); return; }
  File entry = dir.openNextFile();
  while (entry) {
    String p = entry.path();
    if (!p.startsWith("/")) p = "/" + p;
    bool isDir = entry.isDirectory();
    size_t sz = entry.size();
    entry.close();

    if (!isInternalPath(p)) {
      if (isDir) {
        collectFilesJson(p, out, first, depth + 1);
      } else {
        if (out.length() < 3400) {
          out += String(first ? "" : ",") + "{\"path\":" + jsonStr(p) + ",\"size\":" + String((unsigned long)sz) + "}";
          first = false;
        }
      }
    }
    entry = dir.openNextFile();
  }
  dir.close();
}

static void emitFilesJson() {
  String out = "@FH:FILES:[";
  bool first = true;
  collectFilesJson("/", out, first, 0);
  out += "]";
  cliIO.sendCtrlLine(out);
}

// ---------- Macros (6 NVS slots) ----------
static String macroName(int i) { return fhPrefs.getString(("n" + String(i)).c_str(), ""); }
static String macroCmds(int i) { return fhPrefs.getString(("c" + String(i)).c_str(), ""); }

static void emitMacrosJson() {
  String out = "@FH:MACROS:[";
  for (int i = 0; i < FH_MACRO_SLOTS; i++) {
    out += String(i ? "," : "") + "{\"i\":" + String(i) +
           ",\"name\":" + jsonStr(macroName(i)) +
           ",\"cmds\":" + jsonStr(macroCmds(i)) + "}";
  }
  out += "]";
  cliIO.sendCtrlLine(out);
}

static bool startMacroSlot(int i) {
  if (i < 0 || i >= FH_MACRO_SLOTS) return false;
  String cmds = macroCmds(i);
  cmds.trim();
  if (!cmds.length()) {
    fhNote = "Macro " + String(i + 1) + " empty";
    return false;
  }
  fhMacroQueue = cmds + "\n";
  fhMacroNextAt = millis();
  String n = macroName(i);
  fhNote = "Run " + (n.length() ? n : ("M" + String(i + 1)));
  return true;
}

// ---------- Capture File Binary Download over DATA Char ----------
static void abortDownload() {
  if (fhDlFile) fhDlFile.close();
  fhDlActive = false;
}

static void startDownload(const String& rawPath) {
  abortDownload();
  String path = rawPath;
  path.trim();
  if (!path.startsWith("/")) path = "/" + path;
  if (isInternalPath(path) || !LittleFS.exists(path)) {
    cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"dl\",\"msg\":\"File not found\"}");
    return;
  }
  fhDlFile = LittleFS.open(path, FILE_READ);
  if (!fhDlFile || fhDlFile.isDirectory()) {
    if (fhDlFile) fhDlFile.close();
    cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"dl\",\"msg\":\"Cannot open file\"}");
    return;
  }
  fhDlPath = path;
  fhDlSize = fhDlFile.size();
  fhDlOffset = 0;
  fhDlCrc = 0;
  fhDlActive = true;
  fhDlLastChunkMs = 0;
  cliIO.sendCtrlLine("@FH:DL_META:{\"path\":" + jsonStr(fhDlPath) + ",\"size\":" + String(fhDlSize) + "}");
}

static void serviceDownload() {
  if (!fhDlActive) return;
  if (!cliIO.linked || fhBleSuspended || !cliIO.dataChar) {
    abortDownload();
    return;
  }
  uint32_t now = millis();
  if (now - fhDlLastChunkMs < 15) return;
  fhDlLastChunkMs = now;

  // Frame: [uint32_t offset LE][up to 200 payload bytes]
  uint8_t pkt[4 + 200];
  size_t n = fhDlFile.read(pkt + 4, 200);
  if (n > 0) {
    pkt[0] = (uint8_t)(fhDlOffset & 0xFF);
    pkt[1] = (uint8_t)((fhDlOffset >> 8) & 0xFF);
    pkt[2] = (uint8_t)((fhDlOffset >> 16) & 0xFF);
    pkt[3] = (uint8_t)((fhDlOffset >> 24) & 0xFF);
    fhDlCrc = crc32Update(fhDlCrc, pkt + 4, n);
    fhDlOffset += n;
    cliIO.dataChar->setValue(pkt, 4 + n);
    cliIO.dataChar->notify();
  } else {
    char crcHex[16];
    snprintf(crcHex, sizeof(crcHex), "%08x", (unsigned)fhDlCrc);
    String done = "@FH:DL_DONE:{\"path\":" + jsonStr(fhDlPath) +
                  ",\"size\":" + String(fhDlOffset) +
                  ",\"crc32\":" + jsonStr(String(crcHex)) + "}";
    abortDownload();
    cliIO.sendCtrlLine(done);
  }
}

// ---------- Control & Command Routing ----------
static void dispatchToMarauder(String line) {
  line.trim();
  if (!line.length()) return;

  // Extract optional "--dur <sec>" per-command BT timer (0 = untimed Wi-Fi bridge, 1..60 = countdown, >60 = Wi-Fi bridge)
  // without colliding with Marauder's own "-t <type|index>" flags (e.g. "sniffbt -t flock --dur 60").
  String low = line;
  low.toLowerCase();
  int durIdx = low.indexOf(" --dur ");
  if (durIdx > 0) {
    String tail = line.substring(durIdx + 7);
    tail.trim();
    int sp = tail.indexOf(' ');
    String secStr = sp > 0 ? tail.substring(0, sp) : tail;
    long sec = secStr.toInt();
    if (sec >= 0 && sec <= 3600) {
      fhPendingBtDurSec = (int32_t)sec;
      String cleaned = line.substring(0, durIdx);
      if (sp > 0) cleaned += tail.substring(sp);
      line = cleaned;
      line.trim();
    }
  }

  String verb = line;
  int sp = verb.indexOf(' ');
  if (sp > 0) verb = verb.substring(0, sp);
  verb.toLowerCase();
  if (verb == "stopscan" || verb == "reboot") {
    fhActiveScanName = "";
    fhBtAutoStopAt = 0;
  } else if (verb.startsWith("scan") || verb.startsWith("sniff") || verb == "wardrive" ||
             verb == "remoteid" || verb == "gpstracker" || verb == "packetcount" ||
             verb == "evilportal" || verb == "karma" || verb == "attack" || verb == "recon" ||
             verb == "csimotion" || verb == "foxhunt" || verb == "mactrack" ||
             verb == "pingscan" || verb == "portscan" || verb == "arpscan" ||
             verb == "blespam" || verb == "spoofat" || verb == "findmy") {
    fhActiveScanName = verb;
  }
  fhNote = line.substring(0, 18);
  cliIO.enqueueMarauderLine(line);
}

static void handleControlCommand(const String& raw) {
  String cmd = raw;
  cmd.trim();
  if (cmd.startsWith("@fh ") || cmd.startsWith("@FH ")) cmd = cmd.substring(4);
  else if (cmd.startsWith("fh ") || cmd.startsWith("FH ")) cmd = cmd.substring(3);
  cmd.trim();
  if (!cmd.length()) return;

  int sp = cmd.indexOf(' ');
  String verb = (sp < 0) ? cmd : cmd.substring(0, sp);
  String args = (sp < 0) ? String("") : cmd.substring(sp + 1);
  verb.toLowerCase();
  args.trim();

  if (verb == "ping") {
    cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"ping\"}");
  } else if (verb == "auth") {
    uint32_t now = millis();
    if (fhAuthLockoutUntil != 0 && (int32_t)(fhAuthLockoutUntil - now) > 0) {
      uint32_t waitSec = (fhAuthLockoutUntil - now + 999UL) / 1000UL;
      cliIO.sendCtrlLine("@FH:AUTH_ERR:{\"msg\":\"Too many tries — wait " + String(waitSec) + "s\",\"wait\":" + String(waitSec) + "}");
      return;
    }
    String guess = args;
    guess.trim();
    if (guess == fhAuthPin) {
      fhSessionAuthed = true;
      if (fhWifiBridgeClientConnected()) fhWifiAuthed = true;
      fhAuthFailCount = 0;
      fhAuthLockoutUntil = 0;
      fhNote = "Unlocked";
      fhCarouselShowToast("APK Unlocked", 1600);
      fhCarouselForceRedraw();
      cliIO.sendCtrlLine("@FH:AUTH_OK:{\"fw\":" + jsonStr(FH_FW_VERSION) +
                         ",\"boot\":" + jsonStr(fhBootId) + ",\"pinOk\":true}");
      cliIO.println(F("[FIELDHUB] Wireless session authenticated via 4-digit PIN"));
    } else {
      fhAuthFailCount++;
      if (fhAuthFailCount >= 4) {
        fhAuthFailCount = 0;
        fhAuthLockoutUntil = now + 10000UL;
        fhCarouselShowToast("PIN Lockout 10s", 2200);
        cliIO.sendCtrlLine("@FH:AUTH_ERR:{\"msg\":\"Wrong PIN — locked 10s\",\"wait\":10}");
      } else {
        uint8_t left = 4 - fhAuthFailCount;
        fhCarouselShowToast("Bad PIN!", 1500);
        cliIO.sendCtrlLine("@FH:AUTH_ERR:{\"msg\":\"Wrong PIN (" + String(left) + " tries left)\",\"left\":" + String(left) + "}");
      }
    }
  } else if (verb == "status") {
    emitStatusJson(true);
  } else if (verb == "net") {
    emitNetJson();
  } else if (verb == "announce") {
    String err = netAnnounce();
    if (err.length()) cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"announce\",\"msg\":" + jsonStr(err) + "}");
    else {
      fhNote = "RNS announce";
      fhCarouselShowToast("RNS Announce");
      fhCarouselEmitUi("app");
      cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"announce\",\"msg\":\"Announcing\"}");
      cliIO.println(F("[RNS] Announce queued"));
    }
  } else if (verb == "send") {
    int sp2 = args.indexOf(' ');
    if (sp2 <= 0) {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"send\",\"msg\":\"Usage: fh send <32hex> <text>\"}");
      return;
    }
    String hex = args.substring(0, sp2);
    String text = args.substring(sp2 + 1);
    text.trim();
    String err = netSend(hex, text);
    if (err.length()) cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"send\",\"msg\":" + jsonStr(err) + "}");
    else {
      fhCarouselShowToast("RNS Msg Queued");
      cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"send\",\"msg\":\"Queued\"}");
      emitNetJson();
    }
  } else if (verb == "radio") {
    // fh radio <on:0|1> <freq> <bw> <sf> <cr> <power> [udp:0|1]
    int on = 0, sf = 8, cr = 5, pwr = 2, udp = 1;
    float freq = 915.0f, bw = 125.0f;
    int got = sscanf(args.c_str(), "%d %f %f %d %d %d %d", &on, &freq, &bw, &sf, &cr, &pwr, &udp);
    if (got < 6) {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"radio\",\"msg\":\"Usage: fh radio <0|1> <freq> <bw> <sf> <cr> <pwr> [udp]\"}");
      return;
    }
    RadioCfg c = {on != 0, freq, bw, sf, cr, pwr, got >= 7 ? (udp != 0) : netConfig().wifiUdp};
    String err = netSaveConfig(c);
    if (err.length()) {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"radio\",\"msg\":" + jsonStr(err) + "}");
      return;
    }
    fhCarouselShowToast(on ? "LoRa TX Saved" : "LoRa OFF Saved");
    cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"radio\",\"msg\":\"Saved, restarting\"}");
    cliIO.println(F("[RNS] Radio settings saved; restarting Heltec..."));
    for (int i = 0; i < 6; i++) { cliIO.flush(); delay(25); }
    delay(200);
    ESP.restart();
  } else if (verb == "ui") {
    // fh ui sync | nav <catId> [subIdx] | step <-1|1> | select | back | toast <msg> | wd <0|1>
    int sp2 = args.indexOf(' ');
    String sub = (sp2 < 0) ? args : args.substring(0, sp2);
    String rest = (sp2 < 0) ? String("") : args.substring(sp2 + 1);
    sub.toLowerCase();
    rest.trim();
    if (sub == "sync") {
      fhCarouselEmitUi("board");
    } else if (sub == "nav") {
      int sp3 = rest.indexOf(' ');
      String catId = (sp3 < 0) ? rest : rest.substring(0, sp3);
      int subIdx = (sp3 < 0) ? -1 : rest.substring(sp3 + 1).toInt();
      if (!fhCarouselNavById(catId, subIdx, "app")) {
        cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"ui\",\"msg\":\"Unknown category\"}");
      }
    } else if (sub == "step") {
      int d = rest.length() ? rest.toInt() : 1;
      fhCarouselStep(d >= 0 ? 1 : -1, "app");
    } else if (sub == "select") {
      fhCarouselSelect("app");
    } else if (sub == "back") {
      fhCarouselBack("app");
    } else if (sub == "toast") {
      if (rest.length()) {
        fhCarouselShowToast(rest.substring(0, 21), 1900);
        fhCarouselEmitUi("app");
      }
    } else if (sub == "wd") {
      fhCarouselSetPhoneWdState(rest.toInt() != 0);
    } else {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"ui\",\"msg\":\"Unknown ui subcommand\"}");
    }
  } else if (verb == "portals") {
    fhPortalEmitJson();
  } else if (verb == "portal_sel") {
    String err;
    if (fhPortalSelectFile(args, err)) {
      fhCarouselShowToast("HTML: " + fhPortalGetActiveFile().substring(0, 13));
      fhPortalEmitJson();
      fhCarouselEmitUi("app");
      cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"portal_sel\",\"file\":" + jsonStr(fhPortalGetActiveFile()) + "}");
    } else {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"portal_sel\",\"msg\":" + jsonStr(err) + "}");
    }
  } else if (verb == "portal_ap") {
    String err;
    if (fhPortalSetApName(args, err)) {
      fhCarouselShowToast("AP: " + fhPortalGetApName().substring(0, 15));
      fhPortalEmitJson();
      fhCarouselEmitUi("app");
      cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"portal_ap\",\"ap\":" + jsonStr(fhPortalGetApName()) + "}");
    } else {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"portal_ap\",\"msg\":" + jsonStr(err) + "}");
    }
  } else if (verb == "portal_start") {
    String err;
    if (fhPortalStart(args, err)) {
      fhActiveScanName = "portal";
      fhNote = "Portal active";
      fhCarouselShowToast("Portal: " + fhPortalGetApName().substring(0, 11));
      fhPortalEmitJson();
      fhCarouselEmitUi("app");
      emitStatusJson();
      cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"portal_start\",\"ap\":" + jsonStr(fhPortalGetApName()) +
                         ",\"file\":" + jsonStr(fhPortalGetActiveFile()) + "}");
    } else {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"portal_start\",\"msg\":" + jsonStr(err) + "}");
    }
  } else if (verb == "portal_stop") {
    fhPortalStop();
    fhActiveScanName = "";
    fhNote = "Portal stopped";
    fhCarouselShowToast("Portal Stopped");
    fhPortalEmitJson();
    fhCarouselEmitUi("app");
    emitStatusJson();
    cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"portal_stop\"}");
  } else if (verb == "portal_rm") {
    String err;
    if (fhPortalDeleteFile(args, err)) {
      fhCarouselShowToast("Removed HTML");
      fhPortalEmitJson();
      fhCarouselEmitUi("app");
      cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"portal_rm\"}");
    } else {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"portal_rm\",\"msg\":" + jsonStr(err) + "}");
    }
  } else if (verb == "targets") {
    fhCarouselEmitTargets();
  } else if (verb == "oui") {
    String norm = ouiNormalize(args);
    if (!norm.length()) {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"oui\",\"msg\":\"Invalid MAC or OUI\"}");
    } else {
      MacIdentity id = ouiLookupStr(norm);
      fhCarouselShowToast(id.vendor.substring(0, 18));
      String res = "@FH:OUI:{\"mac\":" + jsonStr(norm) +
                   ",\"vendor\":" + jsonStr(id.vendor) +
                   ",\"model\":" + jsonStr(id.model) +
                   ",\"cat\":" + jsonStr(id.category) +
                   ",\"prot\":" + String(id.isProtected ? "true" : "false") +
                   ",\"rand\":" + String(id.isRandomized ? "true" : "false") + "}";
      cliIO.sendCtrlLine(res);
    }
  } else if (verb == "oui_add") {
    // fh oui_add <macOrOui>|<vendor>|<model>|<cat>
    int p1 = args.indexOf('|');
    int p2 = (p1 >= 0) ? args.indexOf('|', p1 + 1) : -1;
    int p3 = (p2 >= 0) ? args.indexOf('|', p2 + 1) : -1;
    if (p1 <= 0) {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"oui_add\",\"msg\":\"Usage: fh oui_add MAC|Vendor|Model|Cat\"}");
      return;
    }
    String key = args.substring(0, p1);
    String vendor = (p2 < 0) ? args.substring(p1 + 1) : args.substring(p1 + 1, p2);
    String model = (p2 < 0) ? String("") : ((p3 < 0) ? args.substring(p2 + 1) : args.substring(p2 + 1, p3));
    String cat = (p3 < 0) ? String("Custom") : args.substring(p3 + 1);
    if (ouiSaveCustomEntry(key, vendor, model, cat)) {
      fhCarouselShowToast("OUI Saved");
      fhCarouselEmitTargets();
      cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"oui_add\",\"key\":" + jsonStr(ouiNormalize(key)) + "}");
    } else {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"oui_add\",\"msg\":\"Invalid MAC/OUI or flash error\"}");
    }
  } else if (verb == "protect") {
    // fh protect <mac> <0|1> [label]
    int sp2 = args.indexOf(' ');
    if (sp2 <= 0) {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"protect\",\"msg\":\"Usage: fh protect <MAC> <0|1> [label]\"}");
      return;
    }
    String mac = args.substring(0, sp2);
    String rest = args.substring(sp2 + 1);
    rest.trim();
    int sp3 = rest.indexOf(' ');
    int flag = (sp3 < 0) ? rest.toInt() : rest.substring(0, sp3).toInt();
    String label = (sp3 < 0) ? String("") : rest.substring(sp3 + 1);
    label.trim();
    if (ouiSetProtected(mac, flag != 0, label)) {
      fhCarouselShowToast(flag ? "IoT Protected ON" : "IoT Protect OFF");
      fhCarouselEmitTargets();
      fhCarouselEmitUi("app");
      cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"protect\",\"mac\":" + jsonStr(ouiNormalize(mac)) +
                         ",\"prot\":" + String(flag ? "true" : "false") + "}");
    } else {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"protect\",\"msg\":\"Invalid MAC\"}");
    }
  } else if (verb == "put_begin") {
    String err;
    if (fhUploadBegin(args, err)) {
      cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"put_begin\",\"path\":" + jsonStr(args) + "}");
    } else {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"put_begin\",\"msg\":" + jsonStr(err) + "}");
    }
  } else if (verb == "put_data") {
    String err;
    if (!fhUploadData(args, err)) {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"put_data\",\"msg\":" + jsonStr(err) + "}");
    }
  } else if (verb == "put_end") {
    String saved, err;
    size_t sz = 0;
    if (fhUploadEnd(saved, sz, err)) {
      fhCarouselShowToast("Saved " + saved.substring(saved.lastIndexOf('/') + 1, min((int)saved.length(), saved.lastIndexOf('/') + 15)));
      if (saved == "/oui_db.csv" || saved == "/protected_macs.txt") {
        fhCarouselEmitTargets();
      }
      fhCarouselEmitUi("app");
      cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"put_end\",\"path\":" + jsonStr(saved) +
                         ",\"size\":" + String((unsigned long)sz) + "}");
    } else {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"put_end\",\"msg\":" + jsonStr(err) + "}");
    }
  } else if (verb == "put_abort") {
    fhUploadAbort();
    cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"put_abort\"}");
  } else if (verb == "files") {
    emitFilesJson();
  } else if (verb == "dl") {
    startDownload(args);
  } else if (verb == "dl_cancel") {
    abortDownload();
    cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"dl_cancel\"}");
  } else if (verb == "rm") {
    String path = args;
    if (!path.startsWith("/")) path = "/" + path;
    if (isInternalPath(path)) {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"rm\",\"msg\":\"Refusing to delete system file\"}");
      return;
    }
    bool ok = LittleFS.remove(path);
    if (ok) {
      cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"rm\",\"path\":" + jsonStr(path) + "}");
      emitFilesJson();
    } else {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"rm\",\"msg\":\"Delete failed\"}");
    }
  } else if (verb == "macros") {
    emitMacrosJson();
  } else if (verb == "macro_set") {
    // fh macro_set <0-5> <name>|<cmds using \n>
    int sp2 = args.indexOf(' ');
    if (sp2 <= 0) {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"macro_set\",\"msg\":\"Bad syntax\"}");
      return;
    }
    int slot = args.substring(0, sp2).toInt();
    String rest = args.substring(sp2 + 1);
    int bar = rest.indexOf('|');
    if (slot < 0 || slot >= FH_MACRO_SLOTS || bar < 0) {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"macro_set\",\"msg\":\"Invalid slot or separator\"}");
      return;
    }
    String name = rest.substring(0, bar); name.trim();
    String cmds = rest.substring(bar + 1);
    cmds.replace("\\n", "\n");
    if (name.length() > 20 || cmds.length() > 500) {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"macro_set\",\"msg\":\"Too long\"}");
      return;
    }
    fhPrefs.putString(("n" + String(slot)).c_str(), name);
    fhPrefs.putString(("c" + String(slot)).c_str(), cmds);
    fhCarouselShowToast("Macro " + String(slot + 1) + " Saved");
    cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"macro_set\",\"slot\":" + String(slot) + "}");
    emitMacrosJson();
  } else if (verb == "macro_run") {
    int slot = args.toInt();
    if (startMacroSlot(slot)) {
      fhCarouselShowToast("Run Macro " + String(slot + 1));
      cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"macro_run\",\"slot\":" + String(slot) + "}");
    } else {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"macro_run\",\"msg\":\"Macro slot empty\"}");
    }
  } else if (verb == "bt_timer") {
    long sec = args.toInt();
    if (sec < 0 || sec > 3600) {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"bt_timer\",\"msg\":\"Range 0-3600 seconds\"}");
      return;
    }
    fhBtDefaultTimerSec = (uint32_t)sec;
    fhPrefs.putUInt("bt_timer", fhBtDefaultTimerSec);
    fhCarouselShowToast(fhBtDefaultTimerSec == 0 ? String("BT: Live Untimed") : ("BT Timer " + String(fhBtDefaultTimerSec) + "s"));
    cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"bt_timer\",\"sec\":" + String(fhBtDefaultTimerSec) + "}");
    emitStatusJson();
  } else if (verb == "wifi_join") {
    int bar = args.indexOf('|');
    String ssid = (bar < 0) ? args : args.substring(0, bar);
    String pass = (bar < 0) ? String("") : args.substring(bar + 1);
    ssid.trim();
    if (!ssid.length() || ssid.length() > 32) {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"wifi_join\",\"msg\":\"Invalid SSID\"}");
      return;
    }
    fhPortalStop();
    wifi_scan_obj.StartScan(WIFI_SCAN_OFF);
    WiFi.mode(WIFI_STA);
    WiFi.begin(ssid.c_str(), pass.c_str());
    fhNote = "WiFi joining";
    fhCarouselShowToast("Joining WiFi...");
    cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"wifi_join\",\"ssid\":" + jsonStr(ssid) + "}");
  } else if (verb == "wifi_off") {
    fhPortalStop();
    WiFi.disconnect(true);
    WiFi.mode(WIFI_OFF);
    fhNote = "WiFi off";
    fhCarouselShowToast("WiFi Off");
    cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"wifi_off\"}");
  } else if (verb == "results") {
    fhCarouselEmitScanResults();
  } else if (verb == "focus") {
    // fh focus <ap|sta|ble|ip|clear> [index|mac|ip]
    int sp2 = args.indexOf(' ');
    String kind = (sp2 < 0) ? args : args.substring(0, sp2);
    String val = (sp2 < 0) ? String("") : args.substring(sp2 + 1);
    kind.toLowerCase(); kind.trim(); val.trim();
    if (kind == "clear" || kind == "none" || !kind.length()) {
      fhFocusedTarget = "";
      fhCarouselShowToast("Focus Cleared");
      cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"focus\",\"target\":\"\"}");
      fhCarouselEmitScanResults();
    } else if (kind == "ap" && access_points) {
      int idx = val.toInt();
      if (idx >= 0 && idx < access_points->size()) {
        for (int i = 0; i < access_points->size(); i++) {
          AccessPoint ap = access_points->get(i);
          ap.selected = (i == idx);
          access_points->set(i, ap);
        }
        AccessPoint sel = access_points->get(idx);
        char mb[18];
        snprintf(mb, sizeof(mb), "%02X:%02X:%02X:%02X:%02X:%02X",
                 sel.bssid[0], sel.bssid[1], sel.bssid[2], sel.bssid[3], sel.bssid[4], sel.bssid[5]);
        fhFocusedTarget = sel.essid.length() ? sel.essid : String(mb);
        fhCarouselShowToast("Focus: " + fhFocusedTarget.substring(0, 14));
        cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"focus\",\"kind\":\"ap\",\"index\":" + String(idx) +
                           ",\"target\":" + jsonStr(fhFocusedTarget) + ",\"mac\":" + jsonStr(String(mb)) + "}");
        fhCarouselEmitScanResults();
        fhCarouselEmitTargets();
      } else {
        cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"focus\",\"msg\":\"Invalid AP index\"}");
      }
    } else if (kind == "sta" && stations) {
      int idx = val.toInt();
      if (idx >= 0 && idx < stations->size()) {
        for (int i = 0; i < stations->size(); i++) {
          Station st = stations->get(i);
          st.selected = (i == idx);
          stations->set(i, st);
        }
        Station sel = stations->get(idx);
        char mb[18];
        snprintf(mb, sizeof(mb), "%02X:%02X:%02X:%02X:%02X:%02X",
                 sel.mac[0], sel.mac[1], sel.mac[2], sel.mac[3], sel.mac[4], sel.mac[5]);
        fhFocusedTarget = String(mb);
        fhCarouselShowToast("Focus STA: " + fhFocusedTarget.substring(9));
        cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"focus\",\"kind\":\"sta\",\"index\":" + String(idx) +
                           ",\"target\":" + jsonStr(fhFocusedTarget) + "}");
        fhCarouselEmitScanResults();
      } else {
        cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"focus\",\"msg\":\"Invalid STA index\"}");
      }
    } else if (kind == "ble" && ble_devices) {
      int idx = val.toInt();
      if (idx >= 0 && idx < ble_devices->size()) {
        for (int i = 0; i < ble_devices->size(); i++) {
          BleDevice bd = ble_devices->get(i);
          bd.selected = (i == idx);
          ble_devices->set(i, bd);
        }
        BleDevice sel = ble_devices->get(idx);
        char mb[18];
        snprintf(mb, sizeof(mb), "%02X:%02X:%02X:%02X:%02X:%02X",
                 sel.mac[0], sel.mac[1], sel.mac[2], sel.mac[3], sel.mac[4], sel.mac[5]);
        fhFocusedTarget = sel.name.length() ? sel.name : String(mb);
        fhCarouselShowToast("Focus BLE: " + fhFocusedTarget.substring(0, 10));
        cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"focus\",\"kind\":\"ble\",\"index\":" + String(idx) +
                           ",\"target\":" + jsonStr(fhFocusedTarget) + ",\"mac\":" + jsonStr(String(mb)) + "}");
        fhCarouselEmitScanResults();
      } else {
        cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"focus\",\"msg\":\"Invalid BLE index\"}");
      }
    } else if (kind == "ip" && val.length()) {
      fhFocusedTarget = val;
      fhCarouselShowToast("Focus IP: " + val.substring(0, 12));
      cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"focus\",\"kind\":\"ip\",\"target\":" + jsonStr(val) + "}");
      fhCarouselEmitScanResults();
    } else {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"focus\",\"msg\":\"Usage: fh focus <ap|sta|ble|ip|clear> <id>\"}");
    }
  } else if (verb == "stealth") {
    bool en = args.toInt() != 0;
    fhPrefs.putBool("stealth", en);
    fhCarouselSetStealth(en);
    fhCarouselEmitUi("app");
    emitStatusJson();
    cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"stealth\",\"on\":" + String(en ? "true" : "false") + "}");
  } else if (verb == "watch") {
    // fh watch <mac|oui|ssid> <0|1> [label]
    int sp2 = args.indexOf(' ');
    if (sp2 <= 0) {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"watch\",\"msg\":\"Usage: fh watch <key> <0|1> [label]\"}");
      return;
    }
    String key = args.substring(0, sp2);
    String rest = args.substring(sp2 + 1); rest.trim();
    int sp3 = rest.indexOf(' ');
    int flag = (sp3 < 0) ? rest.toInt() : rest.substring(0, sp3).toInt();
    String label = (sp3 < 0) ? String("") : rest.substring(sp3 + 1);
    label.trim();
    if (fhWatchAddOrRemove(key, flag != 0, label)) {
      fhCarouselShowToast(flag ? "Watch Added" : "Watch Removed");
      fhWatchlistEmitJson();
      fhCarouselEmitScanResults();
      cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"watch\",\"key\":" + jsonStr(key) +
                         ",\"on\":" + String(flag ? "true" : "false") + "}");
    } else {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"watch\",\"msg\":\"Watchlist full or invalid key\"}");
    }
  } else if (verb == "watchlist") {
    fhWatchlistEmitJson();
  } else if (verb == "sentry") {
    // fh sentry <0|1> [peer32hex|clear]
    int sp2 = args.indexOf(' ');
    int flag = (sp2 < 0) ? args.toInt() : args.substring(0, sp2).toInt();
    String peer = (sp2 < 0) ? fhSentryPeer() : args.substring(sp2 + 1);
    fhSentrySet(flag != 0, peer);
    fhCarouselShowToast(flag ? "LoRa Sentry ON" : "LoRa Sentry OFF");
    fhWatchlistEmitJson();
    emitStatusJson();
    cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"sentry\",\"on\":" + String(fhSentryEnabled() ? "true" : "false") +
                       ",\"peer\":" + jsonStr(fhSentryPeer()) + "}");
  } else if (verb == "can") {
    // fh can start <kbps> [listen|obd] | obd [kbps] | stop | status | filter <hex|clear> | pinout
    int sp2 = args.indexOf(' ');
    String sub = (sp2 < 0) ? args : args.substring(0, sp2);
    String rest = (sp2 < 0) ? String("") : args.substring(sp2 + 1);
    sub.toLowerCase(); sub.trim(); rest.trim();
    if (sub == "start") {
      int sp3 = rest.indexOf(' ');
      uint32_t kbps = rest.length() ? (uint32_t)((sp3 < 0 ? rest : rest.substring(0, sp3)).toInt()) : 500;
      String modeStr = (sp3 < 0) ? String("listen") : rest.substring(sp3 + 1);
      modeStr.toLowerCase(); modeStr.trim();
      bool obd = (modeStr == "obd");
      String err;
      if (fhCanStart(kbps, obd, err)) {
        fhCarouselShowToast("CAN " + String(fhCanKbps()) + (obd ? "k OBD" : "k RX"));
        fhCanEmitJson();
        emitStatusJson();
        cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"can\",\"kbps\":" + String(fhCanKbps()) +
                           ",\"mode\":" + jsonStr(obd ? "obd" : "listen") + "}");
      } else {
        cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"can\",\"msg\":" + jsonStr(err) + "}");
      }
    } else if (sub == "obd") {
      uint32_t kbps = rest.length() ? (uint32_t)rest.toInt() : 500;
      String err;
      if (fhCanStart(kbps, true, err)) {
        fhCarouselShowToast("OBD-II Read " + String(fhCanKbps()) + "k");
        fhCanEmitJson();
        emitStatusJson();
        cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"can\",\"kbps\":" + String(fhCanKbps()) + ",\"mode\":\"obd\"}");
      } else {
        cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"can\",\"msg\":" + jsonStr(err) + "}");
      }
    } else if (sub == "stop") {
      fhCanStop();
      fhCarouselShowToast("CAN Stopped");
      fhCanEmitJson();
      emitStatusJson();
      cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"can\",\"active\":false}");
    } else if (sub == "filter") {
      fhCanSetFilter(rest);
      String flt = fhCanFilterHex();
      fhCarouselShowToast(flt.length() ? ("CAN Flt 0x" + flt) : "CAN Filter Off");
      fhCanEmitJson();
      cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"can\",\"filter\":" + jsonStr(flt) + "}");
    } else if (sub == "pinout") {
      fhCarouselShowCanPinout();
      fhCanEmitJson();
      cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"can\",\"txPin\":4,\"rxPin\":6}");
    } else {
      fhCanEmitJson();
    }
  } else if (verb == "flock_mute") {
    bool mute = (args.length() == 0) ? !fhFlockIsMuted() : (args.toInt() != 0);
    fhFlockSetMuted(mute);
    cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"flock_mute\",\"muted\":" + String(mute ? "true" : "false") + "}");
    emitStatusJson();
  } else if (verb == "flock_hold") {
    long sec = args.toInt();
    if (sec < 5 || sec > 60) {
      cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":\"flock_hold\",\"msg\":\"Range 5-60 seconds\"}");
      return;
    }
    fhFlockSetHoldSec((uint32_t)sec);
    fhCarouselShowToast("Flock Hold " + String(sec) + "s");
    cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"flock_hold\",\"sec\":" + String(sec) + "}");
    emitStatusJson();
  } else if (verb == "flock_test") {
    fhFlockTriggerTest();
    cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"flock_test\",\"holdSec\":" + String((unsigned long)fhFlockHoldSec()) + "}");
  } else if (verb == "flock_clear") {
    fhFlockClearNow(true);
    cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"flock_clear\"}");
    emitStatusJson();
  } else if (verb == "stop") {
    fhMacroQueue = "";
    abortDownload();
    fhBtAutoStopAt = 0;
    fhCanStop();
    fhFlockClearNow(true);
    if (recon_obj.active()) recon_obj.stop();
    #if defined(HAS_CSI_MOTION)
      if (csi_motion_obj.active()) csi_motion_obj.stop();
    #endif
    dispatchToMarauder("stopscan");
    fhCarouselShowToast("Stopped");
    fhCarouselEmitUi("app");
    cliIO.sendCtrlLine("@FH:ACK:{\"cmd\":\"stop\"}");
  } else {
    cliIO.sendCtrlLine("@FH:ERR:{\"cmd\":" + jsonStr(verb) + ",\"msg\":\"Unknown fh command\"}");
  }
}

static bool isAllowedWhileLocked(const String& line) {
  String low = line;
  low.trim();
  low.toLowerCase();
  return low == "fh ping" || low == "@fh ping" ||
         low.startsWith("fh auth ") || low.startsWith("@fh auth ");
}

static void dispatchParsedLine(const String& line) {
  if (line.startsWith("@fh ") || line.startsWith("@FH ") ||
      line.startsWith("fh ") || line.startsWith("FH ")) {
    handleControlCommand(line);
  } else {
    dispatchToMarauder(line);
  }
}

static void serviceInput() {
  cliIO.pumpUsb();

  // 1. Local wired USB-C CDC console (always trusted — bypasses wireless BLE/Wi-Fi pairing PIN)
  int usbBudget = 256;
  while (usbBudget--) {
    int c = cliIO.popUsbByte();
    if (c < 0) break;
    if (c == '\r') continue;
    if (c == '\n') {
      String line = fhUsbPartialLine;
      fhUsbPartialLine = "";
      line.trim();
      if (!line.length()) continue;
      dispatchParsedLine(line);
    } else if (fhUsbPartialLine.length() < 600) {
      fhUsbPartialLine += (char)c;
    }
  }

  // 2. Wireless BLE / SoftAP Wi-Fi Bridge input (strictly gated by 4-digit boot pairing PIN)
  int budget = 256;
  while (budget--) {
    int c = cliIO.popRawByte();
    if (c < 0) break;
    if (c == '\r') continue;
    if (c == '\n') {
      String line = fhPartialLine;
      fhPartialLine = "";
      line.trim();
      if (!line.length()) continue;
      if (!fhHasAuthedTransport() && !isAllowedWhileLocked(line)) {
        uint32_t now = millis();
        if (now - fhLastLockRejectMs >= 750) {
          fhLastLockRejectMs = now;
          cliIO.sendCtrlLine("@FH:AUTH_REQ:{\"locked\":true,\"boot\":" + jsonStr(fhBootId) +
                             ",\"fw\":" + jsonStr(FH_FW_VERSION) +
                             ",\"msg\":\"Enter 4-digit PIN on OLED\"}");
        }
        continue;
      }
      dispatchParsedLine(line);
    } else if (fhPartialLine.length() < 600) {
      fhPartialLine += (char)c;
    }
  }
}

static void serviceMacros() {
  if (!fhMacroQueue.length() || (int32_t)(millis() - fhMacroNextAt) < 0) return;
  int nl = fhMacroQueue.indexOf('\n');
  String line = (nl < 0) ? fhMacroQueue : fhMacroQueue.substring(0, nl);
  fhMacroQueue = (nl < 0) ? String("") : fhMacroQueue.substring(nl + 1);
  line.trim();
  if (!line.length()) return;
  String low = line; low.toLowerCase();
  if (low.startsWith("wait ")) {
    long ms = low.substring(5).toInt();
    if (ms < 1) ms = 1;
    if (ms > 600000) ms = 600000;
    fhMacroNextAt = millis() + (uint32_t)ms;
    return;
  }
  if (low.startsWith("@fh ") || low.startsWith("fh ")) handleControlCommand(line);
  else dispatchToMarauder(line);
  fhMacroNextAt = millis() + 300;
}

// ---------- Carousel Bridge & Lifecycle ----------
static void stopAllFirmwareScans() {
  fhMacroQueue = "";
  fhBtAutoStopAt = 0;
  fhPendingBtDurSec = -1;
  abortDownload();
  fhUploadAbort();
  fhCanStop();
  fhFlockClearNow(true);
  if (recon_obj.active()) recon_obj.stop();
  #if defined(HAS_CSI_MOTION)
    if (csi_motion_obj.active()) csi_motion_obj.stop();
  #endif
  wifi_scan_obj.StartScan(WIFI_SCAN_OFF);
  fieldhubBleResumeAfterBt();
  fhActiveScanName = "";
  fhNote = "Stopped";
  fhCarouselForceRedraw();
}

void fieldhubDispatchCli(const String& line) { dispatchToMarauder(line); }
void fieldhubStopAll() { stopAllFirmwareScans(); }
bool fieldhubRunMacro(int slot) { return startMacroSlot(slot); }
String fieldhubMacroName(int slot) { return macroName(slot); }
uint32_t fieldhubBtTimerSec() { return fhBtDefaultTimerSec; }
uint32_t fieldhubBtRemainingSec() {
  if (fhBtAutoStopAt != 0 && (int32_t)(fhBtAutoStopAt - millis()) > 0) {
    return (fhBtAutoStopAt - millis()) / 1000UL;
  }
  return 0;
}
String fieldhubActiveScanLabel() { return scanModeLabel(wifi_scan_obj.currentScanMode); }
String fieldhubFocusedTarget() { return fhFocusedTarget; }
bool fieldhubIsSessionAuthed() { return fhSessionAuthed; }
String fieldhubAuthPin() { return fhAuthPin; }
void fieldhubSaveStealth(bool enabled) { fhPrefs.putBool("stealth", enabled); }
bool fieldhubIsDownloadActive() { return fhDlActive; }
uint8_t fieldhubDownloadPercent() {
  return fhDlSize ? (uint8_t)((fhDlOffset * 100UL) / fhDlSize) : 0;
}
void fieldhubEmitNet() { emitNetJson(); }

void fieldhubUiBegin() {
  cliIO.println(String("[FIELDHUB] Booting ") + FH_FW_VERSION + "...");

  #ifdef HELTEC_LED_PIN
    pinMode(HELTEC_LED_PIN, OUTPUT);
    // Brief 2x white LED boot heartbeat for instant hardware confirmation
    for (int i = 0; i < 2; i++) {
      digitalWrite(HELTEC_LED_PIN, HIGH); delay(80);
      digitalWrite(HELTEC_LED_PIN, LOW);  delay(80);
    }
  #endif

  // Generate fresh random 4-digit pairing PIN + boot session ID via hardware TRNG on every boot
  char pinBuf[8];
  snprintf(pinBuf, sizeof(pinBuf), "%04lu", (unsigned long)(esp_random() % 10000UL));
  fhAuthPin = String(pinBuf);
  char bootBuf[8];
  snprintf(bootBuf, sizeof(bootBuf), "%04lx", (unsigned long)(esp_random() & 0xFFFFUL));
  fhBootId = String(bootBuf);
  fhSessionAuthed = false;
  fhWifiAuthed = false;
  fhAuthFailCount = 0;
  fhAuthLockoutUntil = 0;
  cliIO.println("[FIELDHUB] Pairing Auth PIN: " + fhAuthPin + " (boot " + fhBootId + ")");

  fhPrefs.begin("fh-ui", false);
  // One-time migration: v2.0.1 defaults BT scans to untimed (0 = live concurrent BLE unless --dur given)
  if (!fhPrefs.getBool("v201_bt0", false)) {
    fhBtDefaultTimerSec = 0;
    fhPrefs.putUInt("bt_timer", 0);
    fhPrefs.putBool("v201_bt0", true);
  } else {
    fhBtDefaultTimerSec = fhPrefs.getUInt("bt_timer", 0);
  }
  bool savedStealth = fhPrefs.getBool("stealth", false);

  // Seed default passive/diagnostic macros on first boot if empty
  if (!macroName(0).length() && !macroCmds(0).length()) {
    fhPrefs.putString("n0", "Quick Recon");
    fhPrefs.putString("c0", "scanall\nwait 15000\nstopscan");
    fhPrefs.putString("n1", "Wardrive");
    fhPrefs.putString("c1", "wardrive");
    fhPrefs.putString("n2", "Probe Sniff");
    fhPrefs.putString("c2", "sniffprobe\nwait 30000\nstopscan");
    fhPrefs.putString("n3", "BT Flock+Tag");
    fhPrefs.putString("c3", "sniffbt -t flock --dur 30\nwait 33000\nsniffbt -t airtag --dur 30");
    fhPrefs.putString("n4", "Beacon Sweep");
    fhPrefs.putString("c4", "sniffbeacon\nwait 20000\nstopscan");
    fhPrefs.putString("n5", "CSI Check");
    fhPrefs.putString("c5", "csimotion\nwait 20000\nstopscan");
  }

  cliIO.println(F("[FIELDHUB] Init portals/CAN/watchlist/LPRD..."));
  fhPortalSyncBegin();
  fhCanBegin();
  fhWatchlistBegin();
  fhFlockAlarmBegin();

  // Start BLE BEFORE OLED init/animation so the Android companion app ALWAYS connects immediately
  cliIO.println(F("[FIELDHUB] Starting BLE server (FIELDHUB)..."));
  startBleServer();
  fhBleInitialized = true;
  cliIO.println(F("[FIELDHUB] BLE advertising OK"));

  cliIO.println(F("[FIELDHUB] Init OLED (Vext=36, SDA=17, SCL=18, RST=21)..."));
  fhCarouselBegin();
  if (savedStealth) fhCarouselSetStealth(true);

  cliIO.println(String("[FIELDHUB] Ready — ") + FH_FW_VERSION + " | PIN " + fhAuthPin + " (type 'help' or 'fh status')");
}

static void serviceAuth4Monitor(uint32_t now) {
  static uint32_t lastCheck = 0;
  if (now - lastCheck < 250) return;
  lastCheck = now;

  uint32_t total = wifi_scan_obj.getCompleteEapol();
  if (total == 0) {
    fhLastAuth4Count = 0;
    return;
  }
  if (total > fhLastAuth4Count) {
    fhLastAuth4Count = total;
    String hitSsid = "Captured AP";
    String hitBssid = "";
    if (access_points) {
      for (int i = access_points->size() - 1; i >= 0; i--) {
        AccessPoint ap = access_points->get(i);
        if (ap.has_msg_1 && ap.has_msg_2 && ap.has_msg_3 && ap.has_msg_4) {
          hitSsid = ap.essid.length() ? ap.essid : String("<hidden>");
          char mb[18];
          snprintf(mb, sizeof(mb), "%02X:%02X:%02X:%02X:%02X:%02X",
                   ap.bssid[0], ap.bssid[1], ap.bssid[2], ap.bssid[3], ap.bssid[4], ap.bssid[5]);
          hitBssid = String(mb);
          break;
        }
      }
    }
    fhCarouselTriggerAuthAlert(hitSsid, hitBssid, total);
    cliIO.println("[FIELDHUB] *** 4/4 AUTH HANDSHAKE OBTAINED: " + hitSsid + " (" + hitBssid + ") [#" + String(total) + "] ***");
    if (fhHasAuthedTransport()) {
      String ev = "@FH:EVENT:{\"type\":\"auth_4of4\",\"ssid\":" + jsonStr(hitSsid) +
                  ",\"bssid\":" + jsonStr(hitBssid) + ",\"total\":" + String(total) + "}";
      cliIO.sendCtrlLine(ev);
    }
    fhSentryNotifyEvent("AUTH4", hitBssid.length() ? hitBssid : hitSsid, hitSsid + " 4/4 OK");
  }
}

static void serviceFoxHuntTelemetry(uint32_t now) {
  static uint32_t lastFoxEmit = 0;
  bool active = wifi_scan_obj.fox_hunt_target.active;
  if (active && (now - lastFoxEmit >= 250)) {
    lastFoxEmit = now;
    fhLastFoxActive = true;
    if (fhHasAuthedTransport()) {
      char mb[18];
      const uint8_t* m = wifi_scan_obj.fox_hunt_target.mac;
      snprintf(mb, sizeof(mb), "%02X:%02X:%02X:%02X:%02X:%02X", m[0], m[1], m[2], m[3], m[4], m[5]);
      int rssi = wifi_scan_obj.fox_hunt_target.rssi;
      int pct = constrain(map(rssi, -100, -30, 0, 100), 0, 100);
      String j = "@FH:FOXHUNT:{\"active\":true,\"name\":" + jsonStr(wifi_scan_obj.fox_hunt_target.name) +
                 ",\"mac\":" + jsonStr(String(mb)) +
                 ",\"rssi\":" + String(rssi) +
                 ",\"pct\":" + String(pct) +
                 ",\"ch\":" + String(wifi_scan_obj.fox_hunt_target.channel) +
                 ",\"bt\":" + String(wifi_scan_obj.fox_hunt_target.bluetooth ? "true" : "false") + "}";
      cliIO.sendCtrlLine(j);
    }
  } else if (!active && fhLastFoxActive) {
    fhLastFoxActive = false;
    if (fhHasAuthedTransport()) cliIO.sendCtrlLine("@FH:FOXHUNT:{\"active\":false}");
  }
}

static void serviceLowBatteryGuard(uint32_t now) {
  #ifdef HAS_BATTERY
    static uint32_t lastCheck = 0;
    if (now - lastCheck < 2000) return;
    lastCheck = now;
    int mv = battery_obj.getBatteryMillivolts();
    int pct = battery_obj.battery_level;
    // Trigger only when running on an actual LiPo cell (2.6V < Vbat <= 3.45V or <= 15%)
    bool isLow = (mv > 2600 && mv <= 3450) || (mv > 2600 && pct >= 0 && pct <= 15);
    if (isLow) {
      if (fhLowBatSinceMs == 0) fhLowBatSinceMs = now;
      if (!fhLowBatFlushed && (now - fhLowBatSinceMs >= 10000)) {
        fhLowBatFlushed = true;
        buffer_obj.save();
        stopAllFirmwareScans();
        fhCarouselShowToast("LOW BAT SAFE FLUSH", 4000);
        cliIO.println("[FIELDHUB] Low battery (" + String(pct) + "%, " + String(mv) + "mV) — capture buffers flushed safely.");
        if (fhHasAuthedTransport()) {
          cliIO.sendCtrlLine("@FH:EVENT:{\"type\":\"low_bat\",\"pct\":" + String(pct) + ",\"mv\":" + String(mv) + "}");
        }
      }
    } else {
      fhLowBatSinceMs = 0;
      if (mv >= 3650 || pct >= 25) fhLowBatFlushed = false;
    }
  #else
    (void)now;
  #endif
}

void fieldhubUiService() {
  static uint32_t lastFlush = 0, lastStatus = 0, lastLed = 0;
  uint32_t now = millis();

  fhWifiBridgeService();
  fhCanService();
  fhWatchlistService();
  fhFlockAlarmService();
  fhCarouselService();
  serviceInput();
  serviceMacros();
  serviceDownload();
  serviceAuth4Monitor(now);
  serviceFoxHuntTelemetry(now);
  serviceLowBatteryGuard(now);

  // Yield Reticulum Wi-Fi UDP while Marauder, Portal, or SoftAP BT Bridge owns Wi-Fi.
  netSetWifiBusy((wifi_scan_obj.currentScanMode != WIFI_SCAN_OFF) || fhWifiBridgeActive());

  // Timed auto-stop for BT scans so the BLE phone link automatically resumes.
  if (fhBtAutoStopAt != 0 && (int32_t)(now - fhBtAutoStopAt) >= 0) {
    stopAllFirmwareScans();
  }

  // Detect scan mode transitions (including portal start/stop) and push sync updates (staggered to avoid BLE bursts).
  if (wifi_scan_obj.currentScanMode != fhLastScanMode) {
    uint8_t prev = fhLastScanMode;
    fhLastScanMode = wifi_scan_obj.currentScanMode;
    fhCarouselForceRedraw();
    if (fhHasAuthedTransport()) {
      emitStatusJson();
      fhCarouselEmitUi("board");
      if (prev == WIFI_SCAN_EVIL_PORTAL || fhLastScanMode == WIFI_SCAN_EVIL_PORTAL) {
        fhPortalEmitJson();
      }
      if (fhLastScanMode == WIFI_SCAN_OFF) {
        fhCarouselEmitScanResults();
        fhPendingTargetsAtMs = now + 450;
      }
    }
  }

  if (fhPendingTargetsAtMs != 0 && (int32_t)(now - fhPendingTargetsAtMs) >= 0) {
    fhPendingTargetsAtMs = 0;
    if (fhHasAuthedTransport()) {
      fhCarouselEmitTargets();
    }
  }

  if (now - lastFlush >= 20) {
    lastFlush = now;
    cliIO.flush();
  }

  // Require PIN auth on every new Wi-Fi SoftAP Bridge TCP client (APK auto-sends cached session PIN)
  bool wifiLinked = fhWifiBridgeClientConnected();
  if (wifiLinked && !fhLastWifiClient) {
    fhLastWifiClient = true;
    fhWifiAuthed = false;
    fhLastAuthReqMs = 0;
  } else if (!wifiLinked && fhLastWifiClient) {
    fhLastWifiClient = false;
    fhWifiAuthed = false;
  }

  // Prompt unauthenticated BLE / Wi-Fi clients for the 4-digit OLED Pairing PIN (no unauth state dump)
  if (fhHasTransport() && !fhHasAuthedTransport()) {
    bool bleReady = (cliIO.linked && !fhBleSuspended) && (now - fhConnectedAtMs >= 250);
    bool wifiReady = wifiLinked;
    if ((bleReady || wifiReady) && (fhLastAuthReqMs == 0 || (now - fhLastAuthReqMs >= 2500))) {
      fhLastAuthReqMs = now;
      cliIO.sendCtrlLine("@FH:AUTH_REQ:{\"locked\":true,\"boot\":" + jsonStr(fhBootId) +
                         ",\"fw\":" + jsonStr(FH_FW_VERSION) + "}");
    }
  }

  // Authenticated telemetry stream (APK performs staggered initial sync upon @FH:AUTH_OK)
  if (fhHasAuthedTransport()) {
    if (fhJustConnected) {
      fhJustConnected = false;
    }
    uint32_t seq = netChangeSeq();
    if (seq != fhLastNetSeq) {
      fhLastNetSeq = seq;
      emitNetJson();
    }
    if (now - lastStatus >= 3000) {
      lastStatus = now;
      emitStatusJson();
    }
  }

  #ifdef HELTEC_LED_PIN
    if (!fhFlockIsActive() && (now - lastLed >= 1000)) {
      lastLed = now;
      bool ledEn = settings_obj.loadSetting<bool>("EnableLED");
      bool active = (wifi_scan_obj.currentScanMode != WIFI_SCAN_OFF) || fhDlActive || fhUploadActive() || fhCanIsActive();
      digitalWrite(HELTEC_LED_PIN, (ledEn && active) ? !digitalRead(HELTEC_LED_PIN) : LOW);
    }
  #endif
}

