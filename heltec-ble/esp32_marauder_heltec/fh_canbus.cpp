#include "fh_canbus.h"
#include "cli_io.h"
#include "net.h"
#include "fh_wifi_bridge.h"

#include <driver/twai.h>

static constexpr int FH_CAN_MAX_IDS = 32;

struct CanIdSlot {
  uint32_t id = 0;
  bool ext = false;
  uint8_t dlc = 0;
  uint8_t data[8] = {};
  uint32_t count = 0;
  uint32_t lastMs = 0;
  uint32_t dtMs = 0;
};

static bool canActive = false;
static bool canObdMode = false;
static uint32_t canBitrateKbps = 500;
static uint32_t canRxTotal = 0;
static uint32_t canFramesThisSec = 0;
static uint32_t canFps = 0;
static uint32_t canLastFpsMs = 0;
static uint32_t canLastEmitMs = 0;
static uint32_t canLastObdPollMs = 0;
static uint32_t canLastConsoleMs = 0;
static uint8_t canObdPidStep = 0;

static bool canHasFilter = false;
static uint32_t canFilterId = 0;

static CanIdSlot canSlots[FH_CAN_MAX_IDS];
static int canSlotCount = 0;

// Read-only standard SAE J1979 Mode 01 OBD-II telemetry
static int obdRpm = -1;
static int obdKph = -1;
static int obdCoolantC = -999;
static int obdThrottlePct = -1;
static int obdLoadPct = -1;

static const uint8_t OBD_PIDS[5] = { 0x0C, 0x0D, 0x05, 0x11, 0x04 };

static bool canTransportLinked() {
  return (cliIO.linked && !cliIO.suspended) || fhWifiBridgeClientConnected();
}

static String formatCanIdHex(uint32_t id, bool ext) {
  char buf[12];
  if (ext) snprintf(buf, sizeof(buf), "%08lX", (unsigned long)id);
  else     snprintf(buf, sizeof(buf), "%03lX", (unsigned long)id);
  return String(buf);
}

static String formatDataHex(const uint8_t* data, uint8_t dlc, bool spaced) {
  String s;
  if (dlc > 8) dlc = 8;
  for (uint8_t i = 0; i < dlc; i++) {
    char b[4];
    snprintf(b, sizeof(b), "%02X", data[i]);
    if (spaced && i > 0) s += ' ';
    s += b;
  }
  return s;
}

static void recordCanFrame(const twai_message_t& msg) {
  uint32_t now = millis();
  canRxTotal++;
  canFramesThisSec++;

  bool ext = (msg.extd != 0);
  int found = -1;
  int oldestIdx = 0;
  uint32_t oldestMs = 0xFFFFFFFFUL;
  for (int i = 0; i < canSlotCount; i++) {
    if (canSlots[i].id == msg.identifier && canSlots[i].ext == ext) {
      found = i;
      break;
    }
    if (canSlots[i].lastMs < oldestMs) {
      oldestMs = canSlots[i].lastMs;
      oldestIdx = i;
    }
  }

  int target = found;
  if (target < 0) {
    if (canSlotCount < FH_CAN_MAX_IDS) {
      target = canSlotCount++;
      canSlots[target].count = 0;
    } else {
      target = oldestIdx;
      canSlots[target].count = 0;
    }
  }
  CanIdSlot& slot = canSlots[target];
  slot.dtMs = (slot.count > 0 && now >= slot.lastMs) ? (now - slot.lastMs) : 0;
  slot.id = msg.identifier;
  slot.ext = ext;
  slot.dlc = msg.data_length_code > 8 ? 8 : msg.data_length_code;
  memcpy(slot.data, msg.data, slot.dlc);
  slot.count++;
  slot.lastMs = now;

  // Decode standard read-only OBD-II Mode 01 response (0x7E8..0x7EF)
  if (!ext && msg.identifier >= 0x7E8 && msg.identifier <= 0x7EF && slot.dlc >= 4) {
    if (msg.data[1] == 0x41) {
      uint8_t pid = msg.data[2];
      uint8_t A = msg.data[3];
      uint8_t B = slot.dlc >= 5 ? msg.data[4] : 0;
      if (pid == 0x0C && slot.dlc >= 5) {
        obdRpm = ((int)A * 256 + (int)B) / 4;
      } else if (pid == 0x0D) {
        obdKph = (int)A;
      } else if (pid == 0x05) {
        obdCoolantC = (int)A - 40;
      } else if (pid == 0x11) {
        obdThrottlePct = ((int)A * 100) / 255;
      } else if (pid == 0x04) {
        obdLoadPct = ((int)A * 100) / 255;
      }
    }
  }

  // Emit candump-compatible console line (throttled when unfiltered to keep BLE smooth)
  bool matchFilter = !canHasFilter || (msg.identifier == canFilterId);
  if (matchFilter && (canHasFilter || (now - canLastConsoleMs >= 120))) {
    canLastConsoleMs = now;
    char ts[20];
    snprintf(ts, sizeof(ts), "(%lu.%03lu) can0 ", (unsigned long)(now / 1000UL), (unsigned long)(now % 1000UL));
    cliIO.println(String(ts) + formatCanIdHex(msg.identifier, ext) + "#" + formatDataHex(slot.data, slot.dlc, false));
  }
}

static void sendObdReadQuery(uint8_t pid) {
  twai_message_t req = {};
  req.identifier = 0x7DF;
  req.extd = 0;
  req.rtr = 0;
  req.data_length_code = 8;
  req.data[0] = 0x02;
  req.data[1] = 0x01; // Mode 01: Show current diagnostic data (read-only)
  req.data[2] = pid;
  req.data[3] = 0x55;
  req.data[4] = 0x55;
  req.data[5] = 0x55;
  req.data[6] = 0x55;
  req.data[7] = 0x55;
  twai_transmit(&req, pdMS_TO_TICKS(10));
}

void fhCanBegin() {
  canActive = false;
  canSlotCount = 0;
}

bool fhCanStart(uint32_t kbps, bool obdReadOnly, String& errOut) {
  fhCanStop();

  twai_timing_config_t t_config;
  if (kbps == 125) {
    t_config = TWAI_TIMING_CONFIG_125KBITS();
  } else if (kbps == 250) {
    t_config = TWAI_TIMING_CONFIG_250KBITS();
  } else if (kbps == 1000) {
    t_config = TWAI_TIMING_CONFIG_1MBITS();
  } else {
    kbps = 500;
    t_config = TWAI_TIMING_CONFIG_500KBITS();
  }

  twai_mode_t mode = obdReadOnly ? TWAI_MODE_NORMAL : TWAI_MODE_LISTEN_ONLY;
  twai_general_config_t g_config = TWAI_GENERAL_CONFIG_DEFAULT(
      (gpio_num_t)FH_CAN_TX_PIN, (gpio_num_t)FH_CAN_RX_PIN, mode);
  g_config.rx_queue_len = 32;
  g_config.tx_queue_len = 4;

  twai_filter_config_t f_config = TWAI_FILTER_CONFIG_ACCEPT_ALL();

  esp_err_t err = twai_driver_install(&g_config, &t_config, &f_config);
  if (err != ESP_OK) {
    errOut = "TWAI install failed (" + String((int)err) + ")";
    return false;
  }
  err = twai_start();
  if (err != ESP_OK) {
    twai_driver_uninstall();
    errOut = "TWAI start failed (" + String((int)err) + ")";
    return false;
  }

  canActive = true;
  canObdMode = obdReadOnly;
  canBitrateKbps = kbps;
  canRxTotal = 0;
  canFramesThisSec = 0;
  canFps = 0;
  canSlotCount = 0;
  obdRpm = -1;
  obdKph = -1;
  obdCoolantC = -999;
  obdThrottlePct = -1;
  obdLoadPct = -1;
  canLastFpsMs = millis();
  canLastEmitMs = 0;
  canLastObdPollMs = 0;

  cliIO.println("[CAN] Started " + String(kbps) + " kbps (" +
                String(obdReadOnly ? "OBD-II Read-Only" : "Listen-Only Passive") +
                ") — CANH -> XCVR -> Pin " + String(FH_CAN_TX_PIN) +
                " (TX), CANL -> XCVR -> Pin " + String(FH_CAN_RX_PIN) + " (RX)");
  return true;
}

void fhCanStop() {
  if (!canActive) return;
  twai_stop();
  twai_driver_uninstall();
  canActive = false;
  canFps = 0;
  cliIO.println(F("[CAN] Stopped TWAI driver."));
}

void fhCanService() {
  if (!canActive) return;
  uint32_t now = millis();

  // Drain up to 24 frames per loop iteration so main loop stays snappy
  twai_message_t msg;
  for (int i = 0; i < 24; i++) {
    if (twai_receive(&msg, 0) != ESP_OK) break;
    recordCanFrame(msg);
  }

  // Read-only SAE J1979 Mode 01 PID cycle (4 Hz)
  if (canObdMode && (now - canLastObdPollMs >= 250)) {
    canLastObdPollMs = now;
    sendObdReadQuery(OBD_PIDS[canObdPidStep % 5]);
    canObdPidStep++;
  }

  // Rolling 1-second FPS window
  if (now - canLastFpsMs >= 1000) {
    canFps = canFramesThisSec;
    canFramesThisSec = 0;
    canLastFpsMs = now;
  }

  // Emit periodic telemetry to Android
  if (now - canLastEmitMs >= 700) {
    canLastEmitMs = now;
    fhCanEmitJson();
  }
}

bool fhCanIsActive() { return canActive; }
bool fhCanIsObdMode() { return canObdMode; }
uint32_t fhCanKbps() { return canBitrateKbps; }
uint32_t fhCanUniqueCount() { return (uint32_t)canSlotCount; }
uint32_t fhCanFps() { return canFps; }
uint32_t fhCanRxTotal() { return canRxTotal; }

String fhCanFilterHex() {
  if (!canHasFilter) return "";
  return formatCanIdHex(canFilterId, canFilterId > 0x7FF);
}

void fhCanSetFilter(const String& hexOrClear) {
  String s = hexOrClear;
  s.trim();
  s.toLowerCase();
  if (!s.length() || s == "clear" || s == "none" || s == "all") {
    canHasFilter = false;
    canFilterId = 0;
    return;
  }
  if (s.startsWith("0x")) s = s.substring(2);
  char* endp = nullptr;
  unsigned long val = strtoul(s.c_str(), &endp, 16);
  if (endp && endp != s.c_str()) {
    canFilterId = (uint32_t)val;
    canHasFilter = true;
  }
}

void fhCanEmitJson() {
  if (!canTransportLinked()) return;

  // Sort indices by most recent lastMs descending and take up to 16
  int order[FH_CAN_MAX_IDS];
  int cnt = 0;
  for (int i = 0; i < canSlotCount; i++) {
    if (canHasFilter && canSlots[i].id != canFilterId) continue;
    order[cnt++] = i;
  }
  for (int i = 0; i < cnt; i++) {
    for (int j = i + 1; j < cnt; j++) {
      if (canSlots[order[j]].lastMs > canSlots[order[i]].lastMs) {
        int tmp = order[i]; order[i] = order[j]; order[j] = tmp;
      }
    }
  }

  String j = "@FH:CAN:{";
  j += "\"active\":" + String(canActive ? "true" : "false");
  j += ",\"mode\":" + jsonStr(canObdMode ? "obd" : "listen");
  j += ",\"kbps\":" + String(canBitrateKbps);
  j += ",\"txPin\":" + String(FH_CAN_TX_PIN);
  j += ",\"rxPin\":" + String(FH_CAN_RX_PIN);
  j += ",\"rxTotal\":" + String(canRxTotal);
  j += ",\"fps\":" + String(canFps);
  j += ",\"uniq\":" + String(canSlotCount);
  j += ",\"filter\":" + jsonStr(fhCanFilterHex());
  j += ",\"obd\":{\"rpm\":" + String(obdRpm) +
       ",\"kph\":" + String(obdKph) +
       ",\"coolant\":" + String(obdCoolantC) +
       ",\"throttle\":" + String(obdThrottlePct) +
       ",\"load\":" + String(obdLoadPct) + "}";
  j += ",\"ids\":[";
  int limit = cnt > 16 ? 16 : cnt;
  for (int k = 0; k < limit; k++) {
    const CanIdSlot& s = canSlots[order[k]];
    j += String(k ? "," : "") + "{\"id\":" + jsonStr(formatCanIdHex(s.id, s.ext)) +
         ",\"ext\":" + String(s.ext ? "true" : "false") +
         ",\"dlc\":" + String(s.dlc) +
         ",\"data\":" + jsonStr(formatDataHex(s.data, s.dlc, true)) +
         ",\"cnt\":" + String(s.count) +
         ",\"dt\":" + String(s.dtMs) + "}";
  }
  j += "]}";
  cliIO.sendCtrlLine(j);
}

String fhCanSummaryLine() {
  if (!canActive) return "CANH:Pin4 CANL:Pin6";
  return String(canBitrateKbps) + "k IDs:" + String(canSlotCount) + " " + String(canFps) + "fps";
}
