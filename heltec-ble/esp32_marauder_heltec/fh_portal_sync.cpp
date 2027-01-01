#include "fh_portal_sync.h"
#include "configs.h"
#include "cli_io.h"
#include "net.h"
#include "oui_db.h"
#include "WiFiScan.h"
#include "ReconMission.h"
#if defined(HAS_CSI_MOTION)
  #include "CsiMotionMonitor.h"
  extern CsiMotionMonitor csi_motion_obj;
#endif
#include <LittleFS.h>
#include <Preferences.h>
#include <WiFi.h>

extern WiFiScan wifi_scan_obj;
extern ReconMission recon_obj;
extern EvilPortal evil_portal_obj;

static Preferences fhPortalPrefs;
static String fhPortalApName = "FIELDHUB-Lab";

static File fhUpFile;
static String fhUpTarget;
static String fhUpTmp;
static size_t fhUpBytes = 0;
static size_t fhUpMaxBytes = 49152;
static bool fhUpActive = false;

static bool isSafeBasename(const String& name) {
  if (name.length() == 0 || name.length() > 40) return false;
  if (name.indexOf('/') >= 0 || name.indexOf('\\') >= 0 || name.indexOf("..") >= 0) return false;
  for (size_t i = 0; i < name.length(); i++) {
    char c = name[i];
    bool ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') ||
              (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '.';
    if (!ok) return false;
  }
  return true;
}

static bool isAllowedUploadPath(const String& path, size_t& maxBytesOut) {
  if (path == "/oui_db.csv") { maxBytesOut = 262144; return true; }
  if (path == "/protected_macs.txt") { maxBytesOut = 16384; return true; }
  if (path.startsWith("/portals/")) {
    String base = path.substring(9);
    String low = base;
    low.toLowerCase();
    if (isSafeBasename(base) && low.endsWith(".html")) {
      maxBytesOut = 49152;
      return true;
    }
  }
  return false;
}

void fhPortalSyncBegin() {
  fhPortalPrefs.begin("fh-portal", false);
  String savedAp = fhPortalPrefs.getString("ap", "FIELDHUB-Lab");
  savedAp.trim();
  if (savedAp.length() > 0 && savedAp.length() < MAX_AP_NAME_SIZE) {
    fhPortalApName = savedAp;
  }
  String savedHtml = fhPortalPrefs.getString("html", "");
  savedHtml.trim();
  evil_portal_obj.refreshHtmlFiles();
  if (savedHtml.length() > 0 && evil_portal_obj.html_files) {
    for (int i = 0; i < evil_portal_obj.html_files->size(); i++) {
      if (evil_portal_obj.html_files->get(i) == savedHtml) {
        evil_portal_obj.target_html_name = savedHtml;
        evil_portal_obj.selected_html_index = (uint8_t)i;
        break;
      }
    }
  }
}

String fhPortalGetApName() { return fhPortalApName; }
String fhPortalGetActiveFile() { return evil_portal_obj.target_html_name; }
bool fhPortalIsRunning() {
  return (wifi_scan_obj.currentScanMode == WIFI_SCAN_EVIL_PORTAL) && evil_portal_obj.isRunning();
}

void fhPortalEmitJson() {
  evil_portal_obj.refreshHtmlFiles();
  String out = "@FH:PORTALS:{";
  out += "\"active\":" + jsonStr(evil_portal_obj.target_html_name);
  out += ",\"ap\":" + jsonStr(fhPortalApName);
  out += ",\"running\":" + String(fhPortalIsRunning() ? "true" : "false");
  out += ",\"files\":[";
  bool first = true;
  if (evil_portal_obj.html_files) {
    for (int i = 0; i < evil_portal_obj.html_files->size(); i++) {
      String name = evil_portal_obj.html_files->get(i);
      size_t sz = 0;
      File f = LittleFS.open("/portals/" + name, FILE_READ);
      if (!f) f = LittleFS.open("/" + name, FILE_READ);
      if (f) { sz = f.size(); f.close(); }
      out += String(first ? "" : ",") + "{\"name\":" + jsonStr(name) +
             ",\"size\":" + String((unsigned long)sz) + "}";
      first = false;
    }
  }
  out += "]}";
  cliIO.sendCtrlLine(out);
}

bool fhPortalSelectFile(const String& filename, String& errOut) {
  String clean = filename;
  clean.trim();
  if (clean.startsWith("/portals/")) clean = clean.substring(9);
  else if (clean.startsWith("/")) clean = clean.substring(1);
  if (!isSafeBasename(clean)) {
    errOut = "Invalid filename";
    return false;
  }
  if (!LittleFS.exists("/portals/" + clean) && !LittleFS.exists("/" + clean)) {
    errOut = "HTML file not found in /portals/";
    return false;
  }
  evil_portal_obj.target_html_name = clean;
  evil_portal_obj.using_serial_html = false;
  evil_portal_obj.refreshHtmlFiles();
  fhPortalPrefs.putString("html", clean);
  return true;
}

bool fhPortalSetApName(const String& apNameIn, String& errOut) {
  String clean = apNameIn;
  clean.trim();
  if (!clean.length() || clean.length() >= MAX_AP_NAME_SIZE) {
    errOut = "AP name must be 1..31 chars";
    return false;
  }
  fhPortalApName = clean;
  fhPortalPrefs.putString("ap", clean);
  return true;
}

bool fhPortalStart(const String& optionalApName, String& errOut) {
  if (optionalApName.length() > 0) {
    if (!fhPortalSetApName(optionalApName, errOut)) return false;
  }
  evil_portal_obj.refreshHtmlFiles();
  if (!evil_portal_obj.html_files || evil_portal_obj.html_files->size() == 0) {
    errOut = "No HTML files in /portals/";
    return false;
  }
  if (!LittleFS.exists("/portals/" + evil_portal_obj.target_html_name) &&
      !LittleFS.exists("/" + evil_portal_obj.target_html_name)) {
    evil_portal_obj.target_html_name = evil_portal_obj.html_files->get(0);
  }

  // Stop any competing Wi-Fi operations and yield Reticulum Wi-Fi UDP cleanly.
  if (recon_obj.active()) recon_obj.stop();
  #if defined(HAS_CSI_MOTION)
    if (csi_motion_obj.active()) csi_motion_obj.stop();
  #endif
  if (wifi_scan_obj.currentScanMode != WIFI_SCAN_OFF) {
    wifi_scan_obj.StartScan(WIFI_SCAN_OFF);
  }
  netSetWifiBusy(true);

  if (!evil_portal_obj.setAP(fhPortalApName)) {
    errOut = "Invalid AP name";
    return false;
  }
  evil_portal_obj.using_serial_html = false;
  wifi_scan_obj.StartScan(WIFI_SCAN_EVIL_PORTAL, 0);
  if (!fhPortalIsRunning()) {
    errOut = "Portal startup failed";
    return false;
  }
  return true;
}

void fhPortalStop() {
  if (wifi_scan_obj.currentScanMode == WIFI_SCAN_EVIL_PORTAL) {
    wifi_scan_obj.StartScan(WIFI_SCAN_OFF);
  } else if (evil_portal_obj.isRunning()) {
    evil_portal_obj.cleanup();
    evil_portal_obj.has_ap = false;
  }
}

bool fhPortalDeleteFile(const String& filename, String& errOut) {
  String clean = filename;
  clean.trim();
  if (clean.startsWith("/portals/")) clean = clean.substring(9);
  else if (clean.startsWith("/")) clean = clean.substring(1);
  if (!isSafeBasename(clean)) {
    errOut = "Invalid filename";
    return false;
  }
  if (fhPortalIsRunning() && evil_portal_obj.target_html_name == clean) {
    fhPortalStop();
  }
  bool removed = false;
  if (LittleFS.exists("/portals/" + clean)) removed = LittleFS.remove("/portals/" + clean);
  else if (LittleFS.exists("/" + clean)) removed = LittleFS.remove("/" + clean);
  if (!removed) {
    errOut = "File not found";
    return false;
  }
  evil_portal_obj.refreshHtmlFiles();
  return true;
}

// ---------- Base64 Chunked File Upload ----------
static int b64Val(char c) {
  if (c >= 'A' && c <= 'Z') return c - 'A';
  if (c >= 'a' && c <= 'z') return c - 'a' + 26;
  if (c >= '0' && c <= '9') return c - '0' + 52;
  if (c == '+') return 62;
  if (c == '/') return 63;
  return -1;
}

void fhUploadAbort() {
  if (fhUpFile) fhUpFile.close();
  if (fhUpActive && fhUpTmp.length() && LittleFS.exists(fhUpTmp)) {
    LittleFS.remove(fhUpTmp);
  }
  fhUpActive = false;
  fhUpTarget = "";
  fhUpTmp = "";
  fhUpBytes = 0;
}

bool fhUploadActive() { return fhUpActive; }

bool fhUploadBegin(const String& rawPath, String& errOut) {
  fhUploadAbort();
  String path = rawPath;
  path.trim();
  if (!path.startsWith("/")) path = "/" + path;
  size_t maxB = 0;
  if (!isAllowedUploadPath(path, maxB)) {
    errOut = "Path must be /portals/*.html, /oui_db.csv, or /protected_macs.txt";
    return false;
  }
  if (path.startsWith("/portals/") && !LittleFS.exists("/portals")) {
    LittleFS.mkdir("/portals");
  }
  fhUpTarget = path;
  fhUpTmp = path + ".tmp";
  fhUpFile = LittleFS.open(fhUpTmp, FILE_WRITE);
  if (!fhUpFile) {
    errOut = "Could not open LittleFS file for write";
    fhUpTarget = "";
    fhUpTmp = "";
    return false;
  }
  fhUpBytes = 0;
  fhUpMaxBytes = maxB;
  fhUpActive = true;
  return true;
}

bool fhUploadData(const String& b64Chunk, String& errOut) {
  if (!fhUpActive || !fhUpFile) {
    errOut = "No active upload";
    return false;
  }
  uint8_t outBuf[256];
  size_t outLen = 0;
  int quad[4];
  int q = 0;
  int pad = 0;

  for (size_t i = 0; i < b64Chunk.length(); i++) {
    char c = b64Chunk[i];
    if (c == ' ' || c == '\t' || c == '\r' || c == '\n') continue;
    if (c == '=') {
      quad[q++] = 0;
      pad++;
    } else {
      int v = b64Val(c);
      if (v < 0) continue;
      quad[q++] = v;
    }
    if (q == 4) {
      if (outLen + 3 > sizeof(outBuf)) {
        if (fhUpBytes + outLen > fhUpMaxBytes) {
          fhUploadAbort();
          errOut = "File exceeds size limit";
          return false;
        }
        fhUpFile.write(outBuf, outLen);
        fhUpBytes += outLen;
        outLen = 0;
      }
      uint32_t triple = ((uint32_t)quad[0] << 18) | ((uint32_t)quad[1] << 12) |
                        ((uint32_t)quad[2] << 6) | (uint32_t)quad[3];
      outBuf[outLen++] = (uint8_t)((triple >> 16) & 0xFF);
      if (pad < 2) outBuf[outLen++] = (uint8_t)((triple >> 8) & 0xFF);
      if (pad < 1) outBuf[outLen++] = (uint8_t)(triple & 0xFF);
      q = 0;
      pad = 0;
    }
  }
  if (outLen > 0) {
    if (fhUpBytes + outLen > fhUpMaxBytes) {
      fhUploadAbort();
      errOut = "File exceeds size limit";
      return false;
    }
    if (fhUpFile.write(outBuf, outLen) != outLen) {
      fhUploadAbort();
      errOut = "Flash write error";
      return false;
    }
    fhUpBytes += outLen;
  }
  return true;
}

bool fhUploadEnd(String& savedPathOut, size_t& bytesOut, String& errOut) {
  if (!fhUpActive || !fhUpFile) {
    errOut = "No active upload";
    return false;
  }
  fhUpFile.close();
  String target = fhUpTarget;
  String tmp = fhUpTmp;
  size_t total = fhUpBytes;
  fhUpActive = false;
  fhUpTarget = "";
  fhUpTmp = "";
  fhUpBytes = 0;

  if (LittleFS.exists(target)) LittleFS.remove(target);
  if (!LittleFS.rename(tmp, target)) {
    LittleFS.remove(tmp);
    errOut = "Failed to finalize file";
    return false;
  }

  savedPathOut = target;
  bytesOut = total;

  if (target.startsWith("/portals/")) {
    evil_portal_obj.refreshHtmlFiles();
    String base = target.substring(9);
    evil_portal_obj.target_html_name = base;
    fhPortalPrefs.putString("html", base);
    fhPortalEmitJson();
  } else if (target == "/oui_db.csv" || target == "/protected_macs.txt") {
    ouiDbReload();
  }
  return true;
}
