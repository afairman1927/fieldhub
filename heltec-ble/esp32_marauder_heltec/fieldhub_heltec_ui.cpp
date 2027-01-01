#include "configs.h"
#include "fieldhub_heltec_ui.h"
#include "fh_oled_carousel.h"
#include "fh_portal_sync.h"
#include "oui_db.h"
#include "net.h"
#include "WiFiScan.h"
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
extern Settings settings_obj;
extern ReconMission recon_obj;

static constexpr int FH_MACRO_SLOTS = 6;

CliIO cliIO;

static Preferences fhPrefs;

static String fhNote = "Ready";
static String fhActiveScanName = "";
static bool fhBleInitialized = false;
static bool fhBleSuspended = false;
static uint32_t fhBtDefaultTimerSec = 45;
static uint32_t fhBtAutoStopAt = 0;
static uint32_t fhLastNetSeq = 0;
static volatile bool fhJustConnected = false;
static uint32_t fhConnectedAtMs = 0;
static uint8_t fhLastScanMode = WIFI_SCAN_OFF;

// Macro execution state
static String fhMacroQueue;
static uint32_t fhMacroNextAt = 0;

// Raw incoming line accumulator (from BLE CMD + USB CDC)
static String fhPartialLine;

// Active binary file download state over BLE DATA characteristic
static File fhDlFile;
static String fhDlPath;
static uint32_t fhDlSize = 0;
static uint32_t fhDlOffset = 0;
static uint32_t fhDlCrc = 0;
static bool fhDlActive = false;
static uint32_t fhDlLastChunkMs = 0;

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
  if (p == "/portals" || p.startsWith("/portals/")) return true;
  if (p == "/known_store" || p.startsWith("/known_store/")) return true;
  if (p == "/path_store" || p.startsWith("/path_store/")) return true;
  if (p == "/packet_hash_store" || p.startsWith("/packet_hash_store/")) return true;
  if (p == "/SCRIPTS" || p.startsWith("/SCRIPTS/")) return true;
  return false;
}

static String scanModeLabel(uint8_t mode) {
  if (mode == WIFI_SCAN_OFF) return "";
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
    cliIO.linked = true;
    fhNote = "Phone linked";
    fhJustConnected = true;
    fhConnectedAtMs = millis();
  }
  void onDisconnect(NimBLEServer*, NimBLEConnInfo&, int) override {
    cliIO.linked = false;
    fhJustConnected = false;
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

// ---------- BT Scan Pause / Resume Hooks ----------
void fieldhubBleSuspendForBt(const char* reason) {
  if (!fhBleInitialized || fhBleSuspended) return;

  String msg = String("[FIELDHUB] Pausing phone BLE for ") + (reason ? reason : "BT scan");
  if (fhBtDefaultTimerSec > 0) {
    msg += " (auto-stop in " + String(fhBtDefaultTimerSec) + "s; or hold PRG 5s)";
  } else {
    msg += " (hold PRG 5s to stop and reconnect)";
  }
  cliIO.println(msg);

  String ev = String("@FH:EVENT:{\"type\":\"bt_pause\",\"reason\":") +
              jsonStr(reason ? String(reason) : String("bt")) +
              ",\"timeout\":" + String(fhBtDefaultTimerSec) + "}";
  cliIO.sendCtrlLine(ev);

  // Give BLE notifications a brief window to reach the phone before tearing down NimBLE.
  for (int i = 0; i < 6; i++) {
    cliIO.flush();
    delay(20);
  }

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

  NimBLEDevice::deinit(true);
  delay(30);

  if (fhBtDefaultTimerSec > 0 && fhBtAutoStopAt == 0) {
    fhBtAutoStopAt = millis() + fhBtDefaultTimerSec * 1000UL;
  }
  fhNote = "BT active";
  fhCarouselShowToast("BT Scan Active", 1800);
}

void fieldhubBleResumeAfterBt() {
  if (!fhBleInitialized || !fhBleSuspended) return;
  fhBtAutoStopAt = 0;
  fhBleSuspended = false;
  delay(40);
  startBleServer();
  fhNote = "BLE resumed";
  fhCarouselShowToast("BLE Link Resumed", 1800);
  cliIO.println(F("[FIELDHUB] Phone BLE link resumed and advertising."));
}

bool fieldhubIsBleSuspended() { return fhBleSuspended; }
bool fieldhubHasActiveTransfer() { return fhDlActive || fhUploadActive(); }

// ---------- Telemetry & File Listing Helpers ----------
static void emitStatusJson() {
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

  String j = "@FH:STATUS:{";
  j += "\"hw\":" + jsonStr(HARDWARE_NAME);
  j += ",\"ver\":" + jsonStr(MARAUDER_VERSION);
  j += ",\"scanMode\":" + String(wifi_scan_obj.currentScanMode);
  j += ",\"scan\":" + jsonStr(scanModeLabel(wifi_scan_obj.currentScanMode));
  j += ",\"btPaused\":" + String(fhBleSuspended ? "true" : "false");
  j += ",\"btTimer\":" + String(fhBtDefaultTimerSec);
  j += ",\"btRem\":" + String(btRem);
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
  j += "}";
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

  // Extract optional "--dur <sec>" per-command BT auto-stop timer without colliding
  // with Marauder's own "-t <type|index>" flags (e.g. "sniffbt -t flock --dur 60").
  String low = line;
  low.toLowerCase();
  int durIdx = low.indexOf(" --dur ");
  if (durIdx > 0) {
    String tail = line.substring(durIdx + 7);
    tail.trim();
    int sp = tail.indexOf(' ');
    String secStr = sp > 0 ? tail.substring(0, sp) : tail;
    long sec = secStr.toInt();
    if (sec >= 5 && sec <= 3600) {
      fhBtAutoStopAt = millis() + (uint32_t)sec * 1000UL;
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
  } else if (verb == "status") {
    emitStatusJson();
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
    fhCarouselShowToast("BT Timer " + String(fhBtDefaultTimerSec) + "s");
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
  } else if (verb == "stop") {
    fhMacroQueue = "";
    abortDownload();
    fhBtAutoStopAt = 0;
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

static void serviceInput() {
  cliIO.pumpUsb();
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
      if (line.startsWith("@fh ") || line.startsWith("@FH ") ||
          line.startsWith("fh ") || line.startsWith("FH ")) {
        handleControlCommand(line);
      } else {
        dispatchToMarauder(line);
      }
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
  abortDownload();
  fhUploadAbort();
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
bool fieldhubIsDownloadActive() { return fhDlActive; }
uint8_t fieldhubDownloadPercent() {
  return fhDlSize ? (uint8_t)((fhDlOffset * 100UL) / fhDlSize) : 0;
}
void fieldhubEmitNet() { emitNetJson(); }

void fieldhubUiBegin() {
  #ifdef HELTEC_LED_PIN
    pinMode(HELTEC_LED_PIN, OUTPUT);
    digitalWrite(HELTEC_LED_PIN, LOW);
  #endif

  fhPrefs.begin("fh-ui", false);
  fhBtDefaultTimerSec = fhPrefs.getUInt("bt_timer", 45);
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

  fhPortalSyncBegin();
  fhCarouselBegin();
  startBleServer();
  fhBleInitialized = true;
}

void fieldhubUiService() {
  static uint32_t lastFlush = 0, lastStatus = 0, lastLed = 0;
  uint32_t now = millis();

  fhCarouselService();
  serviceInput();
  serviceMacros();
  serviceDownload();

  // Yield Reticulum Wi-Fi UDP while Marauder or Portal owns the Wi-Fi interface.
  netSetWifiBusy(wifi_scan_obj.currentScanMode != WIFI_SCAN_OFF);

  // Timed auto-stop for BT scans so the BLE phone link automatically resumes.
  if (fhBtAutoStopAt != 0 && (int32_t)(now - fhBtAutoStopAt) >= 0) {
    stopAllFirmwareScans();
  }

  // Detect scan mode transitions (including portal start/stop) and push sync updates.
  if (wifi_scan_obj.currentScanMode != fhLastScanMode) {
    uint8_t prev = fhLastScanMode;
    fhLastScanMode = wifi_scan_obj.currentScanMode;
    fhCarouselForceRedraw();
    if (cliIO.linked && !fhBleSuspended) {
      emitStatusJson();
      fhCarouselEmitUi("board");
      if (prev == WIFI_SCAN_EVIL_PORTAL || fhLastScanMode == WIFI_SCAN_EVIL_PORTAL) {
        fhPortalEmitJson();
      }
      if (fhLastScanMode == WIFI_SCAN_OFF) {
        fhCarouselEmitTargets();
      }
    }
  }

  if (now - lastFlush >= 20) {
    lastFlush = now;
    cliIO.flush();
  }

  // Push fresh UI, portal, target, and Reticulum state on connect and on events.
  if (cliIO.linked && !fhBleSuspended) {
    if (fhJustConnected && (now - fhConnectedAtMs >= 350)) {
      fhJustConnected = false;
      fhCarouselShowToast("Phone Linked", 1600);
      emitStatusJson();
      emitNetJson();
      fhPortalEmitJson();
      fhCarouselEmitUi("board");
      fhCarouselEmitTargets();
    }
    uint32_t seq = netChangeSeq();
    if (seq != fhLastNetSeq) {
      fhLastNetSeq = seq;
      emitNetJson();
    }
    if (now - lastStatus >= 2500) {
      lastStatus = now;
      emitStatusJson();
    }
  }

  #ifdef HELTEC_LED_PIN
    if (now - lastLed >= 1000) {
      lastLed = now;
      bool ledEn = settings_obj.loadSetting<bool>("EnableLED");
      bool active = (wifi_scan_obj.currentScanMode != WIFI_SCAN_OFF) || fhDlActive || fhUploadActive();
      digitalWrite(HELTEC_LED_PIN, (ledEn && active) ? !digitalRead(HELTEC_LED_PIN) : LOW);
    }
  #endif
}
