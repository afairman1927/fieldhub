#include "fh_watchlist.h"
#include "fh_oled_carousel.h"
#include "fh_wifi_bridge.h"
#include "oui_db.h"
#include "cli_io.h"
#include "net.h"
#include "WiFiScan.h"
#include "configs.h"
#if defined(HAS_CSI_MOTION)
  #include "CsiMotionMonitor.h"
  extern CsiMotionMonitor csi_motion_obj;
#endif
#ifdef HAS_BATTERY
  #include "BatteryInterface.h"
  extern BatteryInterface battery_obj;
#endif

#include <LittleFS.h>
#include <Preferences.h>

extern WiFiScan wifi_scan_obj;
extern LinkedList<AccessPoint>* access_points;
extern LinkedList<BleDevice>* ble_devices;
extern LinkedList<Station>* stations;
extern LinkedList<IPAddress>* ipList;
extern String fieldhubActiveScanLabel();

static constexpr int FH_MAX_WATCH = 24;
static constexpr uint32_t FH_ALERT_COOLDOWN_MS = 45000;
static const char* FH_WATCH_PATH = "/watchlist.txt";

struct WatchEntry {
  String key;       // Uppercase MAC, OUI prefix, or SSID substring
  String label;
  uint32_t lastAlertMs = 0;
};

static WatchEntry watchEntries[FH_MAX_WATCH];
static int watchCount = 0;

static bool sentryOn = false;
static String sentryPeer = "";
static uint32_t lastFlockSeen = 0;
static size_t lastRidSeen = 0;
static uint32_t lastSentryCheckMs = 0;
static uint32_t lastFlockAlertMs = 0;
static uint32_t lastRidAlertMs = 0;

static String formatMac6(const uint8_t m[6]) {
  char buf[18];
  snprintf(buf, sizeof(buf), "%02X:%02X:%02X:%02X:%02X:%02X",
           m[0], m[1], m[2], m[3], m[4], m[5]);
  return String(buf);
}

static bool watchTransportLinked() {
  return (cliIO.linked && !cliIO.suspended) || fhWifiBridgeClientConnected();
}

static void saveWatchFile() {
  File f = LittleFS.open(FH_WATCH_PATH, FILE_WRITE);
  if (!f) return;
  for (int i = 0; i < watchCount; i++) {
    f.println(watchEntries[i].key + "|" + watchEntries[i].label);
  }
  f.close();
}

static void loadWatchFile() {
  watchCount = 0;
  if (!LittleFS.exists(FH_WATCH_PATH)) return;
  File f = LittleFS.open(FH_WATCH_PATH, FILE_READ);
  if (!f) return;
  while (f.available() && watchCount < FH_MAX_WATCH) {
    String line = f.readStringUntil('\n');
    line.trim();
    if (!line.length() || line.startsWith("#")) continue;
    int bar = line.indexOf('|');
    String key = (bar < 0) ? line : line.substring(0, bar);
    String lbl = (bar < 0) ? String("") : line.substring(bar + 1);
    key.trim(); key.toUpperCase();
    lbl.trim();
    if (!key.length()) continue;
    watchEntries[watchCount].key = key;
    watchEntries[watchCount].label = lbl.length() ? lbl : key;
    watchEntries[watchCount].lastAlertMs = 0;
    watchCount++;
  }
  f.close();
}

void fhWatchlistBegin() {
  Preferences p;
  p.begin("fh-sentry", false);
  sentryOn = p.getBool("on", false);
  sentryPeer = p.getString("peer", "");
  p.end();
  loadWatchFile();
}

bool fhWatchAddOrRemove(const String& rawKey, bool add, const String& label) {
  String key = rawKey;
  key.trim();
  if (!key.length() || key.length() > 36) return false;
  String normMac = ouiNormalize(key);
  if (normMac.length()) key = normMac;
  else key.toUpperCase();

  int found = -1;
  for (int i = 0; i < watchCount; i++) {
    if (watchEntries[i].key == key) { found = i; break; }
  }

  if (add) {
    String lbl = label;
    lbl.trim();
    if (!lbl.length()) lbl = key;
    if (found >= 0) {
      watchEntries[found].label = lbl;
    } else {
      if (watchCount >= FH_MAX_WATCH) return false;
      watchEntries[watchCount].key = key;
      watchEntries[watchCount].label = lbl;
      watchEntries[watchCount].lastAlertMs = 0;
      watchCount++;
    }
  } else {
    if (found < 0) return true;
    for (int i = found; i < watchCount - 1; i++) {
      watchEntries[i] = watchEntries[i + 1];
    }
    watchCount--;
  }
  saveWatchFile();
  return true;
}

bool fhWatchMatches(const String& mac, const String& name, String* matchedLabelOut) {
  if (watchCount <= 0) return false;
  String uMac = mac; uMac.toUpperCase();
  String uName = name; uName.toUpperCase();
  for (int i = 0; i < watchCount; i++) {
    const String& k = watchEntries[i].key;
    if ((uMac.length() && (uMac == k || uMac.startsWith(k))) ||
        (uName.length() && uName.indexOf(k) >= 0)) {
      if (matchedLabelOut) *matchedLabelOut = watchEntries[i].label;
      return true;
    }
  }
  return false;
}

size_t fhWatchCount() { return (size_t)watchCount; }
bool fhSentryEnabled() { return sentryOn; }
String fhSentryPeer() { return sentryPeer; }

void fhSentrySet(bool enabled, const String& peer32Hex) {
  sentryOn = enabled;
  String p = peer32Hex;
  p.trim();
  p.toLowerCase();
  if (p.length() == 32) {
    sentryPeer = p;
  } else if (p == "clear" || p == "-") {
    sentryPeer = "";
  }
  Preferences pref;
  pref.begin("fh-sentry", false);
  pref.putBool("on", sentryOn);
  pref.putString("peer", sentryPeer);
  pref.end();
}

void fhSentryNotifyEvent(const String& category, const String& key, const String& detail) {
  String toast = category + ": " + detail;
  fhCarouselShowToast(toast.substring(0, 21), 2400);

  if (watchTransportLinked()) {
    String ev = "@FH:EVENT:{\"type\":\"watch_hit\",\"cat\":" + jsonStr(category) +
                ",\"key\":" + jsonStr(key) +
                ",\"detail\":" + jsonStr(detail) + "}";
    cliIO.sendCtrlLine(ev);
  }

  // Optional 915 MHz encrypted Reticulum LoRa push alert (only when Sentry + LoRa radio are ON)
  if (sentryOn && sentryPeer.length() == 32 && netConfig().enabled) {
    String loraMsg = "[FH SENTRY " + category + "] " + detail + " (" + key + ")";
    if (loraMsg.length() > 190) loraMsg = loraMsg.substring(0, 190);
    netSend(sentryPeer, loraMsg);
  }
}

void fhWatchlistService() {
  uint32_t now = millis();
  if (now - lastSentryCheckMs < 1500) return;
  lastSentryCheckMs = now;

  // 1. Check Watchlist sightings across discovered APs, Stations, and BLE devices
  if (watchCount > 0) {
    for (int w = 0; w < watchCount; w++) {
      if (watchEntries[w].lastAlertMs != 0 && (now - watchEntries[w].lastAlertMs < FH_ALERT_COOLDOWN_MS)) {
        continue;
      }
      const String& k = watchEntries[w].key;
      String hitDetail = "";
      if (access_points) {
        int n = access_points->size();
        for (int i = 0; i < n; i++) {
          AccessPoint ap = access_points->get(i);
          if (ap.last_seen_ms == 0 || (now - ap.last_seen_ms > 15000)) continue;
          String mac = formatMac6(ap.bssid);
          String ssidU = ap.essid; ssidU.toUpperCase();
          if (mac == k || mac.startsWith(k) || (ssidU.length() && ssidU.indexOf(k) >= 0)) {
            hitDetail = (ap.essid.length() ? ap.essid : mac) + " " + String(ap.rssi) + "dBm";
            break;
          }
        }
      }
      if (!hitDetail.length() && ble_devices) {
        int n = ble_devices->size();
        for (int i = 0; i < n; i++) {
          BleDevice bd = ble_devices->get(i);
          if (bd.last_seen_ms == 0 || (now - bd.last_seen_ms > 15000)) continue;
          String mac = formatMac6(bd.mac);
          String nameU = bd.name; nameU.toUpperCase();
          if (mac == k || mac.startsWith(k) || (nameU.length() && nameU.indexOf(k) >= 0)) {
            hitDetail = (bd.name.length() ? bd.name : mac) + " BLE " + String(bd.rssi) + "dBm";
            break;
          }
        }
      }
      if (hitDetail.length()) {
        watchEntries[w].lastAlertMs = now;
        fhSentryNotifyEvent("WATCH", watchEntries[w].label, hitDetail);
      }
    }
  }

  // 2. Automatic LoRa Sentry alerts for new Flock or RemoteID sightings
  if (wifi_scan_obj.flock_devices > lastFlockSeen) {
    lastFlockSeen = wifi_scan_obj.flock_devices;
    if (now - lastFlockAlertMs >= FH_ALERT_COOLDOWN_MS) {
      lastFlockAlertMs = now;
      fhSentryNotifyEvent("FLOCK", "Flock", "Detected count=" + String(lastFlockSeen));
    }
  } else if (wifi_scan_obj.flock_devices == 0) {
    lastFlockSeen = 0;
  }

  size_t ridNow = wifi_scan_obj.remoteIdCount();
  if (ridNow > lastRidSeen) {
    lastRidSeen = ridNow;
    if (now - lastRidAlertMs >= FH_ALERT_COOLDOWN_MS) {
      lastRidAlertMs = now;
      String lbl = wifi_scan_obj.remoteIdLabel(ridNow - 1);
      fhSentryNotifyEvent("UAS", "RemoteID", lbl.length() ? lbl : ("Drone #" + String((unsigned)ridNow)));
    }
  } else if (ridNow == 0) {
    lastRidSeen = 0;
  }
}

void fhWatchlistEmitJson() {
  if (!watchTransportLinked()) return;
  String j = "@FH:WATCHLIST:{\"sentry\":" + String(sentryOn ? "true" : "false") +
             ",\"peer\":" + jsonStr(sentryPeer) + ",\"items\":[";
  for (int i = 0; i < watchCount; i++) {
    j += String(i ? "," : "") + "{\"key\":" + jsonStr(watchEntries[i].key) +
         ",\"label\":" + jsonStr(watchEntries[i].label) + "}";
  }
  j += "]}";
  cliIO.sendCtrlLine(j);
}

String fhBuildCompactTelemetryLine() {
  int apCnt = access_points ? access_points->size() : 0;
  int bleCnt = ble_devices ? ble_devices->size() : 0;
  int ipCnt = ipList ? ipList->size() : 0;
  int bat = -1;
  #ifdef HAS_BATTERY
    bat = battery_obj.battery_level;
  #endif
  String sc = fieldhubActiveScanLabel();
  if (!sc.length()) sc = "idle";
  return "FH BAT:" + String(bat) + "% SCAN:" + sc +
         " AP:" + String(apCnt) + " BT:" + String(bleCnt) +
         " IP:" + String(ipCnt) + " 4/4:" + String(wifi_scan_obj.getCompleteEapol()) +
         " FLK:" + String(wifi_scan_obj.flock_devices) +
         " UP:" + String(millis() / 60000UL) + "m";
}
