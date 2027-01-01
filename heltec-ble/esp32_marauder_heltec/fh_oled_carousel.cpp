#include "fh_oled_carousel.h"
#include "fh_portal_sync.h"
#include "oled_icons.h"
#include "oui_db.h"
#include "configs.h"
#include "cli_io.h"
#include "net.h"
#include "WiFiScan.h"
#include "fieldhub_heltec_ui.h"
#ifdef HAS_GPS
  #include "GpsInterface.h"
  extern GpsInterface gps_obj;
#endif
#ifdef HAS_BATTERY
  #include "BatteryInterface.h"
  extern BatteryInterface battery_obj;
#endif

#include <U8g2lib.h>
#include <LittleFS.h>
#include <WiFi.h>

extern WiFiScan wifi_scan_obj;
extern EvilPortal evil_portal_obj;
extern LinkedList<AccessPoint>* access_points;
extern LinkedList<BleDevice>* ble_devices;

// Bridge hooks implemented in fieldhub_heltec_ui.cpp
extern void fieldhubDispatchCli(const String& line);
extern void fieldhubStopAll();
extern bool fieldhubRunMacro(int slot);
extern String fieldhubMacroName(int slot);
extern uint32_t fieldhubBtTimerSec();
extern uint32_t fieldhubBtRemainingSec();
extern String fieldhubActiveScanLabel();
extern bool fieldhubIsDownloadActive();
extern uint8_t fieldhubDownloadPercent();
extern void fieldhubEmitNet();

static constexpr int FH_OLED_SDA = 17, FH_OLED_SCL = 18, FH_OLED_RST = 21;
static constexpr int FH_VEXT = 36;
static constexpr int FH_BUTTON = 0;
static constexpr uint32_t FH_ANIM_MS = 180;

static U8G2_SSD1306_128X64_NONAME_F_HW_I2C fhOled(U8G2_R0, FH_OLED_RST, FH_OLED_SCL, FH_OLED_SDA);

enum FhCat : int {
  CAT_WARDRIVER = 0,
  CAT_WIFI = 1,
  CAT_BLUETOOTH = 2,
  CAT_PORTALS = 3,
  CAT_LORA = 4,
  CAT_MACS = 5,
  CAT_MACROS = 6,
  CAT_SYSTEM = 7,
  CAT_COUNT = 8
};

struct FhCatMeta {
  const char* id;
  const char* label;
  const char* iconId;
  const uint8_t* icon;
  int androidTab;
};

static const FhCatMeta FH_CATS[CAT_COUNT] = {
  { "wardriver", "WarDriver",  "wardriver", ICON_WARDRIVER, 0 },
  { "wifi",      "WiFi",       "wifi",      ICON_WIFI,      0 },
  { "bluetooth", "Bluetooth",  "bluetooth", ICON_BLUETOOTH, 0 },
  { "portals",   "Portals",    "portal",    ICON_PORTAL,    0 },
  { "lora",      "LoRa RNS",   "lora",      ICON_LORA,      1 },
  { "macs",      "MAC Lookup", "mac",       ICON_MAC,       0 },
  { "macros",    "Macros",     "macro",     ICON_MACRO,     0 },
  { "system",    "System",     "system",    ICON_SYSTEM,    3 },
};

struct FhCard {
  const uint8_t* icon = ICON_WARDRIVER;
  String iconId = "wardriver";
  String label = "WarDriver";
  String subLine = "";
};

struct FhMacSnapshot {
  String mac;
  String name;
  String vendor;
  String model;
  String category;
  int rssi = -100;
  bool isBle = false;
  bool isProtected = false;
};

static int fhCatIdx = 0;
static bool fhInSub = false;
static int fhSubIdx = 0;
static bool fhTelView = false;
static bool fhPhoneWdActive = false;
static uint32_t fhUiSeq = 0;

// Slide animation state (dir = +1 slides right-to-left; dir = -1 slides left-to-right)
static FhCard fhPrevCard;
static bool fhAnimActive = false;
static uint32_t fhAnimStartMs = 0;
static int fhAnimDir = 1;
static bool fhForceRedraw = true;

// Toast overlay
static String fhToastText = "";
static uint32_t fhToastUntil = 0;

// Cached MAC lookup entries for OLED browsing
static constexpr int FH_MAX_MAC_VIEW = 16;
static FhMacSnapshot fhMacItems[FH_MAX_MAC_VIEW];
static int fhMacCount = 0;

static String formatMacBytes(const uint8_t m[6]) {
  char buf[18];
  snprintf(buf, sizeof(buf), "%02X:%02X:%02X:%02X:%02X:%02X",
           m[0], m[1], m[2], m[3], m[4], m[5]);
  return String(buf);
}

static void refreshMacSnapshot() {
  fhMacCount = 0;
  if (access_points) {
    int n = access_points->size();
    for (int i = 0; i < n && fhMacCount < FH_MAX_MAC_VIEW - 4; i++) {
      AccessPoint ap = access_points->get(i);
      MacIdentity id = ouiLookupBytes(ap.bssid);
      FhMacSnapshot& s = fhMacItems[fhMacCount++];
      s.mac = formatMacBytes(ap.bssid);
      s.name = ap.essid.length() ? ap.essid : s.mac.substring(9);
      s.vendor = id.vendor;
      s.model = id.model;
      s.category = id.category;
      s.rssi = ap.rssi;
      s.isBle = false;
      s.isProtected = id.isProtected;
    }
  }
  if (ble_devices) {
    int n = ble_devices->size();
    for (int i = 0; i < n && fhMacCount < FH_MAX_MAC_VIEW; i++) {
      BleDevice bd = ble_devices->get(i);
      MacIdentity id = ouiLookupBytes(bd.mac);
      FhMacSnapshot& s = fhMacItems[fhMacCount++];
      s.mac = formatMacBytes(bd.mac);
      s.name = bd.name.length() ? bd.name : s.mac.substring(9);
      s.vendor = id.vendor;
      s.model = id.model;
      s.category = id.category;
      s.rssi = bd.rssi;
      s.isBle = true;
      s.isProtected = id.isProtected;
    }
  }
}

static int getSubItemCount(int cat) {
  switch (cat) {
    case CAT_WARDRIVER: return 6;
    case CAT_WIFI:      return 9;
    case CAT_BLUETOOTH: return 9;
    case CAT_PORTALS: {
      int n = evil_portal_obj.html_files ? evil_portal_obj.html_files->size() : 0;
      return 1 + n + 1; // Start/Stop + files + Back
    }
    case CAT_LORA:      return 4;
    case CAT_MACS:      return fhMacCount + 2; // entries + Sync + Back
    case CAT_MACROS:    return 7; // 6 slots + Back
    case CAT_SYSTEM:    return 5;
    default:            return 1;
  }
}

static FhCard buildSubCard(int cat, int idx) {
  FhCard c;
  int count = getSubItemCount(cat);
  if (idx < 0) idx = 0;
  if (idx >= count) idx = count - 1;

  if (cat == CAT_WARDRIVER) {
    switch (idx) {
      case 0:
        c.icon = fhPhoneWdActive ? ICON_STOP : ICON_RADAR;
        c.iconId = fhPhoneWdActive ? "stop" : "radar";
        c.label = fhPhoneWdActive ? "Stop PhoneWD" : "Phone GPS WD";
        c.subLine = fhPhoneWdActive ? "Phone GPS ACTIVE" : "Hold:Start Phone WD";
        break;
      case 1: c.icon = ICON_WARDRIVER; c.iconId = "wardriver"; c.label = "Board WD"; c.subLine = "Heltec GPS wardrive"; break;
      case 2: c.icon = ICON_WIFI;      c.iconId = "wifi";      c.label = "Scan AP+STA"; c.subLine = "Wi-Fi AP & stations"; break;
      case 3: c.icon = ICON_RADAR;     c.iconId = "radar";     c.label = "Beacon Sniff"; c.subLine = "Passive beacon log"; break;
      case 4: c.icon = ICON_STOP;      c.iconId = "stop";      c.label = "Stop All"; c.subLine = "Stop scans + PhoneWD"; break;
      default: c.icon = ICON_BACK;     c.iconId = "back";      c.label = "< Back"; c.subLine = "Return to menu"; break;
    }
    return c;
  }

  if (cat == CAT_WIFI) {
    switch (idx) {
      case 0: c.icon = ICON_WIFI;  c.iconId = "wifi";  c.label = "Scan AP+STA";  c.subLine = "scanall"; break;
      case 1: c.icon = ICON_WIFI;  c.iconId = "wifi";  c.label = "Scan APs";     c.subLine = "scanap"; break;
      case 2: c.icon = ICON_RADAR; c.iconId = "radar"; c.label = "Sniff Beacon"; c.subLine = "sniffbeacon"; break;
      case 3: c.icon = ICON_RADAR; c.iconId = "radar"; c.label = "Sniff Probe";  c.subLine = "sniffprobe"; break;
      case 4: c.icon = ICON_RADAR; c.iconId = "radar"; c.label = "CSI Motion";   c.subLine = "csimotion"; break;
      case 5: c.icon = ICON_MACRO; c.iconId = "macro"; c.label = "M:QuickRecon"; c.subLine = "Macro slot 1"; break;
      case 6: c.icon = ICON_MACRO; c.iconId = "macro"; c.label = "M:ProbeSniff"; c.subLine = "Macro slot 3"; break;
      case 7: c.icon = ICON_STOP;  c.iconId = "stop";  c.label = "Stop WiFi";    c.subLine = "stopscan"; break;
      default: c.icon = ICON_BACK; c.iconId = "back";  c.label = "< Back";       c.subLine = "Return to menu"; break;
    }
    return c;
  }

  if (cat == CAT_BLUETOOTH) {
    String dur = String(fieldhubBtTimerSec()) + "s auto-resume";
    switch (idx) {
      case 0: c.icon = ICON_BLUETOOTH; c.iconId = "bluetooth"; c.label = "Sniff BT";     c.subLine = dur; break;
      case 1: c.icon = ICON_RADAR;     c.iconId = "radar";     c.label = "Flock Sniff";  c.subLine = "Camera/sensor scan"; break;
      case 2: c.icon = ICON_RADAR;     c.iconId = "radar";     c.label = "AirTag Sniff"; c.subLine = "Tracker beacon scan"; break;
      case 3: c.icon = ICON_BLUETOOTH; c.iconId = "bluetooth"; c.label = "Flipper Sniff";c.subLine = "BLE device scan"; break;
      case 4: c.icon = ICON_SHIELD;    c.iconId = "shield";    c.label = "Skimmer Sniff";c.subLine = "Card skimmer check"; break;
      case 5: c.icon = ICON_RADAR;     c.iconId = "radar";     c.label = "RemoteID UAS"; c.subLine = "FAA broadcast rx"; break;
      case 6: c.icon = ICON_MACRO;     c.iconId = "macro";     c.label = "M:BT Sweep";   c.subLine = "Macro slot 4"; break;
      case 7: c.icon = ICON_STOP;      c.iconId = "stop";      c.label = "Stop BT";      c.subLine = "Resume phone BLE"; break;
      default: c.icon = ICON_BACK;     c.iconId = "back";      c.label = "< Back";       c.subLine = "Return to menu"; break;
    }
    return c;
  }

  if (cat == CAT_PORTALS) {
    int n = evil_portal_obj.html_files ? evil_portal_obj.html_files->size() : 0;
    if (idx == 0) {
      bool running = fhPortalIsRunning();
      c.icon = running ? ICON_STOP : ICON_PLAY;
      c.iconId = running ? "stop" : "play";
      c.label = running ? "Stop Portal" : "Start Portal";
      c.subLine = (running ? "LIVE: " : "AP: ") + fhPortalGetApName();
      return c;
    }
    if (idx >= 1 && idx <= n) {
      String fn = evil_portal_obj.html_files->get(idx - 1);
      bool sel = (fn == fhPortalGetActiveFile());
      c.icon = ICON_PORTAL;
      c.iconId = "portal";
      c.label = fn;
      c.subLine = sel ? "* ACTIVE HTML" : "Hold: Select HTML";
      return c;
    }
    c.icon = ICON_BACK; c.iconId = "back"; c.label = "< Back"; c.subLine = "Return to menu";
    return c;
  }

  if (cat == CAT_LORA) {
    switch (idx) {
      case 0: c.icon = ICON_ANNOUNCE; c.iconId = "announce"; c.label = "RNS Announce"; c.subLine = netSummary(); break;
      case 1: c.icon = ICON_LORA;     c.iconId = "lora";     c.label = "LoRa Status";  c.subLine = netSummary(); break;
      case 2: c.icon = ICON_RADAR;    c.iconId = "radar";    c.label = "Sync Peers";   c.subLine = "Refresh phone RNS"; break;
      default: c.icon = ICON_BACK;    c.iconId = "back";     c.label = "< Back";       c.subLine = "Return to menu"; break;
    }
    return c;
  }

  if (cat == CAT_MACS) {
    if (idx < fhMacCount) {
      const FhMacSnapshot& m = fhMacItems[idx];
      c.icon = m.isProtected ? ICON_SHIELD : (m.isBle ? ICON_BLUETOOTH : ICON_MAC);
      c.iconId = m.isProtected ? "shield" : (m.isBle ? "bluetooth" : "mac");
      c.label = m.name;
      String info = (m.isProtected ? "[PROT] " : "") + m.vendor;
      if (m.model.length() && m.model != "Generic" && m.model != "Unknown") {
        info += " " + m.model;
      }
      c.subLine = info;
      return c;
    }
    if (idx == fhMacCount) {
      c.icon = ICON_RADAR; c.iconId = "radar";
      c.label = fhMacCount ? "Refresh MACs" : "No MACs Yet";
      c.subLine = "Run Scan AP+STA first";
      return c;
    }
    c.icon = ICON_BACK; c.iconId = "back"; c.label = "< Back"; c.subLine = "Return to menu";
    return c;
  }

  if (cat == CAT_MACROS) {
    if (idx < 6) {
      String n = fieldhubMacroName(idx);
      c.icon = ICON_MACRO; c.iconId = "macro";
      c.label = n.length() ? n : ("Macro " + String(idx + 1));
      c.subLine = "Hold: Run slot " + String(idx + 1);
      return c;
    }
    c.icon = ICON_BACK; c.iconId = "back"; c.label = "< Back"; c.subLine = "Return to menu";
    return c;
  }

  // CAT_SYSTEM
  switch (idx) {
    case 0: c.icon = ICON_SYSTEM; c.iconId = "system"; c.label = "Status View"; c.subLine = "Live board telemetry"; break;
    case 1: c.icon = ICON_STOP;   c.iconId = "stop";   c.label = "Stop All";    c.subLine = "Halt active tasks"; break;
    case 2: c.icon = ICON_WIFI;   c.iconId = "wifi";   c.label = "WiFi Off";    c.subLine = "Power down WiFi"; break;
    case 3: c.icon = ICON_SYSTEM; c.iconId = "system"; c.label = "Reboot";      c.subLine = "Restart Heltec"; break;
    default: c.icon = ICON_BACK;  c.iconId = "back";   c.label = "< Back";      c.subLine = "Return to menu"; break;
  }
  return c;
}

static FhCard buildCurrentCard() {
  if (!fhInSub) {
    FhCard c;
    const FhCatMeta& m = FH_CATS[fhCatIdx];
    c.icon = m.icon;
    c.iconId = m.iconId;
    c.label = m.label;
    String active = fieldhubActiveScanLabel();
    if (fhPhoneWdActive) c.subLine = "Phone GPS WD ON";
    else if (fhPortalIsRunning()) c.subLine = "Portal: " + fhPortalGetApName();
    else if (fieldhubIsBleSuspended()) {
      uint32_t rem = fieldhubBtRemainingSec();
      c.subLine = rem ? ("BT scan " + String(rem) + "s") : "BT scan active";
    } else if (active.length()) {
      c.subLine = "Active: " + active;
    } else {
      c.subLine = "Tap:Next  Hold:Open";
    }
    return c;
  }
  return buildSubCard(fhCatIdx, fhSubIdx);
}

static void startSlideTransition(const FhCard& oldCard, int dir) {
  fhPrevCard = oldCard;
  fhAnimDir = (dir >= 0) ? 1 : -1;
  fhAnimStartMs = millis();
  fhAnimActive = true;
  fhForceRedraw = true;
}

void fhCarouselShowToast(const String& text, uint32_t durationMs) {
  fhToastText = text;
  fhToastUntil = millis() + durationMs;
  fhForceRedraw = true;
}

void fhCarouselSetPhoneWdState(bool active) {
  fhPhoneWdActive = active;
  fhCarouselShowToast(active ? "Phone WD ON" : "Phone WD OFF", 1800);
  fhCarouselEmitUi("app");
}

void fhCarouselForceRedraw() {
  fhForceRedraw = true;
}

void fhCarouselEmitUi(const char* src) {
  if (!cliIO.linked || fieldhubIsBleSuspended()) return;
  fhUiSeq++;
  FhCard cur = buildCurrentCard();
  const FhCatMeta& meta = FH_CATS[fhCatIdx];
  int subCount = getSubItemCount(fhCatIdx);

  String j = "@FH:UI:{";
  j += "\"seq\":" + String(fhUiSeq);
  j += ",\"src\":" + jsonStr(String(src ? src : "board"));
  j += ",\"cat\":" + String(fhCatIdx);
  j += ",\"catId\":" + jsonStr(String(meta.id));
  j += ",\"catLabel\":" + jsonStr(String(meta.label));
  j += ",\"inSub\":" + String(fhInSub ? "true" : "false");
  j += ",\"sub\":" + String(fhSubIdx);
  j += ",\"subCount\":" + String(subCount);
  j += ",\"item\":" + jsonStr(cur.label);
  j += ",\"subLine\":" + jsonStr(cur.subLine);
  j += ",\"icon\":" + jsonStr(cur.iconId);
  j += ",\"tab\":" + String(meta.androidTab);
  j += ",\"portal\":" + jsonStr(fhPortalGetActiveFile());
  j += ",\"portalAp\":" + jsonStr(fhPortalGetApName());
  j += ",\"portalActive\":" + String(fhPortalIsRunning() ? "true" : "false");
  j += ",\"phoneWd\":" + String(fhPhoneWdActive ? "true" : "false");
  j += ",\"telView\":" + String(fhTelView ? "true" : "false");
  j += ",\"toast\":" + jsonStr((millis() < fhToastUntil) ? fhToastText : String(""));
  j += "}";
  cliIO.sendCtrlLine(j);
}

void fhCarouselEmitTargets() {
  refreshMacSnapshot();
  if (!cliIO.linked || fieldhubIsBleSuspended()) return;

  String out = "@FH:TARGETS:{\"aps\":[";
  bool first = true;
  if (access_points) {
    int n = access_points->size();
    for (int i = 0; i < n && i < 24 && out.length() < 2600; i++) {
      AccessPoint ap = access_points->get(i);
      String mac = formatMacBytes(ap.bssid);
      MacIdentity id = ouiLookupBytes(ap.bssid);
      out += String(first ? "" : ",") + "{\"i\":" + String(i) +
             ",\"mac\":" + jsonStr(mac) +
             ",\"ssid\":" + jsonStr(ap.essid) +
             ",\"ch\":" + String(ap.channel) +
             ",\"rssi\":" + String(ap.rssi) +
             ",\"vendor\":" + jsonStr(id.vendor) +
             ",\"model\":" + jsonStr(id.model) +
             ",\"cat\":" + jsonStr(id.category) +
             ",\"prot\":" + String(id.isProtected ? "true" : "false") +
             ",\"rand\":" + String(id.isRandomized ? "true" : "false") +
             ",\"sel\":" + String(ap.selected ? "true" : "false") + "}";
      first = false;
    }
  }
  out += "],\"ble\":[";
  first = true;
  if (ble_devices) {
    int n = ble_devices->size();
    for (int i = 0; i < n && i < 24 && out.length() < 4600; i++) {
      BleDevice bd = ble_devices->get(i);
      String mac = formatMacBytes(bd.mac);
      MacIdentity id = ouiLookupBytes(bd.mac);
      out += String(first ? "" : ",") + "{\"i\":" + String(i) +
             ",\"mac\":" + jsonStr(mac) +
             ",\"name\":" + jsonStr(bd.name) +
             ",\"rssi\":" + String(bd.rssi) +
             ",\"vendor\":" + jsonStr(id.vendor) +
             ",\"model\":" + jsonStr(id.model) +
             ",\"cat\":" + jsonStr(id.category) +
             ",\"prot\":" + String(id.isProtected ? "true" : "false") +
             ",\"rand\":" + String(id.isRandomized ? "true" : "false") + "}";
      first = false;
    }
  }
  out += "],\"oui\":" + ouiDbSummaryJson() + "}";
  cliIO.sendCtrlLine(out);
}

bool fhCarouselNavById(const String& catId, int subIdx, const char* src) {
  String low = catId;
  low.trim();
  low.toLowerCase();
  int found = -1;
  for (int i = 0; i < CAT_COUNT; i++) {
    if (low == FH_CATS[i].id) { found = i; break; }
  }
  if (found < 0) return false;

  fhTelView = false;
  FhCard old = buildCurrentCard();
  if (found == CAT_PORTALS) evil_portal_obj.refreshHtmlFiles();
  if (found == CAT_MACS) refreshMacSnapshot();

  bool changed = (found != fhCatIdx) || ((subIdx >= 0) != fhInSub) || (subIdx >= 0 && subIdx != fhSubIdx);
  fhCatIdx = found;
  if (subIdx >= 0) {
    fhInSub = true;
    int maxCnt = getSubItemCount(fhCatIdx);
    fhSubIdx = (subIdx < maxCnt) ? subIdx : (maxCnt - 1);
  } else {
    fhInSub = false;
    fhSubIdx = 0;
  }
  if (changed) startSlideTransition(old, 1);
  fhCarouselEmitUi(src);
  return true;
}

void fhCarouselStep(int delta, const char* src) {
  if (fhTelView) {
    fhTelView = false;
    fhForceRedraw = true;
    fhCarouselEmitUi(src);
    return;
  }
  FhCard old = buildCurrentCard();
  int dir = (delta >= 0) ? 1 : -1;
  if (!fhInSub) {
    fhCatIdx = (fhCatIdx + dir + CAT_COUNT) % CAT_COUNT;
  } else {
    int n = getSubItemCount(fhCatIdx);
    fhSubIdx = (fhSubIdx + dir + n) % n;
  }
  startSlideTransition(old, dir);
  fhCarouselEmitUi(src);
}

void fhCarouselBack(const char* src) {
  if (fhTelView) {
    fhTelView = false;
    fhForceRedraw = true;
    fhCarouselEmitUi(src);
    return;
  }
  if (!fhInSub) return;
  FhCard old = buildCurrentCard();
  fhInSub = false;
  fhSubIdx = 0;
  startSlideTransition(old, -1);
  fhCarouselEmitUi(src);
}

void fhCarouselSelect(const char* src) {
  if (fhTelView) {
    fhTelView = false;
    fhForceRedraw = true;
    fhCarouselEmitUi(src);
    return;
  }

  // Enter submenu from top-level category (slides right-to-left)
  if (!fhInSub) {
    FhCard old = buildCurrentCard();
    if (fhCatIdx == CAT_PORTALS) {
      evil_portal_obj.refreshHtmlFiles();
      fhPortalEmitJson();
    } else if (fhCatIdx == CAT_MACS) {
      refreshMacSnapshot();
      fhCarouselEmitTargets();
    }
    fhInSub = true;
    fhSubIdx = 0;
    startSlideTransition(old, 1);
    fhCarouselEmitUi(src);
    return;
  }

  int count = getSubItemCount(fhCatIdx);
  if (fhSubIdx == count - 1) {
    fhCarouselBack(src);
    return;
  }

  String durArg = " --dur " + String(fieldhubBtTimerSec());

  if (fhCatIdx == CAT_WARDRIVER) {
    switch (fhSubIdx) {
      case 0:
        cliIO.sendCtrlLine(fhPhoneWdActive
            ? "@FH:EVENT:{\"type\":\"wd_stop\"}"
            : "@FH:EVENT:{\"type\":\"wd_start\"}");
        fhCarouselShowToast(fhPhoneWdActive ? "Stopping Phone WD" : "Starting Phone WD");
        break;
      case 1: fieldhubDispatchCli("wardrive"); fhCarouselShowToast("Board Wardrive"); break;
      case 2: fieldhubDispatchCli("scanall"); fhCarouselShowToast("Scan AP + STA"); break;
      case 3: fieldhubDispatchCli("sniffbeacon"); fhCarouselShowToast("Beacon Sniff"); break;
      case 4:
        fieldhubStopAll();
        cliIO.sendCtrlLine("@FH:EVENT:{\"type\":\"wd_stop\"}");
        fhCarouselShowToast("Stopped All");
        break;
    }
  } else if (fhCatIdx == CAT_WIFI) {
    switch (fhSubIdx) {
      case 0: fieldhubDispatchCli("scanall"); fhCarouselShowToast("Scan AP + STA"); break;
      case 1: fieldhubDispatchCli("scanap"); fhCarouselShowToast("Scan APs"); break;
      case 2: fieldhubDispatchCli("sniffbeacon"); fhCarouselShowToast("Beacon Sniff"); break;
      case 3: fieldhubDispatchCli("sniffprobe"); fhCarouselShowToast("Probe Sniff"); break;
      case 4: fieldhubDispatchCli("csimotion"); fhCarouselShowToast("CSI Motion"); break;
      case 5: fieldhubRunMacro(0); fhCarouselShowToast("Macro: Recon"); break;
      case 6: fieldhubRunMacro(2); fhCarouselShowToast("Macro: Probes"); break;
      case 7: fieldhubStopAll(); fhCarouselShowToast("WiFi Stopped"); break;
    }
  } else if (fhCatIdx == CAT_BLUETOOTH) {
    switch (fhSubIdx) {
      case 0: fieldhubDispatchCli("sniffbt" + durArg); fhCarouselShowToast("Sniff BT"); break;
      case 1: fieldhubDispatchCli("sniffbt -t flock" + durArg); fhCarouselShowToast("Flock Sniff"); break;
      case 2: fieldhubDispatchCli("sniffbt -t airtag" + durArg); fhCarouselShowToast("AirTag Sniff"); break;
      case 3: fieldhubDispatchCli("sniffbt -t flipper" + durArg); fhCarouselShowToast("Flipper Sniff"); break;
      case 4: fieldhubDispatchCli("sniffbt -t skimmer" + durArg); fhCarouselShowToast("Skimmer Sniff"); break;
      case 5: fieldhubDispatchCli("remoteid"); fhCarouselShowToast("RemoteID Rx"); break;
      case 6: fieldhubRunMacro(3); fhCarouselShowToast("Macro: BT Sweep"); break;
      case 7: fieldhubStopAll(); fhCarouselShowToast("BT Stopped"); break;
    }
  } else if (fhCatIdx == CAT_PORTALS) {
    int n = evil_portal_obj.html_files ? evil_portal_obj.html_files->size() : 0;
    if (fhSubIdx == 0) {
      if (fhPortalIsRunning()) {
        fhPortalStop();
        fhCarouselShowToast("Portal Stopped");
      } else {
        String err;
        if (fhPortalStart("", err)) {
          fhCarouselShowToast("Portal Active");
        } else {
          fhCarouselShowToast(err.substring(0, 18));
        }
      }
      fhPortalEmitJson();
    } else if (fhSubIdx >= 1 && fhSubIdx <= n) {
      String fn = evil_portal_obj.html_files->get(fhSubIdx - 1);
      String err;
      if (fhPortalSelectFile(fn, err)) {
        fhCarouselShowToast("HTML: " + fn.substring(0, 13));
        fhPortalEmitJson();
      }
    }
  } else if (fhCatIdx == CAT_LORA) {
    switch (fhSubIdx) {
      case 0: {
        String err = netAnnounce();
        fhCarouselShowToast(err.length() ? err.substring(0, 18) : "RNS Announce Sent");
        fieldhubEmitNet();
        break;
      }
      case 1:
        fhCarouselShowToast(netSummary());
        fieldhubEmitNet();
        break;
      case 2:
        fieldhubEmitNet();
        fhCarouselShowToast("RNS Synced");
        break;
    }
  } else if (fhCatIdx == CAT_MACS) {
    if (fhSubIdx < fhMacCount) {
      FhMacSnapshot& m = fhMacItems[fhSubIdx];
      bool nextProt = !m.isProtected;
      ouiSetProtected(m.mac, nextProt, m.name);
      m.isProtected = nextProt;
      fhCarouselShowToast(nextProt ? "IoT Protected ON" : "IoT Protect OFF");
      fhCarouselEmitTargets();
    } else if (fhSubIdx == fhMacCount) {
      refreshMacSnapshot();
      fhCarouselEmitTargets();
      fhCarouselShowToast("MACs: " + String(fhMacCount));
    }
  } else if (fhCatIdx == CAT_MACROS) {
    if (fhSubIdx < 6) {
      if (fieldhubRunMacro(fhSubIdx)) {
        String n = fieldhubMacroName(fhSubIdx);
        fhCarouselShowToast("Run " + (n.length() ? n.substring(0, 14) : ("M" + String(fhSubIdx + 1))));
      } else {
        fhCarouselShowToast("Slot empty");
      }
    }
  } else if (fhCatIdx == CAT_SYSTEM) {
    switch (fhSubIdx) {
      case 0: fhTelView = true; break;
      case 1: fieldhubStopAll(); fhCarouselShowToast("Stopped All"); break;
      case 2: WiFi.disconnect(true); WiFi.mode(WIFI_OFF); fhCarouselShowToast("WiFi Off"); break;
      case 3: fhCarouselShowToast("Rebooting..."); delay(120); ESP.restart(); break;
    }
  }

  fhForceRedraw = true;
  fhCarouselEmitUi(src);
}

// ---------- PRG Button (GPIO 0) ----------
static void serviceButton() {
  static bool raw = HIGH, stable = HIGH, held5 = false, heldBack = false;
  static uint32_t changed = 0, downAt = 0;
  uint32_t now = millis();
  bool r = digitalRead(FH_BUTTON);
  if (r != raw) { raw = r; changed = now; }
  if (now - changed >= 35 && r != stable) {
    stable = r;
    if (stable == LOW) {
      downAt = now;
      held5 = false;
      heldBack = false;
    } else if (!held5 && !heldBack) {
      uint32_t heldMs = now - downAt;
      if (heldMs >= 600) {
        fhCarouselSelect("board");
      } else {
        fhCarouselStep(1, "board");
      }
    }
  }
  if (stable == LOW && !heldBack && !held5 && fhInSub && (now - downAt >= 2400)) {
    heldBack = true;
    fhCarouselBack("board");
  }
  if (stable == LOW && !held5 && (now - downAt >= 5000)) {
    held5 = true;
    fieldhubStopAll();
    cliIO.sendCtrlLine("@FH:EVENT:{\"type\":\"wd_stop\"}");
    fhInSub = false;
    fhSubIdx = 0;
    fhTelView = false;
    fhCarouselShowToast("Emergency Stop");
    fhCarouselEmitUi("board");
  }
}

// ---------- SSD1306 Rendering ----------
static void drawCardAt(const FhCard& card, int dx) {
  int iconX = (128 - FH_ICON_W) / 2 + dx;
  fhOled.drawXBMP(iconX, 15, FH_ICON_W, FH_ICON_H, card.icon);

  String lbl = card.label;
  fhOled.setFont(u8g2_font_7x13B_tf);
  int w = fhOled.getStrWidth(lbl.c_str());
  if (w > 118) {
    fhOled.setFont(u8g2_font_6x10_tf);
    while (lbl.length() > 3 && fhOled.getStrWidth(lbl.c_str()) > 118) {
      lbl.remove(lbl.length() - 1);
    }
    w = fhOled.getStrWidth(lbl.c_str());
  }
  int textX = (128 - w) / 2 + dx;
  fhOled.drawStr(textX, 50, lbl.c_str());
}

static void drawTelemetryView() {
  fhOled.clearBuffer();
  fhOled.setDrawColor(1);
  fhOled.setFont(u8g2_font_6x10_tf);
  fhOled.drawStr(0, 9, "FIELDHUB STATUS");
  #ifdef HAS_BATTERY
    if (battery_obj.battery_level >= 0) {
      String bat = String(battery_obj.battery_level) + "%";
      fhOled.drawStr(128 - fhOled.getStrWidth(bat.c_str()), 9, bat.c_str());
    }
  #endif
  fhOled.drawHLine(0, 11, 128);

  String r1 = fieldhubIsBleSuspended() ? "BT scan active"
              : (cliIO.linked ? "BLE: Phone Linked" : "BLE: Advertising");
  fhOled.drawStr(0, 22, r1.substring(0, 21).c_str());

  String r2 = "GPS: --";
  #ifdef HAS_GPS
    if (gps_obj.getFixStatus()) r2 = "GPS: Fix " + String(gps_obj.getNumSats()) + " sat";
    else if (gps_obj.getGpsModuleStatus()) r2 = "GPS: Searching";
  #endif
  if (fhPhoneWdActive) r2 = "GPS: Phone Wardrive";
  fhOled.drawStr(0, 33, r2.substring(0, 21).c_str());

  String r3 = netSummary();
  fhOled.drawStr(0, 44, r3.substring(0, 21).c_str());

  uint32_t usedKb = (uint32_t)(LittleFS.usedBytes() / 1024ULL);
  String r4 = "FS:" + String(usedKb) + "K Prot:" + String((unsigned)ouiProtectedCount());
  fhOled.drawStr(0, 54, r4.substring(0, 21).c_str());

  fhOled.setFont(u8g2_font_5x8_tf);
  fhOled.drawStr(0, 63, "Tap PRG to return");
  fhOled.sendBuffer();
}

static void drawCarousel() {
  if (fhTelView) {
    drawTelemetryView();
    return;
  }

  uint32_t now = millis();
  FhCard cur = buildCurrentCard();

  fhOled.clearBuffer();
  fhOled.setDrawColor(1);

  // 1. Center animated icon + label stage (y = 13..52)
  if (fhAnimActive) {
    uint32_t elapsed = now - fhAnimStartMs;
    if (elapsed >= FH_ANIM_MS) {
      fhAnimActive = false;
      drawCardAt(cur, 0);
    } else {
      float t = (float)elapsed / (float)FH_ANIM_MS;
      float inv = 1.0f - t;
      float ease = 1.0f - (inv * inv * inv); // smooth cubic ease-out
      int shift = (int)(128.0f * ease);
      int oldDx = -fhAnimDir * shift;
      int newDx = fhAnimDir * (128 - shift);
      drawCardAt(fhPrevCard, oldDx);
      drawCardAt(cur, newDx);
    }
  } else {
    drawCardAt(cur, 0);
    // Subtle navigation chevrons when settled
    fhOled.setFont(u8g2_font_6x10_tf);
    fhOled.drawStr(1, 31, "<");
    fhOled.drawStr(121, 31, ">");
  }

  // 2. Top status header bar (drawn on top with black mask so slides never bleed)
  fhOled.setDrawColor(0);
  fhOled.drawBox(0, 0, 128, 12);
  fhOled.setDrawColor(1);
  fhOled.setFont(u8g2_font_6x10_tf);

  String hdr = fhInSub ? (String("> ") + FH_CATS[fhCatIdx].label) : String("FIELDHUB");
  if (hdr.length() > 13) hdr = hdr.substring(0, 13);
  fhOled.drawStr(0, 9, hdr.c_str());

  String right = "";
  if (fieldhubIsBleSuspended()) right += "BT ";
  else if (cliIO.linked) right += "* ";
  #ifdef HAS_BATTERY
    if (battery_obj.battery_level >= 0) right += String(battery_obj.battery_level) + "%";
  #endif
  if (right.length()) {
    fhOled.drawStr(128 - fhOled.getStrWidth(right.c_str()), 9, right.c_str());
  }
  fhOled.drawHLine(0, 11, 128);

  // 3. Bottom live strip / inverted toast banner (y = 53..63)
  bool showToast = (now < fhToastUntil && fhToastText.length() > 0);
  if (showToast) {
    fhOled.setDrawColor(1);
    fhOled.drawBox(0, 53, 128, 11);
    fhOled.setDrawColor(0);
    fhOled.setFont(u8g2_font_6x10_tf);
    String t = fhToastText.substring(0, 21);
    int tw = fhOled.getStrWidth(t.c_str());
    fhOled.drawStr((128 - tw) / 2, 62, t.c_str());
    fhOled.setDrawColor(1);
  } else {
    fhOled.setDrawColor(0);
    fhOled.drawBox(0, 53, 128, 11);
    fhOled.setDrawColor(1);
    fhOled.drawHLine(0, 53, 128);
    fhOled.setFont(u8g2_font_5x8_tf);

    String foot = fieldhubIsDownloadActive()
        ? ("Downloading " + String(fieldhubDownloadPercent()) + "%")
        : cur.subLine;
    int idx = fhInSub ? (fhSubIdx + 1) : (fhCatIdx + 1);
    int tot = fhInSub ? getSubItemCount(fhCatIdx) : CAT_COUNT;
    String pg = String(idx) + "/" + String(tot);
    int pgW = fhOled.getStrWidth(pg.c_str());
    int maxFootChars = (124 - pgW) / 5;
    if ((int)foot.length() > maxFootChars && maxFootChars > 2) {
      foot = foot.substring(0, maxFootChars);
    }
    fhOled.drawStr(1, 62, foot.c_str());
    fhOled.drawStr(127 - pgW, 62, pg.c_str());
  }

  fhOled.sendBuffer();
}

void fhCarouselBegin() {
  pinMode(FH_BUTTON, INPUT_PULLUP);
  pinMode(FH_VEXT, OUTPUT);
  digitalWrite(FH_VEXT, LOW);
  delay(80);
  fhOled.begin();
  fhForceRedraw = true;
  drawCarousel();
}

void fhCarouselService() {
  static uint32_t lastDraw = 0;
  uint32_t now = millis();

  serviceButton();

  uint32_t interval = fhAnimActive ? 25 : 350;
  if (fhForceRedraw || (now - lastDraw >= interval)) {
    fhForceRedraw = false;
    lastDraw = now;
    drawCarousel();
  }
}
