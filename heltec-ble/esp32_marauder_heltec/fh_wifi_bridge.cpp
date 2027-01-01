#include "fh_wifi_bridge.h"
#include "cli_io.h"
#include "fh_portal_sync.h"
#include "WiFiScan.h"

#include <WiFi.h>
#include <esp_system.h>

extern WiFiScan wifi_scan_obj;

static WiFiServer fhBridgeServer(FH_WIFI_BRIDGE_PORT);
static WiFiClient fhBridgeClient;
static bool fhBridgeRunning = false;
static String fhBridgeSsid = "";
static String fhBridgePass = "";

static String randomPass8() {
  static const char alphabet[] = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  String s;
  s.reserve(10);
  for (int i = 0; i < 10; i++) {
    s += alphabet[esp_random() % (sizeof(alphabet) - 1)];
  }
  return s;
}

bool fhWifiBridgeStart(String& outSsid, String& outPass, String& outIp) {
  if (fhBridgeRunning) {
    outSsid = fhBridgeSsid;
    outPass = fhBridgePass;
    outIp = WiFi.softAPIP().toString();
    return true;
  }

  // Stop any conflicting Wi-Fi portal/STA cleanly before spinning up temporary bridge AP
  fhPortalStop();
  WiFi.disconnect(true, false);
  delay(20);

  uint16_t suffix = (uint16_t)(esp_random() & 0xFFFF);
  char ssidBuf[24];
  snprintf(ssidBuf, sizeof(ssidBuf), "FIELDHUB-BT-%04X", (unsigned)suffix);
  fhBridgeSsid = String(ssidBuf);
  fhBridgePass = randomPass8();

  WiFi.mode(WIFI_AP);
  delay(30);
  bool ok = WiFi.softAP(fhBridgeSsid.c_str(), fhBridgePass.c_str(), 6, 0, 2);
  if (!ok) {
    WiFi.mode(WIFI_OFF);
    fhBridgeSsid = "";
    fhBridgePass = "";
    return false;
  }

  delay(80);
  fhBridgeServer.begin();
  fhBridgeServer.setNoDelay(true);
  fhBridgeRunning = true;

  outSsid = fhBridgeSsid;
  outPass = fhBridgePass;
  outIp = WiFi.softAPIP().toString();
  if (!outIp.length() || outIp == "0.0.0.0") outIp = "192.168.4.1";
  return true;
}

void fhWifiBridgeStop() {
  if (!fhBridgeRunning) return;
  if (fhBridgeClient && fhBridgeClient.connected()) {
    fhBridgeClient.flush();
    fhBridgeClient.stop();
  }
  fhBridgeServer.stop();
  fhBridgeRunning = false;
  fhBridgeSsid = "";
  fhBridgePass = "";
  WiFi.softAPdisconnect(true);
  delay(30);
  WiFi.mode(WIFI_OFF);
}

void fhWifiBridgeService() {
  if (!fhBridgeRunning) return;

  if (fhBridgeServer.hasClient()) {
    WiFiClient incoming = fhBridgeServer.available();
    if (incoming) {
      if (fhBridgeClient && fhBridgeClient.connected()) {
        fhBridgeClient.stop();
      }
      fhBridgeClient = incoming;
      fhBridgeClient.setNoDelay(true);
      // Announce immediate connection on TCP bridge
      String hello = "@FH:EVENT:{\"type\":\"wifi_bridge_ready\",\"ssid\":\"" + fhBridgeSsid + "\"}\n";
      fhBridgeClient.write((const uint8_t*)hello.c_str(), hello.length());
    }
  }

  if (fhBridgeClient && fhBridgeClient.connected()) {
    int budget = 256;
    uint8_t buf[64];
    while (budget > 0 && fhBridgeClient.available()) {
      int avail = fhBridgeClient.available();
      int want = avail > (int)sizeof(buf) ? (int)sizeof(buf) : avail;
      if (want > budget) want = budget;
      int got = fhBridgeClient.read(buf, want);
      if (got <= 0) break;
      cliIO.pushRawInput(buf, (size_t)got);
      budget -= got;
    }
  } else if (fhBridgeClient) {
    fhBridgeClient.stop();
  }
}

bool fhWifiBridgeActive() { return fhBridgeRunning; }

bool fhWifiBridgeClientConnected() {
  return fhBridgeRunning && fhBridgeClient && fhBridgeClient.connected();
}

String fhWifiBridgeSsid() { return fhBridgeSsid; }
String fhWifiBridgePass() { return fhBridgePass; }

size_t fhWifiBridgeWrite(const uint8_t* data, size_t len) {
  if (!fhBridgeRunning || !fhBridgeClient || !fhBridgeClient.connected() || !data || !len) return 0;
  return fhBridgeClient.write(data, len);
}
