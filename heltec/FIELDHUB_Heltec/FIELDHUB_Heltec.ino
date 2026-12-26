/*
  FIELDHUB - Heltec WiFi LoRa 32 V4.3 (ESP32-S3R2): link to CYD, capture store, web app, OLED.
  Reticulum runs in net.cpp (radio off until enabled in the web app). No BLE yet.
    Lane 1: GPIO47 RX <- CYD GPIO22      GPIO48 TX -> CYD GPIO35
    Lane 2: GPIO41 RX <- CYD GPIO21      GPIO42 TX -> CYD GPIO27
    GPIO38/39 are left untouched (reserved for the RP2040 CAN add-on).
*/
#include <Arduino.h>
#include <WiFi.h>
#include <WebServer.h>
#include <ESPmDNS.h>
#include <Preferences.h>
#include <U8g2lib.h>
#include "page.h"
#include "fieldlink_rx.h"
#include "net.h"

static constexpr int PIN_OLED_SDA = 17, PIN_OLED_SCL = 18, PIN_OLED_RST = 21;
static constexpr int PIN_VEXT = 36;                 // active LOW, powers the OLED
static constexpr int PIN_BUTTON = 0;
static constexpr int L1_RX = 47, L1_TX = 48, L2_RX = 41, L2_TX = 42;
static const char* AP_SSID = "HELTEC-CONTROL";
static const char* AP_PASSWORD = "heltec1234";      // change before flashing (min 8 chars)

// Clock/data passed here so U8g2 cannot fall back to the default I2C pins (GPIO4 is our CYD RX).
U8G2_SSD1306_128X64_NONAME_F_HW_I2C oled(U8G2_R0, PIN_OLED_RST, PIN_OLED_SCL, PIN_OLED_SDA);
HardwareSerial Lane1(1), Lane2(2);
WebServer server(80);
Preferences prefs;

static constexpr int SLOTS = 6;
// Passive / housekeeping Marauder commands only.
static const char* ALLOWED[] = {"stopscan","scanall","sniffbeacon","sniffprobe","sniffraw",
  "sniffdeauth","sniffbt","remoteid","wardrive","packetcount","channel","list","info","gps",
  "gpsdata","nmea","gpspoi","gpstracker","ls","led","brightness","reboot","help"};

String cydLog; uint32_t logTotal = 0; String lastAction = "Ready", scanName;
String queueText; uint32_t nextAt = 0;
struct { bool fix = false; int sats = 0; String lat = "0", lon = "0"; uint32_t lost = 0, sderr = 0, backlog = 0, skipped = 0, at = 0; } cyd;
struct Lane { HardwareSerial* port; fl::Parser parser; uint32_t bytes = 0, lastBytes = 0, rate = 0, seen = 0; };
Lane lanes[2];
fl::Receiver store;
struct Op { uint32_t id, at; String name; const char* status; };
Op ops[8]; uint32_t opSeq = 0;
bool cydOnline() { return cyd.at && millis() - cyd.at < 5000; }
bool laneUp(int i) { return lanes[i].seen && millis() - lanes[i].seen < 5000; }
void opStart(const String& name, const char* status) { ops[opSeq % 8] = Op{opSeq + 1, millis() / 1000, name, status}; opSeq++; }
void opClose(const char* status) { for (auto& o : ops) if (o.id && !strcmp(o.status, "running")) o.status = status; }

// ---------- CYD commands and macros ----------
bool isScan(const String& v) {
  return v.startsWith("scan") || v.startsWith("sniff") || v == "wardrive" || v == "packetcount" ||
         v == "remoteid" || v == "gpstracker";
}
String verbOf(const String& line) {
  int sp = line.indexOf(' ');
  String v = sp < 0 ? line : line.substring(0, sp);
  v.toLowerCase();
  return v;
}
void sendCyd(const String& line) {
  Lane1.print(line + "\n");
  String v = verbOf(line);
  if (v == "stopscan" || v == "reboot") scanName = "";
  else if (isScan(v)) scanName = v;
  lastAction = "Sent: " + line;
}
void stopAll() { queueText = ""; opClose("stopped"); sendCyd("stopscan"); }

// Returns "" if valid, otherwise the reason.
String checkMacro(const String& text) {
  int start = 0;
  while (start < (int)text.length()) {
    int end = text.indexOf('\n', start);
    if (end < 0) end = text.length();
    String line = text.substring(start, end); line.trim();
    start = end + 1;
    if (!line.length()) continue;
    String v = verbOf(line);
    if (v == "wait") {
      long ms = line.substring(4).toInt();
      if (ms < 1 || ms > 600000) return "wait needs 1-600000 ms";
      continue;
    }
    bool ok = false;
    for (const char* a : ALLOWED) if (v == a) { ok = true; break; }
    if (!ok) return "command not allowed: " + v;
  }
  return "";
}
String slotName(int i) { return prefs.getString(("n" + String(i)).c_str(), ""); }
String slotCmds(int i) { return prefs.getString(("c" + String(i)).c_str(), ""); }
bool runMacro(int i) {
  String c = slotCmds(i);
  if (!c.length()) { lastAction = "Macro " + String(i + 1) + " is empty"; return false; }
  queueText = c + "\n"; nextAt = millis();
  lastAction = "Running " + slotName(i);
  opClose("replaced"); opStart(slotName(i).length() ? slotName(i) : "Macro " + String(i + 1), "running");
  return true;
}
void serviceMacro() {
  if (!queueText.length() || (int32_t)(millis() - nextAt) < 0) return;
  int end = queueText.indexOf('\n');
  String line = queueText.substring(0, end); line.trim();
  queueText.remove(0, end + 1);
  if (!queueText.length()) opClose("commands sent");
  if (!line.length()) return;
  if (verbOf(line) == "wait") { nextAt = millis() + line.substring(4).toInt(); return; }
  sendCyd(line);
  nextAt = millis() + 300;
}
void parseStatus(const uint8_t* p, size_t n) {
  char t[200]; if (n >= sizeof(t)) return;
  memcpy(t, p, n); t[n] = 0;
  int fix, sats; char lat[20], lon[20]; unsigned lost, sderr, backlog, skipped;
  if (sscanf(t, "fix=%d sats=%d lat=%19s lon=%19s lost=%u sderr=%u backlog=%u skipped=%u",
             &fix, &sats, lat, lon, &lost, &sderr, &backlog, &skipped) != 8) return;
  cyd.fix = fix; cyd.sats = sats; cyd.lat = lat; cyd.lon = lon; cyd.lost = lost;
  cyd.sderr = sderr; cyd.backlog = backlog; cyd.skipped = skipped; cyd.at = millis();
}
void serviceLanes() {
  for (int i = 0; i < 2; i++) {
    Lane& l = lanes[i];
    int budget = 2048;
    while (budget-- && l.port->available()) {
      uint8_t c = l.port->read();
      l.bytes++;
      int r = l.parser.feed(c, millis());
      if (r == 1) {
        l.seen = millis();
        if (l.parser.type == fl::STATUS) parseStatus(l.parser.payload(), l.parser.len);
        if (l.parser.type == fl::DATA) {
          uint8_t reply[8], out[8 + fl::OVERHEAD];
          uint8_t t = store.data(l.parser.payload(), l.parser.len, reply);
          l.port->write(out, fl::encode(out, t, reply, 8));
        }
      } else if (r < 0 && i == 0 && (c == '\n' || (c >= 32 && c < 127))) { cydLog += (char)c; logTotal++; }
    }
  }
  if (cydLog.length() > 8000) cydLog.remove(0, cydLog.length() - 6000);
  static uint32_t last = 0;
  if (millis() - last >= 1000) {
    last = millis();
    for (auto& l : lanes) { l.rate = l.bytes - l.lastBytes; l.lastBytes = l.bytes; }
  }
}

// ---------- Web ----------
#define js jsonStr
// Custom header blocks cross-site form posts from other pages.
bool authed() {
  // Clients on the Heltec's own access point already know the Wi-Fi password; anyone else must log in.
  IPAddress ip = server.client().remoteIP(), ap = WiFi.softAPIP();
  if (ip[0] == ap[0] && ip[1] == ap[1] && ip[2] == ap[2]) return true;
  if (server.authenticate("fieldhub", AP_PASSWORD)) return true;
  server.requestAuthentication(); return false;
}
bool fromApp() {
  if (!authed()) return false;
  if (server.hasHeader("X-Heltec")) return true;
  server.send(403, "text/plain", "Forbidden"); return false;
}
int slotArg() {
  String v = server.arg("i");
  return (v.length() == 1 && v[0] >= '0' && v[0] < '0' + SLOTS) ? v.toInt() : -1;
}
void setupWeb() {
  server.on("/", HTTP_GET, [] { if (!authed()) return; server.send_P(200, "text/html; charset=utf-8", PAGE); });
  server.on("/api/status", HTTP_GET, [] {
    if (!authed()) return;
    String j = "{\"cyd\":" + String(cydOnline() ? "true" : "false") + ",\"fix\":" + (cyd.fix ? "true" : "false") +
      ",\"sats\":" + cyd.sats + ",\"lat\":" + js(cyd.lat) + ",\"lon\":" + js(cyd.lon) +
      ",\"lost\":" + cyd.lost + ",\"sderr\":" + cyd.sderr + ",\"backlog\":" + cyd.backlog +
      ",\"skipped\":" + cyd.skipped + ",\"scan\":" + js(scanName) + ",\"action\":" + js(lastAction) +
      ",\"uptime\":" + (millis() / 1000) + ",\"heap\":" + ESP.getFreeHeap() + ",\"psram\":" + ESP.getFreePsram() +
      ",\"sta\":" + js(WiFi.status() == WL_CONNECTED ? WiFi.localIP().toString() : String("")) + ",\"held\":" + store.held + ",\"budget\":" + store.budget +
      ",\"busy\":" + store.busy + ",\"dups\":" + store.dups + ",\"lanes\":[";
    for (int i = 0; i < 2; i++)
      j += String(i ? "," : "") + "{\"up\":" + (laneUp(i) ? "true" : "false") + ",\"rate\":" + lanes[i].rate +
           ",\"bytes\":" + lanes[i].bytes + ",\"bad\":" + lanes[i].parser.badFrames + "}";
    j += "],\"files\":[";
    bool first = true;
    for (auto& f : store.files) if (f.used) {
      j += String(first ? "" : ",") + "{\"id\":" + f.id + ",\"name\":" + js(f.name) + ",\"size\":" + f.have + "}";
      first = false;
    }
    j += "],\"ops\":[";
    first = true;
    for (auto& o : ops) if (o.id) {
      j += String(first ? "" : ",") + "{\"id\":" + o.id + ",\"at\":" + o.at + ",\"name\":" + js(o.name) + ",\"status\":" + js(o.status) + "}";
      first = false;
    }
    server.send(200, "application/json", j + "]}");
  });
  server.on("/capture", HTTP_GET, [] {
    if (!authed()) return;
    fl::RxFile* f = store.byId(strtoul(server.arg("id").c_str(), nullptr, 10));
    if (!f) { server.send(404, "text/plain", "Not found"); return; }
    String name = f->name; name = name.substring(name.lastIndexOf('/') + 1); name.replace("\"", "");
    server.sendHeader("Content-Disposition", "attachment; filename=\"" + name + "\"");
    server.setContentLength(f->have);
    server.send(200, "application/octet-stream", "");
    server.client().write(f->data, f->have);
  });
  server.on("/api/delete", HTTP_POST, [] {
    if (!fromApp()) return;
    uint32_t id = strtoul(server.arg("id").c_str(), nullptr, 10);
    for (int i = 0; i < fl::STORE; i++) if (store.files[i].used && store.files[i].id == id) store.drop(i);
    server.send(200, "text/plain", "Deleted");
  });
  server.on("/api/macros", HTTP_GET, [] {
    if (!authed()) return;
    String j = "[";
    for (int i = 0; i < SLOTS; ++i)
      j += String(i ? "," : "") + "{\"name\":" + js(slotName(i)) + ",\"cmds\":" + js(slotCmds(i)) + "}";
    server.send(200, "application/json", j + "]");
  });
  server.on("/api/macro", HTTP_POST, [] {
    if (!fromApp()) return;
    int i = slotArg();
    String name = server.arg("name"), cmds = server.arg("cmds");
    cmds.replace("\r", "");
    if (i < 0 || name.length() > 16 || cmds.length() > 500) { server.send(400, "text/plain", "Too long or bad slot"); return; }
    String why = checkMacro(cmds);
    if (why.length()) { server.send(400, "text/plain", why); return; }
    prefs.putString(("n" + String(i)).c_str(), name);
    prefs.putString(("c" + String(i)).c_str(), cmds);
    server.send(200, "text/plain", "Saved");
  });
  server.on("/api/run", HTTP_POST, [] {
    if (!fromApp()) return;
    int i = slotArg();
    bool ok = i >= 0 && runMacro(i);
    server.send(ok ? 200 : 400, "text/plain", ok ? "Running" : "Empty slot");
  });
  server.on("/api/stop", HTTP_POST, [] { if (!fromApp()) return; stopAll(); server.send(200, "text/plain", "Stop sent"); });
  server.on("/api/log", HTTP_GET, [] {
    if (!authed()) return;
    uint32_t from = strtoul(server.arg("from").c_str(), nullptr, 10), start = logTotal - cydLog.length();
    if (from < start || from > logTotal) from = start;
    server.send(200, "application/json", "{\"n\":" + String(logTotal) + ",\"t\":" + js(cydLog.substring(from - start)) + "}");
  });
  server.on("/api/cmd", HTTP_POST, [] {
    if (!fromApp()) return;
    String line = server.arg("cmd"); line.trim();
    if (!line.length() || line.length() > 120 || line.indexOf('\n') >= 0) { server.send(400, "text/plain", "One command, up to 120 characters"); return; }
    String why = checkMacro(line);
    if (why.length() || verbOf(line) == "wait") { server.send(400, "text/plain", why.length() ? why : "wait is for macros"); return; }
    if (!cydOnline()) { server.send(409, "text/plain", "CYD is not responding"); return; }
    sendCyd(line);
    server.send(200, "text/plain", "Sent");
  });
  server.on("/api/net", HTTP_GET, [] { if (!authed()) return; server.send(200, "application/json", netJson()); });
  server.on("/api/announce", HTTP_POST, [] {
    if (!fromApp()) return;
    String why = netAnnounce();
    server.send(why.length() ? 409 : 200, "text/plain", why.length() ? why : "Announcing");
  });
  server.on("/api/send", HTTP_POST, [] {
    if (!fromApp()) return;
    String why = netSend(server.arg("to"), server.arg("text"));
    server.send(why.length() ? 400 : 200, "text/plain", why.length() ? why : "Queued");
  });
  server.on("/api/radio", HTTP_POST, [] {
    if (!fromApp()) return;
    RadioCfg c = {server.arg("on") == "1", server.arg("freq").toFloat(), server.arg("bw").toFloat(),
                  (int)server.arg("sf").toInt(), (int)server.arg("cr").toInt(), (int)server.arg("power").toInt()};
    String why = netSaveConfig(c);
    if (why.length()) { server.send(400, "text/plain", why); return; }
    server.send(200, "text/plain", "Saved, restarting");
    delay(300); ESP.restart();
  });
  server.on("/api/wifi", HTTP_POST, [] {
    if (!fromApp()) return;
    String ssid = server.arg("ssid"), pass = server.arg("pass");
    if (ssid.length() > 32 || pass.length() > 63) { server.send(400, "text/plain", "Too long"); return; }
    prefs.putString("ssid", ssid); prefs.putString("pass", pass);
    server.send(200, "text/plain", "Saved, restarting");
    delay(300); ESP.restart();
  });
  static const char* headers[] = {"X-Heltec"};
  server.collectHeaders(headers, 1);
  server.begin();
}

// ---------- Button and OLED ----------
// short press: next item, 0.65-5 s: select, 5 s hold: stopscan
static constexpr int MENU_COUNT = 1 + SLOTS + 1;
int menu = 0;
String menuLabel(int m) {
  if (m == 0) return "Status";
  if (m == MENU_COUNT - 1) return "Restart";
  String n = slotName(m - 1);
  return "M" + String(m) + " " + (n.length() ? n : String("(empty)"));
}
void selectMenu() {
  if (menu == MENU_COUNT - 1) ESP.restart();
  else if (menu > 0) runMacro(menu - 1);
}
void serviceButton() {
  static bool raw = HIGH, stable = HIGH, held = false;
  static uint32_t changed = 0, downAt = 0;
  uint32_t now = millis();
  bool r = digitalRead(PIN_BUTTON);
  if (r != raw) { raw = r; changed = now; }
  if (now - changed >= 35 && r != stable) {
    stable = r;
    if (stable == LOW) { downAt = now; held = false; }
    else if (!held) { if (now - downAt >= 650) selectMenu(); else menu = (menu + 1) % MENU_COUNT; }
  }
  if (stable == LOW && !held && now - downAt >= 5000) { held = true; stopAll(); }
}
void drawOled() {
  oled.clearBuffer();
  oled.setFont(u8g2_font_6x12_tf);
  oled.drawStr(0, 10, ("> " + menuLabel(menu)).c_str());
  oled.drawHLine(0, 13, 128);
  String g = !cydOnline() ? String("GPS: --") : cyd.fix ? "GPS: fix, " + String(cyd.sats) + " sats" : String("GPS: searching");
  oled.drawStr(0, 26, g.c_str());
  oled.drawStr(0, 38, ("L1:" + String(laneUp(0) ? "up " : "-- ") + "L2:" + String(laneUp(1) ? "up" : "--")).c_str());
  oled.drawStr(0, 50, ("CYD: " + (!cydOnline() ? String("not responding") : scanName.length() ? scanName : String("connected"))).c_str());
  oled.drawStr(0, 62, (netSummary() + " " + String(store.held / 1024) + "kB").c_str());
  oled.sendBuffer();
}

void setup() {
  Serial.begin(115200);
  pinMode(PIN_BUTTON, INPUT_PULLUP);
  pinMode(PIN_VEXT, OUTPUT); digitalWrite(PIN_VEXT, LOW);
  delay(100);
  oled.begin();
  lanes[0].port = &Lane1; lanes[1].port = &Lane2;
  Lane1.setRxBufferSize(4096); Lane2.setRxBufferSize(4096);
  Lane1.begin(fl::BAUD, SERIAL_8N1, L1_RX, L1_TX);
  Lane2.begin(fl::BAUD, SERIAL_8N1, L2_RX, L2_TX);
  store.grow = ps_realloc;
  prefs.begin("heltec-ctl", false);
  String ssid = prefs.getString("ssid", "");
  WiFi.mode(ssid.length() ? WIFI_AP_STA : WIFI_AP);
  WiFi.softAP(AP_SSID, AP_PASSWORD);
  if (ssid.length()) WiFi.begin(ssid.c_str(), prefs.getString("pass", "").c_str());
  MDNS.begin("fieldhub");
  setupWeb();
  netBegin();
}

void loop() {
  static uint32_t drawn = 0;
  server.handleClient();
  serviceLanes();
  serviceMacro();
  serviceButton();
  if (millis() - drawn >= 500) { drawn = millis(); drawOled(); }
  delay(2);
}
