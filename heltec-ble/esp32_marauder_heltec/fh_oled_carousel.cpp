#include "fh_oled_carousel.h"
#include "fh_portal_sync.h"
#include "fh_canbus.h"
#include "fh_wifi_bridge.h"
#include "fh_watchlist.h"
#include "fh_flock_alarm.h"
#include "oled_icons.h"
#include "oui_db.h"
#include "configs.h"
#include "cli_io.h"
#include "net.h"
#include "WiFiScan.h"
#include "fieldhub_heltec_ui.h"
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

#include <Wire.h>
#include <U8g2lib.h>
#include <LittleFS.h>
#include <WiFi.h>

extern WiFiScan wifi_scan_obj;
extern EvilPortal evil_portal_obj;
extern LinkedList<AccessPoint>* access_points;
extern LinkedList<Station>* stations;
extern LinkedList<BleDevice>* ble_devices;
extern LinkedList<AirTag>* airtags;
extern LinkedList<IPAddress>* ipList;
extern LinkedList<ProbeReqSsid>* probe_req_ssids;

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
extern String fieldhubFocusedTarget();
extern void fieldhubSaveStealth(bool enabled);
extern bool fieldhubIsSessionAuthed();
extern String fieldhubAuthPin();

static constexpr int FH_OLED_SDA = 17, FH_OLED_SCL = 18, FH_OLED_RST = 21;
static constexpr int FH_VEXT = 36;
static constexpr int FH_BUTTON = 0;
static constexpr uint32_t FH_ANIM_MS = 180;
static constexpr uint32_t FH_AUTO_STATUS_MS = 3000;
static constexpr uint32_t FH_CAN_PINOUT_MS = 12000;
static constexpr uint32_t FH_AUTH_ALERT_MS = 3500;

static U8G2_SSD1306_128X64_NONAME_F_HW_I2C fhOled(U8G2_R0, FH_OLED_RST, FH_OLED_SCL, FH_OLED_SDA);

enum FhCat : int {
  CAT_WARDRIVER = 0,
  CAT_WIFI = 1,
  CAT_BLUETOOTH = 2,
  CAT_PORTALS = 3,
  CAT_LORA = 4,
  CAT_MACS = 5,
  CAT_MACROS = 6,
  CAT_CANBUS = 7,
  CAT_SYSTEM = 8,
  CAT_COUNT = 9
};

struct FhCatMeta {
  const char* id;
  const char* label;
  const char* iconId;
  const uint8_t* icon;
  int androidTab; // 0=Console, 1=Map, 2=LoRa RNS, 3=Captures, 4=System
};

static const FhCatMeta FH_CATS[CAT_COUNT] = {
  { "wardriver", "WarDriver",  "wardriver", ICON_WARDRIVER, 0 },
  { "wifi",      "WiFi",       "wifi",      ICON_WIFI,      0 },
  { "bluetooth", "Bluetooth",  "bluetooth", ICON_BLUETOOTH, 0 },
  { "portals",   "Portals",    "portal",    ICON_PORTAL,    0 },
  { "lora",      "LoRa RNS",   "lora",      ICON_LORA,      2 },
  { "macs",      "MAC Lookup", "mac",       ICON_MAC,       0 },
  { "macros",    "Macros",     "macro",     ICON_MACRO,     0 },
  { "canbus",    "CANBus",     "canbus",    ICON_CANBUS,    0 },
  { "system",    "System",     "system",    ICON_SYSTEM,    4 },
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
static bool fhStatusView = true;       // Auto-returns here 3s after last menu activity
static bool fhCanPinoutView = false;   // Full-screen CANH/CANL pinout card
static uint32_t fhLastActivityMs = 0;
static bool fhPhoneWdActive = false;
static bool fhStealthMode = false;
static bool fhPowerSaved = false;
static bool fhOledPresent = false;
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

// MAJOR 4/4 Auth Packet Capture Alert state
static String fhAuthSsid = "";
static String fhAuthBssid = "";
static uint32_t fhAuthTotal = 0;
static uint32_t fhAuthAlertUntil = 0;

// Cached MAC lookup entries for OLED browsing
static constexpr int FH_MAX_MAC_VIEW = 16;
static FhMacSnapshot fhMacItems[FH_MAX_MAC_VIEW];
static int fhMacCount = 0;

static bool transportLinked() {
  return (cliIO.linked && !fieldhubIsBleSuspended()) || fhWifiBridgeClientConnected();
}

static String formatMacBytes(const uint8_t m[6]) {
  char buf[18];
  snprintf(buf, sizeof(buf), "%02X:%02X:%02X:%02X:%02X:%02X",
           m[0], m[1], m[2], m[3], m[4], m[5]);
  return String(buf);
}

static void markUiActivity(bool wakeCarousel = true) {
  fhLastActivityMs = millis();
  if (wakeCarousel) {
    fhStatusView = false;
    fhCanPinoutView = false;
  }
  if (fhPowerSaved) {
    fhOled.setPowerSave(0);
    fhPowerSaved = false;
  }
  fhForceRedraw = true;
}

// ---------- Smooth Zero-Overlap Boot Animation ("2FA" -> "Automation" -> All-At-Once "AUTOMATION") ----------
static void drawBootCharAt(int x, int y, char ch) {
  char buf[2] = {ch, '\0'};
  fhOled.drawStr(x, y, buf);
}

static void playBootAnimation() {
  // 10 chars * 12px = 120px fits inside 128px with 4px left/right margins
  fhOled.setFont(u8g2_font_profont22_tr);
  fhOled.setFontRefHeightExtendedText();
  fhOled.setDrawColor(1);
  fhOled.setMaxClipWindow();

  const int charW = 12;
  const int startX = 4;
  const int baseY = 40;
  const char* lowerWord = "Automation";
  const char* upperWord = "AUTOMATION";

  // --- PHASE 1: "2FA" slides cleanly from right to startX ---
  for (int x = 128; x >= startX; x -= 8) {
    int drawX = (x < startX) ? startX : x;
    fhOled.clearBuffer();
    fhOled.drawStr(drawX, baseY, "2FA");
    fhOled.sendBuffer();
    delay(12);
  }
  fhOled.clearBuffer();
  fhOled.drawStr(startX, baseY, "2FA");
  fhOled.sendBuffer();
  delay(180);

  // --- PHASE 2A: "utomation" slides smoothly from right and docks flush onto 'A' ---
  int twoX = startX;
  int fX   = startX + charW;
  const int aDockX = startX + (2 * charW);
  const int utoDockX = startX + (3 * charW);

  for (int utoX = 128; utoX > utoDockX; ) {
    utoX -= 8;
    if (utoX < utoDockX) utoX = utoDockX;
    fhOled.clearBuffer();
    drawBootCharAt(twoX, baseY, '2');
    drawBootCharAt(fX, baseY, 'F');
    drawBootCharAt(aDockX, baseY, 'A');
    fhOled.drawStr(utoX, baseY, "utomation");
    fhOled.sendBuffer();
    delay(12);
  }

  // --- PHASE 2B: Hit 1 — Solid "Automation" drives into 'F', launching '2' cleanly off-screen left ---
  int autoX = aDockX;
  for (int step = 0; step < 3; step++) {
    autoX -= 3;
    if (fX > autoX - charW) fX = autoX - charW;
    twoX -= 10;
    if (twoX > fX - charW) twoX = fX - charW;

    fhOled.clearBuffer();
    if (twoX > -charW) drawBootCharAt(twoX, baseY, '2');
    drawBootCharAt(fX, baseY, 'F');
    fhOled.drawStr(autoX, baseY, lowerWord);
    fhOled.sendBuffer();
    delay(14);
  }

  // Wind-up pullback: "Automation" pulls back cleanly while 'F' settles and '2' exits left
  for (int step = 0; step < 4; step++) {
    autoX += 4;
    if (fX < startX + charW) fX += 2;
    if (fX > startX + charW) fX = startX + charW;
    if (twoX > -charW - 4) twoX -= 10;

    fhOled.clearBuffer();
    if (twoX > -charW) drawBootCharAt(twoX, baseY, '2');
    drawBootCharAt(fX, baseY, 'F');
    fhOled.drawStr(autoX, baseY, lowerWord);
    fhOled.sendBuffer();
    delay(14);
  }

  // --- PHASE 2C: Hit 2 — "Automation" drives smoothly to startX, knocking 'F' strictly ahead with zero overlap ---
  while (autoX > startX || fX > -charW) {
    if (autoX > startX) {
      autoX -= 5;
      if (autoX < startX) autoX = startX;
    }
    if (autoX <= fX + charW) {
      int pushed = fX - 9;
      int nonOverlap = autoX - charW;
      fX = (pushed < nonOverlap) ? pushed : nonOverlap;
    } else if (fX < startX + charW && fX > -charW) {
      fX -= 10;
    }

    fhOled.clearBuffer();
    if (fX > -charW) drawBootCharAt(fX, baseY, 'F');
    fhOled.drawStr(autoX, baseY, lowerWord);
    fhOled.sendBuffer();
    delay(14);
  }

  // --- PHASE 3: Clean hold on "Automation" ---
  fhOled.clearBuffer();
  fhOled.drawStr(startX, baseY, lowerWord);
  fhOled.sendBuffer();
  delay(400);

  // --- PHASE 4: Simultaneous all-at-once alternating vertical wipe ("Automation" -> "AUTOMATION") ---
  const int steps = 12;
  const int travel = 26;
  for (int s = 0; s <= steps; s++) {
    fhOled.clearBuffer();
    // Anchor 'A' cleanly in column 0
    fhOled.setMaxClipWindow();
    drawBootCharAt(startX, baseY, 'A');

    // Clip vertical text band so all 9 columns swap simultaneously without bleed
    fhOled.setClipWindow(startX + charW, 14, 128, 52);
    const int delta = (travel * s) / steps;
    for (int i = 1; i < 10; i++) {
      const int colX = startX + (i * charW);
      const bool fromTop = (i % 2 == 1);
      int outY, inY;
      if (fromTop) {
        outY = baseY + delta;
        inY  = (baseY - travel) + delta;
      } else {
        outY = baseY - delta;
        inY  = (baseY + travel) - delta;
      }
      drawBootCharAt(colX, outY, lowerWord[i]);
      drawBootCharAt(colX, inY, upperWord[i]);
    }
    fhOled.setMaxClipWindow();
    fhOled.sendBuffer();
    delay(16);
  }

  // --- PHASE 5: Hold crisp "AUTOMATION", then clear into live UI ---
  fhOled.clearBuffer();
  fhOled.drawStr(startX, baseY, upperWord);
  fhOled.sendBuffer();
  delay(950);

  fhOled.setMaxClipWindow();
  fhOled.setFontRefHeightText();
  fhOled.clearBuffer();
  fhOled.sendBuffer();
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
    case CAT_WIFI:      return 10;
    case CAT_BLUETOOTH: return 9;
    case CAT_PORTALS: {
      int n = evil_portal_obj.html_files ? evil_portal_obj.html_files->size() : 0;
      return 1 + n + 1;
    }
    case CAT_LORA:      return 4;
    case CAT_MACS:      return fhMacCount + 2;
    case CAT_MACROS:    return 7;
    case CAT_CANBUS:    return 8;
    case CAT_SYSTEM:    return 6;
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
      case 4: c.icon = ICON_SHIELD;c.iconId = "shield";c.label = "Auth Sniff";   c.subLine = "sniffpmkid (4/4)"; break;
      case 5: c.icon = ICON_RADAR; c.iconId = "radar"; c.label = "CSI Motion";   c.subLine = "csimotion"; break;
      case 6: c.icon = ICON_MACRO; c.iconId = "macro"; c.label = "M:QuickRecon"; c.subLine = "Macro slot 1"; break;
      case 7: c.icon = ICON_MACRO; c.iconId = "macro"; c.label = "M:ProbeSniff"; c.subLine = "Macro slot 3"; break;
      case 8: c.icon = ICON_STOP;  c.iconId = "stop";  c.label = "Stop WiFi";    c.subLine = "stopscan"; break;
      default: c.icon = ICON_BACK; c.iconId = "back";  c.label = "< Back";       c.subLine = "Return to menu"; break;
    }
    return c;
  }

  if (cat == CAT_BLUETOOTH) {
    uint32_t t = fieldhubBtTimerSec();
    String dur = (t > 0) ? ("Live BLE (" + String(t) + "s)") : "Live BLE (Untimed)";
    switch (idx) {
      case 0: c.icon = ICON_BLUETOOTH; c.iconId = "bluetooth"; c.label = "Sniff BT";     c.subLine = dur; break;
      case 1: c.icon = ICON_RADAR;     c.iconId = "radar";     c.label = "Flock Sniff";  c.subLine = "BLE+WiFi Flock scan"; break;
      case 2: c.icon = ICON_RADAR;     c.iconId = "radar";     c.label = "AirTag Sniff"; c.subLine = "Tracker beacon scan"; break;
      case 3: c.icon = ICON_BLUETOOTH; c.iconId = "bluetooth"; c.label = "Flipper Sniff";c.subLine = "BLE device scan"; break;
      case 4: c.icon = ICON_SHIELD;    c.iconId = "shield";    c.label = "Skimmer Sniff";c.subLine = "Card skimmer check"; break;
      case 5: c.icon = ICON_RADAR;     c.iconId = "radar";     c.label = "RemoteID UAS"; c.subLine = "BLE+WiFi FAA rx"; break;
      case 6: c.icon = ICON_MACRO;     c.iconId = "macro";     c.label = "M:BT Sweep";   c.subLine = "Macro slot 4"; break;
      case 7: c.icon = ICON_STOP;      c.iconId = "stop";      c.label = "Stop BT";      c.subLine = "Stop BLE scanner"; break;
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
      case 1: c.icon = ICON_SHIELD;   c.iconId = "shield";   c.label = fhSentryEnabled() ? "Sentry: ON" : "Sentry: OFF"; c.subLine = "915MHz alert push"; break;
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

  if (cat == CAT_CANBUS) {
    switch (idx) {
      case 0: c.icon = ICON_CANBUS; c.iconId = "canbus"; c.label = "Wiring Pins";  c.subLine = "CANH:Pin4 CANL:Pin6"; break;
      case 1: c.icon = ICON_PLAY;   c.iconId = "play";   c.label = "Sniff 500k";   c.subLine = "Listen-Only OBD-II"; break;
      case 2: c.icon = ICON_PLAY;   c.iconId = "play";   c.label = "Sniff 250k";   c.subLine = "Listen-Only 250kbps"; break;
      case 3: c.icon = ICON_PLAY;   c.iconId = "play";   c.label = "Sniff 125k";   c.subLine = "Listen-Only 125kbps"; break;
      case 4: c.icon = ICON_PLAY;   c.iconId = "play";   c.label = "Sniff 1M";     c.subLine = "Listen-Only 1000kbps"; break;
      case 5: c.icon = ICON_RADAR;  c.iconId = "radar";  c.label = "OBD-II Read";  c.subLine = "Read-only Mode 01"; break;
      case 6: c.icon = ICON_STOP;   c.iconId = "stop";   c.label = "Stop CAN";     c.subLine = "Stop TWAI driver"; break;
      default: c.icon = ICON_BACK;  c.iconId = "back";   c.label = "< Back";       c.subLine = "Return to menu"; break;
    }
    return c;
  }

  // CAT_SYSTEM
  switch (idx) {
    case 0: c.icon = ICON_SYSTEM; c.iconId = "system"; c.label = "Status View"; c.subLine = "Live counters & GPS"; break;
    case 1: c.icon = ICON_SHIELD; c.iconId = "shield"; c.label = fhStealthMode ? "Stealth: ON" : "Stealth: OFF"; c.subLine = "Blank OLED after 3s"; break;
    case 2: c.icon = ICON_STOP;   c.iconId = "stop";   c.label = "Stop All";    c.subLine = "Halt active tasks"; break;
    case 3: c.icon = ICON_WIFI;   c.iconId = "wifi";   c.label = "WiFi Off";    c.subLine = "Power down WiFi"; break;
    case 4: c.icon = ICON_SYSTEM; c.iconId = "system"; c.label = "Reboot";      c.subLine = "Restart Heltec"; break;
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
    if (fhCatIdx == CAT_CANBUS) {
      c.subLine = fhCanIsActive() ? fhCanSummaryLine() : "CANH:Pin4 CANL:Pin6";
    } else if (fhPhoneWdActive) {
      c.subLine = "Phone GPS WD ON";
    } else if (fhPortalIsRunning()) {
      c.subLine = "Portal: " + fhPortalGetApName();
    } else if (fhWifiBridgeActive()) {
      c.subLine = "WiFi BT: " + fhWifiBridgeSsid();
    } else if (fieldhubIsBleSuspended()) {
      uint32_t rem = fieldhubBtRemainingSec();
      c.subLine = rem ? ("BLE back in " + String(rem) + "s") : "BT scan active";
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
  if (fhPowerSaved) {
    fhOled.setPowerSave(0);
    fhPowerSaved = false;
  }
  fhForceRedraw = true;
}

void fhCarouselTriggerAuthAlert(const String& ssid, const String& bssid, uint32_t totalComplete) {
  fhAuthSsid = ssid.length() ? ssid : String("<hidden>");
  fhAuthBssid = bssid;
  fhAuthTotal = totalComplete;
  fhAuthAlertUntil = millis() + FH_AUTH_ALERT_MS;
  fhStatusView = true;
  fhCanPinoutView = false;
  if (fhPowerSaved) {
    fhOled.setPowerSave(0);
    fhPowerSaved = false;
  }
  fhForceRedraw = true;
}

void fhCarouselShowCanPinout() {
  fhCanPinoutView = true;
  fhStatusView = false;
  fhLastActivityMs = millis();
  if (fhPowerSaved) {
    fhOled.setPowerSave(0);
    fhPowerSaved = false;
  }
  fhForceRedraw = true;
}

void fhCarouselSetPhoneWdState(bool active) {
  fhPhoneWdActive = active;
  fhCarouselShowToast(active ? "Phone WD ON" : "Phone WD OFF", 1800);
  fhCarouselEmitUi("app");
}

void fhCarouselSetStealth(bool enabled) {
  fhStealthMode = enabled;
  if (!enabled && fhPowerSaved) {
    fhOled.setPowerSave(0);
    fhPowerSaved = false;
  }
  fhLastActivityMs = millis();
  fhCarouselShowToast(enabled ? "Stealth OLED ON" : "Stealth OLED OFF", 1600);
  fhForceRedraw = true;
}

bool fhCarouselIsStealth() { return fhStealthMode; }

void fhCarouselForceRedraw() {
  fhForceRedraw = true;
}

void fhCarouselEmitUi(const char* src) {
  if (!transportLinked()) return;
  fhUiSeq++;
  FhCard cur = buildCurrentCard();
  const FhCatMeta& meta = FH_CATS[fhCatIdx];
  int subCount = getSubItemCount(fhCatIdx);

  String j = "@FH:UI:{";
  j += "\"seq\":" + String(fhUiSeq);
  j += ",\"src\":" + jsonStr(String(src ? src : "board"));
  j += ",\"cat\":" + String(fhCatIdx);
  j += ",\"catCount\":" + String(CAT_COUNT);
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
  j += ",\"telView\":" + String(fhStatusView ? "true" : "false");
  j += ",\"stealth\":" + String(fhStealthMode ? "true" : "false");
  j += ",\"toast\":" + jsonStr((millis() < fhToastUntil) ? fhToastText : String(""));
  j += "}";
  cliIO.sendCtrlLine(j);
}

void fhCarouselEmitTargets() {
  refreshMacSnapshot();
  if (!transportLinked()) return;

  String out = "@FH:TARGETS:{\"aps\":[";
  bool first = true;
  if (access_points) {
    int n = access_points->size();
    for (int i = 0; i < n && i < 24 && out.length() < 2600; i++) {
      AccessPoint ap = access_points->get(i);
      String mac = formatMacBytes(ap.bssid);
      MacIdentity id = ouiLookupBytes(ap.bssid);
      uint8_t authMask = (ap.has_msg_1 ? 1 : 0) + (ap.has_msg_2 ? 1 : 0) +
                         (ap.has_msg_3 ? 1 : 0) + (ap.has_msg_4 ? 1 : 0);
      out += String(first ? "" : ",") + "{\"i\":" + String(i) +
             ",\"mac\":" + jsonStr(mac) +
             ",\"ssid\":" + jsonStr(ap.essid) +
             ",\"ch\":" + String(ap.channel) +
             ",\"rssi\":" + String(ap.rssi) +
             ",\"vendor\":" + jsonStr(id.vendor) +
             ",\"model\":" + jsonStr(id.model) +
             ",\"cat\":" + jsonStr(id.category) +
             ",\"prot\":" + String(id.isProtected ? "true" : "false") +
             ",\"watch\":" + String(fhWatchMatches(mac, ap.essid) ? "true" : "false") +
             ",\"rand\":" + String(id.isRandomized ? "true" : "false") +
             ",\"auth\":" + String(authMask) +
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
             ",\"watch\":" + String(fhWatchMatches(mac, bd.name) ? "true" : "false") +
             ",\"rand\":" + String(id.isRandomized ? "true" : "false") + "}";
      first = false;
    }
  }
  out += "],\"oui\":" + ouiDbSummaryJson() + "}";
  cliIO.sendCtrlLine(out);
}

// Post-scan last-10 paged JSON across SSID/AP, Station/MAC, BLE, and LAN IP
void fhCarouselEmitScanResults() {
  if (!transportLinked()) return;

  // Build 13-channel Wi-Fi congestion histogram from discovered APs
  int chHist[13] = {0};
  if (access_points) {
    int n = access_points->size();
    for (int i = 0; i < n; i++) {
      uint8_t ch = access_points->get(i).channel;
      if (ch >= 1 && ch <= 13) chHist[ch - 1]++;
    }
  }

  String out = "@FH:SCAN_RESULTS:{\"aps\":[";
  bool first = true;
  if (access_points) {
    int n = access_points->size();
    int start = (n > 10) ? (n - 10) : 0;
    for (int i = n - 1; i >= start && out.length() < 2600; i--) {
      AccessPoint ap = access_points->get(i);
      String mac = formatMacBytes(ap.bssid);
      MacIdentity id = ouiLookupBytes(ap.bssid);
      uint8_t authCnt = (ap.has_msg_1 ? 1 : 0) + (ap.has_msg_2 ? 1 : 0) +
                        (ap.has_msg_3 ? 1 : 0) + (ap.has_msg_4 ? 1 : 0);
      out += String(first ? "" : ",") + "{\"i\":" + String(i) +
             ",\"mac\":" + jsonStr(mac) +
             ",\"ssid\":" + jsonStr(ap.essid) +
             ",\"ch\":" + String(ap.channel) +
             ",\"rssi\":" + String(ap.rssi) +
             ",\"vendor\":" + jsonStr(id.vendor) +
             ",\"model\":" + jsonStr(id.model) +
             ",\"cat\":" + jsonStr(id.category) +
             ",\"prot\":" + String(id.isProtected ? "true" : "false") +
             ",\"watch\":" + String(fhWatchMatches(mac, ap.essid) ? "true" : "false") +
             ",\"auth\":" + String(authCnt) +
             ",\"sel\":" + String(ap.selected ? "true" : "false") + "}";
      first = false;
    }
  }
  out += "],\"stas\":[";
  first = true;
  if (stations) {
    int n = stations->size();
    int start = (n > 10) ? (n - 10) : 0;
    for (int i = n - 1; i >= start && out.length() < 4200; i--) {
      Station st = stations->get(i);
      String mac = formatMacBytes(st.mac);
      MacIdentity id = ouiLookupBytes(st.mac);
      out += String(first ? "" : ",") + "{\"i\":" + String(i) +
             ",\"mac\":" + jsonStr(mac) +
             ",\"pkts\":" + String(st.packets) +
             ",\"apIdx\":" + String(st.ap) +
             ",\"vendor\":" + jsonStr(id.vendor) +
             ",\"model\":" + jsonStr(id.model) +
             ",\"cat\":" + jsonStr(id.category) +
             ",\"prot\":" + String(id.isProtected ? "true" : "false") +
             ",\"watch\":" + String(fhWatchMatches(mac, "") ? "true" : "false") +
             ",\"sel\":" + String(st.selected ? "true" : "false") + "}";
      first = false;
    }
  }
  out += "],\"ble\":[";
  first = true;
  if (ble_devices) {
    int n = ble_devices->size();
    int start = (n > 10) ? (n - 10) : 0;
    for (int i = n - 1; i >= start && out.length() < 5800; i--) {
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
             ",\"watch\":" + String(fhWatchMatches(mac, bd.name) ? "true" : "false") + "}";
      first = false;
    }
  }
  out += "],\"ips\":[";
  first = true;
  if (ipList) {
    int n = ipList->size();
    int start = (n > 10) ? (n - 10) : 0;
    for (int i = n - 1; i >= start && out.length() < 6600; i--) {
      IPAddress ip = ipList->get(i);
      out += String(first ? "" : ",") + "{\"i\":" + String(i) +
             ",\"ip\":" + jsonStr(ip.toString()) + "}";
      first = false;
    }
  }
  out += "],\"chHist\":[";
  for (int c = 0; c < 13; c++) {
    out += String(c ? "," : "") + String(chHist[c]);
  }
  out += "],\"focus\":" + jsonStr(fieldhubFocusedTarget()) + "}";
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

  markUiActivity(true);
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
  if (fhCanPinoutView) {
    markUiActivity(true);
    fhCarouselEmitUi(src);
    return;
  }
  if (fhStatusView) {
    markUiActivity(true);
    fhCarouselEmitUi(src);
    return;
  }
  markUiActivity(true);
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
  if (fhCanPinoutView) {
    markUiActivity(true);
    fhCarouselEmitUi(src);
    return;
  }
  if (fhStatusView) {
    markUiActivity(true);
    fhCarouselEmitUi(src);
    return;
  }
  markUiActivity(true);
  if (!fhInSub) {
    fhStatusView = true;
    fhCarouselEmitUi(src);
    return;
  }
  FhCard old = buildCurrentCard();
  fhInSub = false;
  fhSubIdx = 0;
  startSlideTransition(old, -1);
  fhCarouselEmitUi(src);
}

void fhCarouselSelect(const char* src) {
  if (fhCanPinoutView) {
    markUiActivity(true);
    fhCarouselEmitUi(src);
    return;
  }
  if (fhStatusView) {
    markUiActivity(true);
    fhCarouselEmitUi(src);
    return;
  }

  markUiActivity(true);

  if (!fhInSub) {
    FhCard old = buildCurrentCard();
    if (fhCatIdx == CAT_PORTALS) {
      evil_portal_obj.refreshHtmlFiles();
      fhPortalEmitJson();
    } else if (fhCatIdx == CAT_MACS) {
      refreshMacSnapshot();
      fhCarouselEmitTargets();
    } else if (fhCatIdx == CAT_CANBUS) {
      fhCanEmitJson();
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

  uint32_t btSec = fieldhubBtTimerSec();
  String durArg = (btSec > 0) ? (" --dur " + String(btSec)) : String("");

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
      case 4: fieldhubDispatchCli("sniffpmkid"); fhCarouselShowToast("Auth 4/4 Sniff"); break;
      case 5: fieldhubDispatchCli("csimotion"); fhCarouselShowToast("CSI Motion"); break;
      case 6: fieldhubRunMacro(0); fhCarouselShowToast("Macro: Recon"); break;
      case 7: fieldhubRunMacro(2); fhCarouselShowToast("Macro: Probes"); break;
      case 8: fieldhubStopAll(); fhCarouselShowToast("WiFi Stopped"); break;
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
      case 1: {
        bool next = !fhSentryEnabled();
        fhSentrySet(next, fhSentryPeer());
        fhCarouselShowToast(next ? "LoRa Sentry ON" : "LoRa Sentry OFF");
        fhWatchlistEmitJson();
        break;
      }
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
  } else if (fhCatIdx == CAT_CANBUS) {
    String err;
    switch (fhSubIdx) {
      case 0:
        fhCarouselShowCanPinout();
        fhCanEmitJson();
        break;
      case 1:
        if (fhCanStart(500, false, err)) fhCarouselShowToast("CAN 500k Listen");
        else fhCarouselShowToast(err.substring(0, 18));
        fhCanEmitJson();
        break;
      case 2:
        if (fhCanStart(250, false, err)) fhCarouselShowToast("CAN 250k Listen");
        else fhCarouselShowToast(err.substring(0, 18));
        fhCanEmitJson();
        break;
      case 3:
        if (fhCanStart(125, false, err)) fhCarouselShowToast("CAN 125k Listen");
        else fhCarouselShowToast(err.substring(0, 18));
        fhCanEmitJson();
        break;
      case 4:
        if (fhCanStart(1000, false, err)) fhCarouselShowToast("CAN 1M Listen");
        else fhCarouselShowToast(err.substring(0, 18));
        fhCanEmitJson();
        break;
      case 5:
        if (fhCanStart(500, true, err)) fhCarouselShowToast("OBD-II Read 500k");
        else fhCarouselShowToast(err.substring(0, 18));
        fhCanEmitJson();
        break;
      case 6:
        fhCanStop();
        fhCarouselShowToast("CAN Stopped");
        fhCanEmitJson();
        break;
    }
  } else if (fhCatIdx == CAT_SYSTEM) {
    switch (fhSubIdx) {
      case 0: fhStatusView = true; fhCanPinoutView = false; break;
      case 1:
        fhStealthMode = !fhStealthMode;
        fieldhubSaveStealth(fhStealthMode);
        fhCarouselShowToast(fhStealthMode ? "Stealth OLED ON" : "Stealth OLED OFF");
        break;
      case 2: fieldhubStopAll(); fhCarouselShowToast("Stopped All"); break;
      case 3: WiFi.disconnect(true); WiFi.mode(WIFI_OFF); fhCarouselShowToast("WiFi Off"); break;
      case 4: fhCarouselShowToast("Rebooting..."); delay(120); ESP.restart(); break;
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
      if (fhPowerSaved) {
        fhOled.setPowerSave(0);
        fhPowerSaved = false;
        fhLastActivityMs = now;
        fhForceRedraw = true;
      }
    } else if (!held5 && !heldBack) {
      if (!fieldhubIsSessionAuthed()) {
        fhCarouselShowToast("Enter PIN in APK", 1600);
        fhForceRedraw = true;
      } else if (fhFlockIsActive()) {
        // Quick PRG tap while Flock/LPRD alarm is active toggles LED+Sound Mute (OLED keeps flashing!)
        bool nextMute = !fhFlockIsMuted();
        fhFlockSetMuted(nextMute);
        fhForceRedraw = true;
      } else {
        uint32_t heldMs = now - downAt;
        if (heldMs >= 600) {
          fhCarouselSelect("board");
        } else {
          fhCarouselStep(1, "board");
        }
      }
    }
  }
  if (stable == LOW && !heldBack && !held5 && fhInSub && fieldhubIsSessionAuthed() && (now - downAt >= 2400)) {
    heldBack = true;
    fhCarouselBack("board");
  }
  if (stable == LOW && !held5 && (now - downAt >= 5000)) {
    held5 = true;
    fieldhubStopAll();
    cliIO.sendCtrlLine("@FH:EVENT:{\"type\":\"wd_stop\"}");
    fhInSub = false;
    fhSubIdx = 0;
    fhCanPinoutView = false;
    fhStatusView = true;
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

static void drawMajorAuthAlert(uint32_t now) {
  bool invert = ((now / 220) % 2) == 0;
  fhOled.clearBuffer();
  if (invert) {
    fhOled.setDrawColor(1);
    fhOled.drawBox(0, 0, 128, 64);
    fhOled.setDrawColor(0);
  } else {
    fhOled.setDrawColor(1);
    fhOled.drawFrame(0, 0, 128, 64);
    fhOled.drawFrame(2, 2, 124, 60);
  }

  fhOled.setFont(u8g2_font_7x13B_tf);
  const char* hdr = "4/4 AUTH CAPTURED!";
  int hw = fhOled.getStrWidth(hdr);
  fhOled.drawStr((128 - hw) / 2, 18, hdr);

  fhOled.setFont(u8g2_font_6x10_tf);
  String s1 = "AP: " + fhAuthSsid.substring(0, 17);
  fhOled.drawStr(4, 33, s1.c_str());

  String s2 = fhAuthBssid.substring(0, 19);
  fhOled.drawStr(4, 45, s2.c_str());

  String s3 = "ALL 4 PKTS OK (#" + String(fhAuthTotal) + ")";
  int s3w = fhOled.getStrWidth(s3.c_str());
  fhOled.drawStr((128 - s3w) / 2, 58, s3.c_str());

  fhOled.setDrawColor(1);
  fhOled.sendBuffer();
}

static void drawFlockProximityAlert(uint32_t now) {
  FhFlockSnapshot snap = fhFlockGetSnapshot();
  bool invert = ((now / 220) % 2) == 0;
  bool altHdr = ((now / 880) % 2) == 1;

  fhOled.clearBuffer();
  if (invert) {
    fhOled.setDrawColor(1);
    fhOled.drawBox(0, 0, 128, 64);
    fhOled.setDrawColor(0);
  } else {
    fhOled.setDrawColor(1);
    fhOled.drawFrame(0, 0, 128, 64);
    fhOled.drawFrame(2, 2, 124, 60);
  }

  // Flashing giant banner (ALWAYS flashes on OLED even when LED+Sound are muted!)
  fhOled.setFont(u8g2_font_7x13B_tf);
  bool isVehicle = (strstr(snap.kind, "CAR") != nullptr ||
                    strstr(snap.kind, "FLEET") != nullptr ||
                    strstr(snap.kind, "VIGILANT") != nullptr);
  const char* hdr = altHdr ? (isVehicle ? "!! CAR LPR !!" : "!! LPRD NEAR !!")
                           : "!! FLOCK !!";
  int hw = fhOled.getStrWidth(hdr);
  fhOled.drawStr((128 - hw) / 2, 17, hdr);

  // Unit classification + radio + RSSI
  fhOled.setFont(u8g2_font_6x10_tf);
  String line1 = String(snap.kind) + " " + String((int)snap.rssi) + "dB";
  if (line1.length() > 20) line1 = line1.substring(0, 20);
  int l1w = fhOled.getStrWidth(line1.c_str());
  fhOled.drawStr((128 - l1w) / 2, 30, line1.c_str());

  // Label or MAC address
  fhOled.setFont(u8g2_font_5x8_tf);
  String detail = String(snap.label);
  if (!detail.length() || detail == String(snap.mac)) {
    detail = String("[") + snap.radio + "] " + snap.mac;
  } else {
    detail = String("[") + snap.radio + "] " + detail;
  }
  if (detail.length() > 23) detail = detail.substring(0, 23);
  int dw = fhOled.getStrWidth(detail.c_str());
  fhOled.drawStr((128 - dw) / 2, 41, detail.c_str());

  // Signal proximity bar + countdown (with MUTE badge when LED/sound silenced)
  int pct = constrain(map((int)snap.rssi, -95, -35, 8, 100), 8, 100);
  fhOled.drawFrame(6, 46, 116, 6);
  int fillW = (112 * pct) / 100;
  if (fillW > 0) fhOled.drawBox(8, 48, fillW, 2);

  String foot = snap.muted
      ? ("MUTE(OLED) CLR:" + String((unsigned long)snap.remSec) + "s")
      : ("PRG:Mute  CLR:" + String((unsigned long)snap.remSec) + "s");
  int fw = fhOled.getStrWidth(foot.c_str());
  fhOled.drawStr((128 - fw) / 2, 61, foot.c_str());

  fhOled.setDrawColor(1);
  fhOled.sendBuffer();
}

static void drawCanPinoutView() {
  fhOled.clearBuffer();
  fhOled.setDrawColor(1);
  fhOled.setFont(u8g2_font_6x10_tf);
  fhOled.drawStr(0, 9, "CANBus WIRING (J3)");
  fhOled.drawHLine(0, 11, 128);

  fhOled.setFont(u8g2_font_6x10_tf);
  fhOled.drawStr(0, 23, "CANH -> XCVR -> Pin 4");
  fhOled.drawStr(0, 35, "CANL -> XCVR -> Pin 6");
  fhOled.drawStr(0, 46, "Pin 4=TX   Pin 6=RX");

  fhOled.setFont(u8g2_font_5x8_tf);
  fhOled.drawStr(0, 55, "3.3V XCVR: HVD230/TJA1051");
  fhOled.drawStr(0, 63, "Tap PRG:Back  CANable2 OK");
  fhOled.sendBuffer();
}

static void drawLiveStatusScreen(uint32_t now) {
  fhOled.clearBuffer();
  fhOled.setDrawColor(1);
  fhOled.setFont(u8g2_font_6x10_tf);

  // Header bar
  String hdr = "FIELDHUB";
  if (fhCanIsActive()) hdr = "CANBus";
  else if (wifi_scan_obj.fox_hunt_target.active) hdr = "FOXHUNT";
  else if (fhPortalIsRunning()) hdr = "PORTAL";
  else if (fhWifiBridgeActive()) hdr = "WIFI BT";
  else if (fhPhoneWdActive) hdr = "WARDRIVE";
  fhOled.drawStr(0, 9, hdr.c_str());

  String right = "";
  if (fhWifiBridgeClientConnected()) right += "W ";
  else if (fieldhubIsBleSuspended()) right += "BT ";
  else if (cliIO.linked) right += "* ";
  #ifdef HAS_BATTERY
    if (battery_obj.battery_level >= 0) right += String(battery_obj.battery_level) + "%";
  #endif
  if (right.length()) {
    fhOled.drawStr(128 - fhOled.getStrWidth(right.c_str()), 9, right.c_str());
  }
  fhOled.drawHLine(0, 11, 128);

  uint8_t mode = wifi_scan_obj.currentScanMode;
  int apCnt = access_points ? access_points->size() : 0;
  int staCnt = stations ? stations->size() : 0;
  int bleCnt = ble_devices ? ble_devices->size() : 0;
  int atCnt = airtags ? airtags->size() : 0;
  int ipCnt = ipList ? ipList->size() : 0;
  int prbCnt = probe_req_ssids ? probe_req_ssids->size() : 0;
  uint32_t auth4 = wifi_scan_obj.getCompleteEapol();

  // Case 1: Live Foxhunt RSSI bar gauge
  if (wifi_scan_obj.fox_hunt_target.active) {
    String tgt = wifi_scan_obj.fox_hunt_target.name;
    if (!tgt.length()) tgt = formatMacBytes(wifi_scan_obj.fox_hunt_target.mac);
    fhOled.drawStr(0, 22, ("Tgt:" + tgt).substring(0, 21).c_str());
    int rssi = wifi_scan_obj.fox_hunt_target.rssi;
    int pct = constrain(map(rssi, -100, -30, 0, 100), 0, 100);
    String rLine = "RSSI:" + String(rssi) + "dBm (" + String(pct) + "%)";
    fhOled.drawStr(0, 34, rLine.c_str());
    fhOled.drawFrame(2, 39, 124, 12);
    int fillW = (120 * pct) / 100;
    if (fillW > 0) fhOled.drawBox(4, 41, fillW, 8);
  }
  // Case 2: CAN Bus active
  else if (fhCanIsActive()) {
    String l1 = String(fhCanIsObdMode() ? "OBD-II " : "LISTEN ") + String(fhCanKbps()) + "kbps";
    String l2 = "IDs:" + String(fhCanUniqueCount()) + " FPS:" + String(fhCanFps());
    String l3 = "RX:" + String(fhCanRxTotal()) + " P4/6";
    String flt = fhCanFilterHex();
    String l4 = flt.length() ? ("Filter: 0x" + flt) : "CANH:Pin4 CANL:Pin6";
    fhOled.drawStr(0, 22, l1.substring(0, 21).c_str());
    fhOled.drawStr(0, 33, l2.substring(0, 21).c_str());
    fhOled.drawStr(0, 44, l3.substring(0, 21).c_str());
    fhOled.drawStr(0, 54, l4.substring(0, 21).c_str());
  }
  // Case 3: Active Bluetooth scan (Concurrent Live BLE or exclusive BT op)
  else if (fieldhubIsBleSuspended() || mode == BT_SCAN_ALL || mode == BT_SCAN_FLOCK ||
           mode == BT_SCAN_AIRTAG || mode == BT_SCAN_AIRTAG_MON || mode == BT_SCAN_FLIPPER ||
           mode == BT_SCAN_SKIMMERS || mode == BT_SCAN_IBEACON || mode == BT_SCAN_RAYBAN ||
           mode == BT_SCAN_ANALYZER || mode == REMOTE_ID_SCAN_ALL || mode == REMOTE_ID_SCAN_TARGET) {
    String lbl = fieldhubActiveScanLabel();
    if (!lbl.length()) lbl = "BT Scan";
    fhOled.drawStr(0, 22, ("Scan: " + lbl).substring(0, 21).c_str());
    String l2 = "BT:" + String(bleCnt) + " Flk:" + String(wifi_scan_obj.flock_devices) +
                " Tag:" + String(atCnt);
    fhOled.drawStr(0, 33, l2.substring(0, 21).c_str());
    uint32_t rem = fieldhubBtRemainingSec();
    String l3;
    if (fieldhubIsBleSuspended()) {
      l3 = rem > 0 ? ("BLE back in: " + String(rem) + "s") : "BT op active (Hold 5s)";
    } else if (rem > 0) {
      l3 = "Live BLE (" + String(rem) + "s left)";
    } else {
      l3 = cliIO.linked ? "Live BLE Link: OK" : "Live BLE (Untimed)";
    }
    String l4 = "UAS:" + String((unsigned)wifi_scan_obj.remoteIdCount()) + " Pkts:" + String(wifi_scan_obj.bt_frames);
    fhOled.drawStr(0, 44, l3.substring(0, 21).c_str());
    fhOled.drawStr(0, 54, l4.substring(0, 21).c_str());
  }
  // Case 4: Auth / EAPOL capture
  else if (mode == WIFI_SCAN_EAPOL || mode == WIFI_SCAN_ACTIVE_EAPOL || mode == WIFI_SCAN_ACTIVE_LIST_EAPOL) {
    fhOled.drawStr(0, 22, "AUTH / EAPOL SNIFF");
    String l2 = "Auth:" + String(wifi_scan_obj.eapol_frames) + " 4/4:" + String(auth4);
    String l3 = "APs:" + String(apCnt) + " STAs:" + String(staCnt);
    String l4 = "Ch:" + String(wifi_scan_obj.set_channel) + " Mgmt:" + String(wifi_scan_obj.mgmt_frames);
    fhOled.drawStr(0, 33, l2.substring(0, 21).c_str());
    fhOled.drawStr(0, 44, l3.substring(0, 21).c_str());
    fhOled.drawStr(0, 54, l4.substring(0, 21).c_str());
  }
  // Case 5: Probe Request Sniff
  else if (mode == WIFI_SCAN_PROBE) {
    fhOled.drawStr(0, 22, "PROBE REQUEST SNIFF");
    String l2 = "SSIDs:" + String(prbCnt) + " Req:" + String(wifi_scan_obj.req_frames);
    String l3 = "APs:" + String(apCnt) + " STAs:" + String(staCnt);
    String l4 = "Ch:" + String(wifi_scan_obj.set_channel) + " Mgmt:" + String(wifi_scan_obj.mgmt_frames);
    fhOled.drawStr(0, 33, l2.substring(0, 21).c_str());
    fhOled.drawStr(0, 44, l3.substring(0, 21).c_str());
    fhOled.drawStr(0, 54, l4.substring(0, 21).c_str());
  }
  // Case 6: Packet Monitor / Raw / Deauth Monitor
  else if (mode == WIFI_SCAN_RAW_CAPTURE || mode == WIFI_PACKET_MONITOR ||
           mode == WIFI_SCAN_DEAUTH || mode == WIFI_SCAN_PACKET_RATE) {
    fhOled.drawStr(0, 22, ("Scan: " + fieldhubActiveScanLabel()).substring(0, 21).c_str());
    String l2 = "Mgmt:" + String(wifi_scan_obj.mgmt_frames) + " Dat:" + String(wifi_scan_obj.data_frames);
    String l3 = "Bcn:" + String(wifi_scan_obj.beacon_frames) + " Dea:" + String(wifi_scan_obj.deauth_frames);
    String l4 = "Auth:" + String(wifi_scan_obj.eapol_frames) + " 4/4:" + String(auth4);
    fhOled.drawStr(0, 33, l2.substring(0, 21).c_str());
    fhOled.drawStr(0, 44, l3.substring(0, 21).c_str());
    fhOled.drawStr(0, 54, l4.substring(0, 21).c_str());
  }
  // Case 7: LAN Scan (Ping / ARP / Port)
  else if (mode == WIFI_PING_SCAN || mode == WIFI_ARP_SCAN || mode == WIFI_PORT_SCAN_ALL) {
    fhOled.drawStr(0, 22, ("LAN: " + fieldhubActiveScanLabel()).substring(0, 21).c_str());
    String l2 = "Hosts/IPs: " + String(ipCnt);
    String l3 = "IP:" + (WiFi.status() == WL_CONNECTED ? WiFi.localIP().toString() : String("--"));
    String l4 = "Res:" + String(wifi_scan_obj.network_scan_result_count);
    fhOled.drawStr(0, 33, l2.substring(0, 21).c_str());
    fhOled.drawStr(0, 44, l3.substring(0, 21).c_str());
    fhOled.drawStr(0, 54, l4.substring(0, 21).c_str());
  }
  // Case 8: Portal Active
  else if (fhPortalIsRunning()) {
    fhOled.drawStr(0, 22, ("AP: " + fhPortalGetApName()).substring(0, 21).c_str());
    fhOled.drawStr(0, 33, ("HTML:" + fhPortalGetActiveFile()).substring(0, 21).c_str());
    fhOled.drawStr(0, 44, "WiFi tools paused");
    fhOled.drawStr(0, 54, netSummary().substring(0, 21).c_str());
  }
  // Case 9: Active Wi-Fi scan / Wardrive / Beacon / CSI
  else if (mode != WIFI_SCAN_OFF || fhPhoneWdActive) {
    String lbl = fhPhoneWdActive ? "Phone GPS Wardrive" : fieldhubActiveScanLabel();
    fhOled.drawStr(0, 22, ("Run: " + lbl).substring(0, 21).c_str());
    String l2 = "AP:" + String(apCnt) + " STA:" + String(staCnt) + " Ch:" + String(wifi_scan_obj.set_channel);
    String l3 = "Bcn:" + String(wifi_scan_obj.beacon_frames) + " 4/4:" + String(auth4);
    String l4 = netSummary();
    #ifdef HAS_GPS
      if (!fhPhoneWdActive && gps_obj.getFixStatus()) l4 = "GPS Fix " + String(gps_obj.getNumSats()) + " sat";
    #endif
    fhOled.drawStr(0, 33, l2.substring(0, 21).c_str());
    fhOled.drawStr(0, 44, l3.substring(0, 21).c_str());
    fhOled.drawStr(0, 54, l4.substring(0, 21).c_str());
  }
  // Case 10: Idle Status Summary
  else {
    String l1 = cliIO.linked ? "IDLE  BLE:Linked" : "IDLE  BLE:Ready";
    String l2 = "AP:" + String(apCnt) + " BT:" + String(bleCnt) + " IP:" + String(ipCnt);
    String l3 = "4/4:" + String(auth4) + " Prb:" + String(prbCnt) + " Flk:" + String(wifi_scan_obj.flock_devices);
    String foc = fieldhubFocusedTarget();
    String l4 = foc.length() ? ("Focus:" + foc) : (netSummary() + " P:" + String((unsigned)ouiProtectedCount()));
    fhOled.drawStr(0, 22, l1.substring(0, 21).c_str());
    fhOled.drawStr(0, 33, l2.substring(0, 21).c_str());
    fhOled.drawStr(0, 44, l3.substring(0, 21).c_str());
    fhOled.drawStr(0, 54, l4.substring(0, 21).c_str());
  }

  // Bottom bar: toast or prompt
  bool showToast = (now < fhToastUntil && fhToastText.length() > 0);
  if (showToast) {
    fhOled.setDrawColor(1);
    fhOled.drawBox(0, 55, 128, 9);
    fhOled.setDrawColor(0);
    fhOled.setFont(u8g2_font_5x8_tf);
    String t = fhToastText.substring(0, 24);
    int tw = fhOled.getStrWidth(t.c_str());
    fhOled.drawStr((128 - tw) / 2, 63, t.c_str());
    fhOled.setDrawColor(1);
  } else {
    fhOled.setFont(u8g2_font_5x8_tf);
    String foot = fieldhubIsDownloadActive()
        ? ("Downloading " + String(fieldhubDownloadPercent()) + "%")
        : "Tap PRG:Menu  Hold 5s:Stop";
    fhOled.drawStr(0, 63, foot.substring(0, 25).c_str());
  }

  fhOled.sendBuffer();
}

static void drawPairingLockScreen(uint32_t now) {
  fhOled.clearBuffer();
  fhOled.setDrawColor(1);
  fhOled.setFont(u8g2_font_6x10_tf);
  fhOled.drawStr(0, 9, "PAIRING LOCK");

  String right = "";
  if (cliIO.linked) right += "* ";
  #ifdef HAS_BATTERY
    if (battery_obj.battery_level >= 0) right += String(battery_obj.battery_level) + "%";
  #endif
  if (right.length()) {
    fhOled.drawStr(128 - fhOled.getStrWidth(right.c_str()), 9, right.c_str());
  }
  fhOled.drawHLine(0, 11, 128);

  // Large framed 4-digit pairing PIN
  fhOled.drawRFrame(14, 16, 100, 32, 3);
  String pin = fieldhubAuthPin();
  String spaced = "";
  for (size_t i = 0; i < pin.length(); i++) {
    if (i > 0) spaced += ' ';
    spaced += pin[i];
  }
  fhOled.setFont(u8g2_font_profont22_tr);
  int pw = fhOled.getStrWidth(spaced.c_str());
  fhOled.drawStr((128 - pw) / 2, 40, spaced.c_str());

  // Footer: wrong-PIN toast or waiting prompt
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
    fhOled.setFont(u8g2_font_5x8_tf);
    const char* msg = cliIO.linked ? "Enter 4-digit PIN in APK" : "Waiting for APK (BLE)...";
    int mw = fhOled.getStrWidth(msg);
    fhOled.drawStr((128 - mw) / 2, 62, msg);
  }

  fhOled.sendBuffer();
}

static void drawCarousel() {
  if (!fhOledPresent) return;
  uint32_t now = millis();

  // Highest priority: MAJOR 4/4 Auth Capture Alert
  if (now < fhAuthAlertUntil) {
    drawMajorAuthAlert(now);
    return;
  }

  // Next highest priority: Active FLOCK / ALPR / LPRD Proximity Alarm (NEVER stops on mute!)
  if (fhFlockIsActive()) {
    drawFlockProximityAlert(now);
    return;
  }

  // Pairing Lock: sit idle showing random 4-digit auth code until APK passes it
  if (!fieldhubIsSessionAuthed()) {
    drawPairingLockScreen(now);
    return;
  }

  if (fhCanPinoutView) {
    drawCanPinoutView();
    return;
  }

  if (fhStatusView) {
    drawLiveStatusScreen(now);
    return;
  }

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
      float ease = 1.0f - (inv * inv * inv);
      int shift = (int)(128.0f * ease);
      int oldDx = -fhAnimDir * shift;
      int newDx = fhAnimDir * (128 - shift);
      drawCardAt(fhPrevCard, oldDx);
      drawCardAt(cur, newDx);
    }
  } else {
    drawCardAt(cur, 0);
    fhOled.setFont(u8g2_font_6x10_tf);
    fhOled.drawStr(1, 31, "<");
    fhOled.drawStr(121, 31, ">");
  }

  // 2. Top status header bar
  fhOled.setDrawColor(0);
  fhOled.drawBox(0, 0, 128, 12);
  fhOled.setDrawColor(1);
  fhOled.setFont(u8g2_font_6x10_tf);

  String hdr = fhInSub ? (String("> ") + FH_CATS[fhCatIdx].label) : String("FIELDHUB");
  if (hdr.length() > 13) hdr = hdr.substring(0, 13);
  fhOled.drawStr(0, 9, hdr.c_str());

  String right = "";
  if (fhWifiBridgeClientConnected()) right += "W ";
  else if (fieldhubIsBleSuspended()) right += "BT ";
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
  delay(100);

  // Clean hardware reset pulse on OLED_RST before U8g2 initializes I2C (no premature Wire.begin)
  pinMode(FH_OLED_RST, OUTPUT);
  digitalWrite(FH_OLED_RST, HIGH);
  delay(10);
  digitalWrite(FH_OLED_RST, LOW);
  delay(20);
  digitalWrite(FH_OLED_RST, HIGH);
  delay(30);

  Wire.setTimeOut(15);
  fhOled.setBusClock(400000);
  fhOled.begin();

  Wire.beginTransmission(0x3C);
  uint8_t i2cErr = Wire.endTransmission();
  fhOledPresent = (i2cErr == 0);
  if (fhOledPresent) {
    cliIO.println(F("[FIELDHUB] OLED I2C 0x3C: OK — playing boot animation"));
    playBootAnimation();
    cliIO.println(F("[FIELDHUB] Boot animation done"));
  } else {
    cliIO.println("[FIELDHUB] OLED I2C 0x3C NACK (err=" + String(i2cErr) + ") — skipping OLED animation");
  }

  fhStatusView = true;
  fhCanPinoutView = false;
  fhLastActivityMs = millis();
  fhForceRedraw = true;
  if (fhOledPresent) drawCarousel();
}

void fhCarouselService() {
  static uint32_t lastDraw = 0;
  uint32_t now = millis();

  serviceButton();

  // Rapid LED strobe during MAJOR 4/4 Auth capture alert
  #ifdef HELTEC_LED_PIN
    if (now < fhAuthAlertUntil) {
      digitalWrite(HELTEC_LED_PIN, ((now / 90) % 2) == 0 ? HIGH : LOW);
    }
  #endif

  if (!fhOledPresent) return;

  // 3-second auto-return from carousel menus back to Live Status Display Screen
  bool flockOn = fhFlockIsActive();
  if (flockOn && fhPowerSaved) {
    fhOled.setPowerSave(0);
    fhPowerSaved = false;
    fhForceRedraw = true;
  }

  if (!fhStatusView && !fhAnimActive && !flockOn && now >= fhAuthAlertUntil) {
    uint32_t timeout = fhCanPinoutView ? FH_CAN_PINOUT_MS : FH_AUTO_STATUS_MS;
    if (now - fhLastActivityMs >= timeout) {
      fhCanPinoutView = false;
      fhStatusView = true;
      fhForceRedraw = true;
    }
  }

  // Stealth OLED mode: power down panel once 3s idle window & alerts expire (never while Pairing Lock PIN or Flock alarm is active)
  if (fhStealthMode && fieldhubIsSessionAuthed()) {
    bool alertActive = (now < fhAuthAlertUntil) || (now < fhToastUntil) || flockOn;
    bool recentInput = (now - fhLastActivityMs) < FH_AUTO_STATUS_MS;
    if (!alertActive && !recentInput) {
      if (!fhPowerSaved) {
        fhOled.setPowerSave(1);
        fhPowerSaved = true;
      }
      return;
    }
  }

  uint32_t interval = fhAnimActive ? 25 : ((now < fhAuthAlertUntil || flockOn) ? 110 : 350);
  if (fhForceRedraw || (now - lastDraw >= interval)) {
    fhForceRedraw = false;
    lastDraw = now;
    drawCarousel();
  }
}
