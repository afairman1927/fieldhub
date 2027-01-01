#include "configs.h"
#include "fh_flock_alarm.h"

#ifdef MARAUDER_HELTEC_BLE

#include <Preferences.h>
#include <string.h>
#include <ctype.h>
#include "WiFiScan.h"
#include "settings.h"
#include "cli_io.h"
#include "fh_oled_carousel.h"
#include "fh_watchlist.h"
#include "fieldhub_heltec_ui.h"

extern WiFiScan wifi_scan_obj;
extern Settings settings_obj;
extern bool fieldhubIsSessionAuthed();

static portMUX_TYPE sFlockMux = portMUX_INITIALIZER_UNLOCKED;

struct FhFlockInternal {
  bool active = false;
  bool muted = false;
  bool dirtyHit = false;
  bool pendingPrint = false;
  bool testMode = false;
  char kind[20] = "";
  char label[32] = "";
  char mac[18] = "";
  char radio[8] = "";
  int8_t rssi = -100;
  uint32_t lastHitMs = 0;
  uint32_t totalHits = 0;
  uint32_t holdMs = 10000;     // Default 10 s auto-clear once target falls out of range
  uint32_t lastEventMs = 0;
  uint32_t lastPrintMs = 0;
  uint32_t lastSentryMs = 0;
};

static FhFlockInternal sFlock;

static String jsonEscFlock(const char* s) {
  String o = "\"";
  if (s) {
    for (size_t i = 0; s[i] != '\0'; i++) {
      char c = s[i];
      if (c == '\\' || c == '"') { o += '\\'; o += c; }
      else if ((uint8_t)c >= 32 && (uint8_t)c < 127) o += c;
    }
  }
  o += "\"";
  return o;
}

static void formatMacBuf(const uint8_t mac[6], char out[18]) {
  if (!mac) {
    strcpy(out, "00:00:00:00:00:00");
    return;
  }
  snprintf(out, 18, "%02X:%02X:%02X:%02X:%02X:%02X",
           mac[0], mac[1], mac[2], mac[3], mac[4], mac[5]);
}

static void copyStrSafe(char* dst, size_t dstSz, const char* src) {
  if (!dst || dstSz == 0) return;
  if (!src) { dst[0] = '\0'; return; }
  size_t i = 0;
  for (; i + 1 < dstSz && src[i] != '\0'; i++) {
    char c = src[i];
    dst[i] = ((uint8_t)c >= 32 && (uint8_t)c < 127) ? c : ' ';
  }
  dst[i] = '\0';
}

// ASCII case-insensitive substring match without heap allocation
static bool containsIgnoreCase(const char* haystack, const char* needle) {
  if (!haystack || !needle || !needle[0]) return false;
  size_t nLen = strlen(needle);
  for (size_t i = 0; haystack[i] != '\0'; i++) {
    size_t j = 0;
    while (j < nLen && haystack[i + j] != '\0' &&
           tolower((unsigned char)haystack[i + j]) == tolower((unsigned char)needle[j])) {
      j++;
    }
    if (j == nLen) return true;
  }
  return false;
}

// Global LPRD / ALPR / ANPR / Patrol Fleet name & SSID matcher (zero heap alloc)
struct LprdSig {
  const char* token;
  const char* kind;
};

static const LprdSig GLOBAL_LPRD_SIGS[] = {
  // Flock Safety (Stationary Falcon/Sparrow/Condor/Raven + Mobile Wing + Penguin Battery)
  { "fs ext battery",  "FLOCK BATT"     },
  { "penguin",         "FLOCK BATT"     },
  { "pigvision",       "FLOCK CAM"      },
  { "flock-wing",      "MOBILE CAR LPR" },
  { "flock_wing",      "MOBILE CAR LPR" },
  { "flockos",         "MOBILE CAR LPR" },
  { "flock",           "FLOCK CAM"      },
  { "fs_falcon",       "FLOCK CAM"      },
  { "fs-falcon",       "FLOCK CAM"      },
  { "fs_sparrow",      "FLOCK CAM"      },
  { "fs-sparrow",      "FLOCK CAM"      },
  { "fs_raven",        "RAVEN AUDIO"    },
  { "fs-raven",        "RAVEN AUDIO"    },
  { "fs_condor",       "FLOCK CAM"      },
  { "falcon-lpr",      "FLOCK CAM"      },
  { "sparrow-lpr",     "FLOCK CAM"      },

  // Axon (Patrol Car Fleet ALPR, Signal Vehicle/Sidearm, BodyWorn)
  { "axon-fleet",      "AXON FLEET"     },
  { "axon_fleet",      "AXON FLEET"     },
  { "axon fleet",      "AXON FLEET"     },
  { "axon-signal",     "AXON FLEET"     },
  { "axon_signal",     "AXON FLEET"     },
  { "axon signal",     "AXON FLEET"     },
  { "axon-body",       "AXON FLEET"     },
  { "axon_body",       "AXON FLEET"     },
  { "axon body",       "AXON FLEET"     },
  { "axon-air",        "AXON FLEET"     },
  { "bodyworn remote", "AXON FLEET"     },
  { "taser-sig",       "AXON FLEET"     },

  // Motorola Solutions / Vigilant / WatchGuard (Stationary L5F & Patrol Car L5M / M500 / Reaper)
  { "vigilant",        "VIGILANT LPR"   },
  { "cardetector",     "MOBILE CAR LPR" },
  { "moto-lpr",        "MOBILE CAR LPR" },
  { "motolpr",         "MOBILE CAR LPR" },
  { "reaper-lpr",      "VIGILANT LPR"   },
  { "watchguard-4re",  "MOBILE CAR LPR" },
  { "watchguard_4re",  "MOBILE CAR LPR" },
  { "wg-4re",          "MOBILE CAR LPR" },
  { "m500-lpr",        "MOBILE CAR LPR" },
  { "l5m-",            "MOBILE CAR LPR" },
  { "l5f-",            "VIGILANT LPR"   },

  // Genetec AutoVu (Patrol Car SharpZ3 & Fixed SharpV)
  { "autovu",          "AUTOVU LPR"     },
  { "sharpz3",         "MOBILE CAR LPR" },
  { "sharp-z3",        "MOBILE CAR LPR" },
  { "sharpv",          "AUTOVU LPR"     },
  { "genetec-lpr",     "AUTOVU LPR"     },

  // Leonardo / ELSAG (Mobile Plate Hunter MPH-900 / VPH-900 / Street Sentry)
  { "elsag",           "ELSAG LPR"      },
  { "mph-900",         "MOBILE CAR LPR" },
  { "mph900",          "MOBILE CAR LPR" },
  { "vph-900",         "MOBILE CAR LPR" },
  { "platehunter",     "MOBILE CAR LPR" },
  { "leonardo-lpr",    "ELSAG LPR"      },
  { "streetsentry",    "ELSAG LPR"      },

  // Rekor / OpenALPR / Neology / PIPS / Patrol In-Car Video & LPR
  { "rekor",           "REKOR ALPR"     },
  { "openalpr",        "ALPR UNIT"      },
  { "neology",         "NEOLOGY LPR"    },
  { "pips-lpr",        "NEOLOGY LPR"    },
  { "pips_lpr",        "NEOLOGY LPR"    },
  { "pips-alpr",       "NEOLOGY LPR"    },
  { "rocketiot",       "MOBILE CAR LPR" },
  { "digitalally",     "MOBILE CAR LPR" },
  { "digital-ally",    "MOBILE CAR LPR" },
  { "arbitrator",      "MOBILE CAR LPR" },
  { "stalker-lpr",     "MOBILE CAR LPR" },
  { "verkada-lpr",     "ALPR UNIT"      },
  { "avigilon-lpr",    "ALPR UNIT"      },

  // UK & Europe ANPR / Speed / Enforcement (Jenoptik, Vector, Cleartone, Vysionics, MAV, Kapsch, Vitronic, Gatso, Tattile, Survision, ARH)
  { "jenoptik",        "GLOBAL ANPR"    },
  { "traffistar",      "GLOBAL ANPR"    },
  { "vector-anpr",     "GLOBAL ANPR"    },
  { "vector-sr",       "GLOBAL ANPR"    },
  { "cleartone",       "MOBILE CAR LPR" },
  { "vysionics",       "GLOBAL ANPR"    },
  { "mav-anpr",        "GLOBAL ANPR"    },
  { "ndirec",          "GLOBAL ANPR"    },
  { "kapsch",          "GLOBAL ANPR"    },
  { "vitronic",        "GLOBAL ANPR"    },
  { "poliscan",        "GLOBAL ANPR"    },
  { "sensys-gatso",    "GLOBAL ANPR"    },
  { "gatso",           "GLOBAL ANPR"    },
  { "tagmaster",       "GLOBAL ANPR"    },
  { "tattile",         "GLOBAL ANPR"    },
  { "vegasmart",       "GLOBAL ANPR"    },
  { "survision",       "GLOBAL ANPR"    },
  { "picopak",         "GLOBAL ANPR"    },
  { "micropak",        "GLOBAL ANPR"    },
  { "vidar-anpr",      "GLOBAL ANPR"    },
  { "carmen-anpr",     "GLOBAL ANPR"    },
  { "q-free",          "GLOBAL ANPR"    },

  // APAC / Australia / Middle East / LATAM / Global Vehicle & Fixed ALPR
  { "aeroranger",      "MOBILE CAR LPR" },
  { "redflex",         "GLOBAL ANPR"    },
  { "acusensus",       "GLOBAL ANPR"    },
  { "verra-mob",       "GLOBAL ANPR"    },
  { "roadai",          "GLOBAL ANPR"    },
  { "itc215",          "GLOBAL ANPR"    },
  { "itc237",          "GLOBAL ANPR"    },
  { "itc413",          "GLOBAL ANPR"    },
  { "itc431",          "GLOBAL ANPR"    },
  { "ds-2cd7a",        "GLOBAL ANPR"    },
  { "ds-tcg",          "GLOBAL ANPR"    },
  { "q1700-le",        "GLOBAL ANPR"    },

  // Generic Unambiguous ALPR / ANPR / LPRD Markers
  { "mobile-lpr",      "MOBILE CAR LPR" },
  { "mobile_lpr",      "MOBILE CAR LPR" },
  { "car-lpr",         "MOBILE CAR LPR" },
  { "patrol-lpr",      "MOBILE CAR LPR" },
  { "alpr",            "ALPR UNIT"      },
  { "anpr",            "GLOBAL ANPR"    },
  { "lprd",            "LPRD UNIT"      },
  { "lpr-cam",         "LPRD UNIT"      },
  { "lpr_cam",         "LPRD UNIT"      },
  { "lpr-",            "LPRD UNIT"      },
  { "lpr_",            "LPRD UNIT"      },
  { "plate-reader",    "LPRD UNIT"      },
  { "platereader",     "LPRD UNIT"      },
  { "speedcam",        "GLOBAL ANPR"    }
};

// Dedicated single-vendor ALPR/Flock/Axon OUIs beyond WiFiScan::oui_list
struct DedicatedOui {
  uint8_t b0, b1, b2;
  const char* kind;
  const char* label;
};

static const DedicatedOui EXTRA_DEDICATED_LPRD_OUIS[] = {
  { 0x00, 0x25, 0xDF, "AXON FLEET",  "Axon/Taser Unit"   },
  { 0x00, 0x1D, 0x20, "AUTOVU LPR",  "Genetec AutoVu"    },
  { 0x00, 0x18, 0x85, "ALPR UNIT",   "Avigilon Cam"      },
  { 0x70, 0x1A, 0xD5, "ALPR UNIT",   "Avigilon Cam"      },
  { 0x00, 0x14, 0x97, "GLOBAL ANPR", "Tattile ANPR"      },
  { 0x00, 0x0A, 0x8D, "NEOLOGY LPR", "PIPS/Neology LPR"  },
  { 0x00, 0x11, 0x3B, "GLOBAL ANPR", "Jenoptik ANPR"     },
  { 0x00, 0x1B, 0x1B, "GLOBAL ANPR", "Kapsch TrafficCom" }
};

static const char* matchGlobalLprdName(const char* name) {
  if (!name || !name[0]) return nullptr;
  const size_t n = sizeof(GLOBAL_LPRD_SIGS) / sizeof(GLOBAL_LPRD_SIGS[0]);
  for (size_t i = 0; i < n; i++) {
    if (containsIgnoreCase(name, GLOBAL_LPRD_SIGS[i].token)) {
      return GLOBAL_LPRD_SIGS[i].kind;
    }
  }
  return nullptr;
}

static bool matchExtraDedicatedOui(const uint8_t mac[6], const char*& kindOut, const char*& labelOut) {
  if (!mac) return false;
  const size_t n = sizeof(EXTRA_DEDICATED_LPRD_OUIS) / sizeof(EXTRA_DEDICATED_LPRD_OUIS[0]);
  for (size_t i = 0; i < n; i++) {
    if (mac[0] == EXTRA_DEDICATED_LPRD_OUIS[i].b0 &&
        mac[1] == EXTRA_DEDICATED_LPRD_OUIS[i].b1 &&
        mac[2] == EXTRA_DEDICATED_LPRD_OUIS[i].b2) {
      kindOut = EXTRA_DEDICATED_LPRD_OUIS[i].kind;
      labelOut = EXTRA_DEDICATED_LPRD_OUIS[i].label;
      return true;
    }
  }
  return false;
}

static uint8_t ravenFlockSvcMask(uint16_t id) {
  switch (id) {
    case 0x1800: return 0x01;
    case 0x180A: return 0x02;
    case 0x3100: return 0x04;
    case 0x3200: return 0x08;
    case 0x3300: return 0x10;
    case 0x3400: return 0x20;
    case 0x3500: return 0x40;
    default: return 0;
  }
}

bool fhFlockClassifyBle(const uint8_t mac[6], const uint8_t* payload, size_t len,
                        const char* name, char* kindOut, size_t kindSz,
                        char* labelOut, size_t labelSz) {
  char advName[32] = "";
  if (name && name[0]) copyStrSafe(advName, sizeof(advName), name);

  bool hasXuntong = false;
  bool hasFlockMfg = false;
  bool hasAxonMfg = false;
  uint8_t svcMask = 0;
  char serialBuf[20] = "";

  static const uint8_t BT_BASE[12] = {
    0xFB, 0x34, 0x9B, 0x5F, 0x80, 0x00,
    0x00, 0x80, 0x00, 0x10, 0x00, 0x00
  };

  if (payload && len > 0) {
    for (size_t off = 0; off < len;) {
      size_t fLen = payload[off];
      if (fLen == 0 || fLen > len - off - 1) break;
      uint8_t adType = payload[off + 1];
      const uint8_t* data = payload + off + 2;
      size_t dLen = fLen - 1;

      if ((adType == 0x08 || adType == 0x09) && advName[0] == '\0' && dLen > 0) {
        size_t cp = dLen < (sizeof(advName) - 1) ? dLen : (sizeof(advName) - 1);
        for (size_t i = 0; i < cp; i++) {
          char c = (char)data[i];
          advName[i] = ((uint8_t)c >= 32 && (uint8_t)c < 127) ? c : ' ';
        }
        advName[cp] = '\0';
      } else if (adType == 0xFF && dLen >= 2) {
        uint16_t company = (uint16_t)data[0] | ((uint16_t)data[1] << 8);
        if (company == 0x09C8) {
          hasXuntong = true;
          // Extract TN... serial if present
          for (size_t k = 2; k + 1 < dLen; k++) {
            if (data[k] == 'T' && data[k + 1] == 'N') {
              size_t outI = 0;
              for (size_t m = k; m < dLen && outI + 1 < sizeof(serialBuf); m++) {
                char c = (char)data[m];
                if (isalnum((unsigned char)c) || c == '-' || c == '_') serialBuf[outI++] = c;
                else break;
              }
              serialBuf[outI] = '\0';
              break;
            }
          }
        } else if (company == 0x034D) {
          hasFlockMfg = true;
        } else if (company == 0x09B5) {
          hasAxonMfg = true;
        }
      } else if (adType == 0x02 || adType == 0x03) {
        for (size_t i = 0; i + 1 < dLen; i += 2) {
          uint16_t id = (uint16_t)data[i] | ((uint16_t)data[i + 1] << 8);
          svcMask |= ravenFlockSvcMask(id);
        }
      } else if (adType == 0x06 || adType == 0x07) {
        for (size_t i = 0; i + 15 < dLen; i += 16) {
          if (memcmp(data + i, BT_BASE, sizeof(BT_BASE)) == 0 &&
              data[i + 14] == 0 && data[i + 15] == 0) {
            uint16_t id = (uint16_t)data[i + 12] | ((uint16_t)data[i + 13] << 8);
            svcMask |= ravenFlockSvcMask(id);
          }
        }
      }
      off += fLen + 1;
    }
  }

  // 1. Explicit global LPRD/ALPR/Flock/Fleet name match (highest specificity)
  const char* nameKind = matchGlobalLprdName(advName);
  if (nameKind) {
    copyStrSafe(kindOut, kindSz, nameKind);
    copyStrSafe(labelOut, labelSz, serialBuf[0] ? serialBuf : advName);
    return true;
  }

  // 2. Manufacturer IDs
  if (hasXuntong) {
    copyStrSafe(kindOut, kindSz, "FLOCK BATT");
    copyStrSafe(labelOut, labelSz, serialBuf[0] ? serialBuf : (advName[0] ? advName : "Flock Ext Battery"));
    return true;
  }
  if (hasFlockMfg) {
    copyStrSafe(kindOut, kindSz, "FLOCK CAM");
    copyStrSafe(labelOut, labelSz, advName[0] ? advName : "Flock Safety BLE");
    return true;
  }
  if (hasAxonMfg) {
    copyStrSafe(kindOut, kindSz, "AXON FLEET");
    copyStrSafe(labelOut, labelSz, advName[0] ? advName : "Axon Signal BLE");
    return true;
  }

  // 3. Flock Raven custom acoustic/camera BLE service cluster (0x3100..0x3500)
  if ((svcMask & 0x7C) != 0) {
    copyStrSafe(kindOut, kindSz, "RAVEN AUDIO");
    copyStrSafe(labelOut, labelSz, advName[0] ? advName : "Flock Raven/Cam");
    return true;
  }

  // 4. Dedicated Flock / ALPR / Axon OUIs
  if (mac && wifi_scan_obj.checkFlockOUI(mac)) {
    copyStrSafe(kindOut, kindSz, "FLOCK CAM");
    copyStrSafe(labelOut, labelSz, advName[0] ? advName : "Flock OUI Match");
    return true;
  }
  const char* extraKind = nullptr;
  const char* extraLbl = nullptr;
  if (matchExtraDedicatedOui(mac, extraKind, extraLbl)) {
    copyStrSafe(kindOut, kindSz, extraKind);
    copyStrSafe(labelOut, labelSz, advName[0] ? advName : extraLbl);
    return true;
  }

  return false;
}

bool fhFlockClassifyWifi(const uint8_t mac[6], const uint8_t* frame, size_t len,
                         const char* ssid, char* kindOut, size_t kindSz,
                         char* labelOut, size_t labelSz) {
  // 1. Explicit global LPRD/ALPR/Flock/Patrol-Car SSID match
  const char* ssidKind = matchGlobalLprdName(ssid);
  if (ssidKind) {
    copyStrSafe(kindOut, kindSz, ssidKind);
    copyStrSafe(labelOut, labelSz, ssid);
    return true;
  }

  // 2. Flock Wi-Fi probe request vendor IE signature (50:6F:9A:16:03:01:03 + Flock OUI)
  if (frame && len >= 26 && mac && wifi_scan_obj.isFlockProbeRequest(frame, len, mac)) {
    copyStrSafe(kindOut, kindSz, "FLOCK CAM");
    copyStrSafe(labelOut, labelSz, (ssid && ssid[0]) ? ssid : "Flock WiFi Probe");
    return true;
  }

  // 3. Dedicated Flock Wi-Fi OUI (35 Flock Safety OUIs)
  if (mac && wifi_scan_obj.checkFlockWiFiOUI(mac)) {
    copyStrSafe(kindOut, kindSz, "FLOCK CAM");
    copyStrSafe(labelOut, labelSz, (ssid && ssid[0]) ? ssid : "Flock WiFi OUI");
    return true;
  }

  // 4. Dedicated global ALPR / Axon / AutoVu / Tattile / Jenoptik / Kapsch OUIs
  const char* extraKind = nullptr;
  const char* extraLbl = nullptr;
  if (matchExtraDedicatedOui(mac, extraKind, extraLbl)) {
    copyStrSafe(kindOut, kindSz, extraKind);
    copyStrSafe(labelOut, labelSz, (ssid && ssid[0]) ? ssid : extraLbl);
    return true;
  }

  return false;
}

void fhFlockRecordHit(const char* radio, const char* kind, const uint8_t mac[6],
                      const char* label, int8_t rssi) {
  uint32_t now = millis();
  char macBuf[18];
  formatMacBuf(mac, macBuf);

  portENTER_CRITICAL(&sFlockMux);
  bool wasActive = sFlock.active;
  sFlock.active = true;
  if (!wasActive) {
    // New encounter resets mute so the operator is always alerted fresh
    sFlock.muted = false;
    sFlock.lastEventMs = 0;
    sFlock.pendingPrint = true;
  }
  sFlock.testMode = false;
  sFlock.lastHitMs = now;
  sFlock.totalHits++;
  sFlock.rssi = rssi;
  copyStrSafe(sFlock.radio, sizeof(sFlock.radio), radio ? radio : "RF");
  copyStrSafe(sFlock.kind, sizeof(sFlock.kind), kind ? kind : "FLOCK CAM");
  copyStrSafe(sFlock.mac, sizeof(sFlock.mac), macBuf);
  copyStrSafe(sFlock.label, sizeof(sFlock.label), (label && label[0]) ? label : macBuf);
  sFlock.dirtyHit = true;
  if (now - sFlock.lastPrintMs >= 2500) {
    sFlock.pendingPrint = true;
  }
  portEXIT_CRITICAL(&sFlockMux);

  // Also keep Marauder's flock_devices counter incrementing on any scan mode
  if (!wasActive || (now - sFlock.lastPrintMs >= 2500)) {
    wifi_scan_obj.flock_devices++;
  }
}

void fhFlockAlarmBegin() {
  Preferences p;
  if (p.begin("fh_cfg", true)) {
    uint32_t sec = p.getUInt("flk_hold", 10);
    p.end();
    if (sec < 5) sec = 5;
    if (sec > 60) sec = 60;
    portENTER_CRITICAL(&sFlockMux);
    sFlock.holdMs = sec * 1000UL;
    portEXIT_CRITICAL(&sFlockMux);
  }
}

bool fhFlockIsActive() {
  portENTER_CRITICAL(&sFlockMux);
  bool a = sFlock.active;
  portEXIT_CRITICAL(&sFlockMux);
  return a;
}

bool fhFlockIsMuted() {
  portENTER_CRITICAL(&sFlockMux);
  bool m = sFlock.muted;
  portEXIT_CRITICAL(&sFlockMux);
  return m;
}

uint32_t fhFlockHoldSec() {
  portENTER_CRITICAL(&sFlockMux);
  uint32_t s = sFlock.holdMs / 1000UL;
  portEXIT_CRITICAL(&sFlockMux);
  return s;
}

void fhFlockSetHoldSec(uint32_t sec) {
  if (sec < 5) sec = 5;
  if (sec > 60) sec = 60;
  portENTER_CRITICAL(&sFlockMux);
  sFlock.holdMs = sec * 1000UL;
  portEXIT_CRITICAL(&sFlockMux);
  Preferences p;
  if (p.begin("fh_cfg", false)) {
    p.putUInt("flk_hold", sec);
    p.end();
  }
}

static void emitFlockHitEvent(const FhFlockSnapshot& snap) {
  String ev = "@FH:EVENT:{\"type\":\"flock_hit\",\"active\":true"
              ",\"muted\":" + String(snap.muted ? "true" : "false") +
              ",\"kind\":" + jsonEscFlock(snap.kind) +
              ",\"radio\":" + jsonEscFlock(snap.radio) +
              ",\"mac\":" + jsonEscFlock(snap.mac) +
              ",\"label\":" + jsonEscFlock(snap.label) +
              ",\"rssi\":" + String((int)snap.rssi) +
              ",\"hits\":" + String((unsigned long)snap.totalHits) +
              ",\"holdSec\":" + String((unsigned long)(snap.holdMs / 1000UL)) +
              ",\"remSec\":" + String((unsigned long)snap.remSec) + "}";
  cliIO.sendCtrlLine(ev);
}

void fhFlockSetMuted(bool muted) {
  bool wasActive = false;
  portENTER_CRITICAL(&sFlockMux);
  sFlock.muted = muted;
  wasActive = sFlock.active;
  portEXIT_CRITICAL(&sFlockMux);

  #ifdef HELTEC_LED_PIN
    if (muted) digitalWrite(HELTEC_LED_PIN, LOW);
  #endif

  // Note: OLED keeps flashing FLOCK!! even when muted (per user spec)
  fhCarouselForceRedraw();
  if (wasActive && fieldhubIsSessionAuthed()) {
    emitFlockHitEvent(fhFlockGetSnapshot());
  }
}

void fhFlockClearNow(bool emitClearEvent) {
  uint32_t hits = 0;
  bool wasActive = false;
  portENTER_CRITICAL(&sFlockMux);
  wasActive = sFlock.active;
  hits = sFlock.totalHits;
  sFlock.active = false;
  sFlock.muted = false;
  sFlock.dirtyHit = false;
  sFlock.pendingPrint = false;
  sFlock.testMode = false;
  portEXIT_CRITICAL(&sFlockMux);

  #ifdef HELTEC_LED_PIN
    digitalWrite(HELTEC_LED_PIN, LOW);
  #endif

  if (wasActive) {
    fhCarouselForceRedraw();
    if (emitClearEvent && fieldhubIsSessionAuthed()) {
      cliIO.sendCtrlLine("@FH:EVENT:{\"type\":\"flock_clear\",\"active\":false,\"hits\":" +
                         String((unsigned long)hits) + "}");
    }
  }
}

void fhFlockTriggerTest() {
  static const uint8_t testMac[6] = { 0x58, 0x8E, 0x81, 0xDE, 0xAD, 0x01 };
  uint32_t now = millis();
  portENTER_CRITICAL(&sFlockMux);
  sFlock.active = true;
  sFlock.muted = false;
  sFlock.testMode = true;
  sFlock.lastHitMs = now;
  sFlock.totalHits++;
  sFlock.rssi = -54;
  copyStrSafe(sFlock.radio, sizeof(sFlock.radio), "TEST");
  copyStrSafe(sFlock.kind, sizeof(sFlock.kind), "MOBILE CAR LPR");
  formatMacBuf(testMac, sFlock.mac);
  copyStrSafe(sFlock.label, sizeof(sFlock.label), "FLOCK-PATROL-TEST");
  sFlock.dirtyHit = true;
  sFlock.pendingPrint = true;
  sFlock.lastEventMs = 0;
  portEXIT_CRITICAL(&sFlockMux);
  fhCarouselForceRedraw();
}

FhFlockSnapshot fhFlockGetSnapshot() {
  FhFlockSnapshot snap;
  memset(&snap, 0, sizeof(snap));
  uint32_t now = millis();
  portENTER_CRITICAL(&sFlockMux);
  snap.active = sFlock.active;
  snap.muted = sFlock.muted;
  memcpy(snap.kind, sFlock.kind, sizeof(snap.kind));
  memcpy(snap.label, sFlock.label, sizeof(snap.label));
  memcpy(snap.mac, sFlock.mac, sizeof(snap.mac));
  memcpy(snap.radio, sFlock.radio, sizeof(snap.radio));
  snap.rssi = sFlock.rssi;
  snap.lastHitMs = sFlock.lastHitMs;
  snap.totalHits = sFlock.totalHits;
  snap.holdMs = sFlock.holdMs;
  if (sFlock.active) {
    uint32_t elapsed = now - sFlock.lastHitMs;
    uint32_t remMs = (elapsed >= sFlock.holdMs) ? 0 : (sFlock.holdMs - elapsed);
    snap.remSec = (remMs + 999UL) / 1000UL;
  } else {
    snap.remSec = 0;
  }
  portEXIT_CRITICAL(&sFlockMux);
  return snap;
}

void fhFlockAlarmService() {
  uint32_t now = millis();

  bool active = false;
  bool muted = false;
  bool expired = false;
  bool doEvent = false;
  bool doPrint = false;
  bool doSentry = false;
  FhFlockSnapshot snap;
  memset(&snap, 0, sizeof(snap));

  portENTER_CRITICAL(&sFlockMux);
  active = sFlock.active;
  muted = sFlock.muted;
  if (active) {
    uint32_t elapsed = now - sFlock.lastHitMs;
    if (elapsed >= sFlock.holdMs) {
      expired = true;
    } else {
      bool firstOrRefresh = (sFlock.lastEventMs == 0) ||
                            (sFlock.dirtyHit && (now - sFlock.lastEventMs >= 1400)) ||
                            (now - sFlock.lastEventMs >= 2500);
      if (firstOrRefresh) {
        sFlock.dirtyHit = false;
        sFlock.lastEventMs = now;
        doEvent = true;
      }
      if (sFlock.pendingPrint && (sFlock.lastPrintMs == 0 || now - sFlock.lastPrintMs >= 2500)) {
        sFlock.pendingPrint = false;
        sFlock.lastPrintMs = now;
        doPrint = true;
      }
      if (!sFlock.testMode && (sFlock.lastSentryMs == 0 || now - sFlock.lastSentryMs >= 30000)) {
        sFlock.lastSentryMs = now;
        doSentry = true;
      }
      snap.active = true;
      snap.muted = sFlock.muted;
      memcpy(snap.kind, sFlock.kind, sizeof(snap.kind));
      memcpy(snap.label, sFlock.label, sizeof(snap.label));
      memcpy(snap.mac, sFlock.mac, sizeof(snap.mac));
      memcpy(snap.radio, sFlock.radio, sizeof(snap.radio));
      snap.rssi = sFlock.rssi;
      snap.lastHitMs = sFlock.lastHitMs;
      snap.totalHits = sFlock.totalHits;
      snap.holdMs = sFlock.holdMs;
      uint32_t remMs = sFlock.holdMs - elapsed;
      snap.remSec = (remMs + 999UL) / 1000UL;
    }
  }
  portEXIT_CRITICAL(&sFlockMux);

  if (expired) {
    fhFlockClearNow(true);
    cliIO.println(F("[FLOCK/LPRD] Target fell out of range — alarm cleared."));
    return;
  }

  if (!active) return;

  // High-intensity ~9 Hz white LED strobe on Heltec GPIO 35 (stops immediately when muted!)
  #ifdef HELTEC_LED_PIN
    bool ledEn = settings_obj.loadSetting<bool>("EnableLED");
    if (ledEn && !muted) {
      digitalWrite(HELTEC_LED_PIN, ((now / 55) % 2) == 0 ? HIGH : LOW);
    } else {
      digitalWrite(HELTEC_LED_PIN, LOW);
    }
  #endif

  if (doPrint) {
    cliIO.println(String("[!! FLOCK/LPRD !!] ") + snap.kind + " [" + snap.radio + "] " +
                  String((int)snap.rssi) + " dBm " + snap.mac + " (" + snap.label + ")");
    fhCarouselForceRedraw();
  }

  if (doEvent && fieldhubIsSessionAuthed()) {
    emitFlockHitEvent(snap);
  }

  if (doSentry && fhSentryEnabled()) {
    fhSentryNotifyEvent(String("LPRD"), String(snap.mac),
                        String(snap.kind) + " " + snap.label + " " + String((int)snap.rssi) + "dBm");
  }
}

#endif // MARAUDER_HELTEC_BLE
