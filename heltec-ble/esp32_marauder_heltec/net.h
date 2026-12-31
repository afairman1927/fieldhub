// FIELDHUB Reticulum networking over Heltec WiFi LoRa 32 V4.3 R2 (SX1262 + KCT8103L FEM, 915 MHz US band)
// plus optional Wi-Fi UDP when Marauder is not actively scanning Wi-Fi.
// Runs in its own FreeRTOS task on Core 0 so Wi-Fi/BLE capture and UI never block on LoRa TX/RX.
#pragma once
#include <Arduino.h>

struct RadioCfg {
  bool enabled;     // LoRa SX1262 + KCT8103L PA/LNA (OFF by default until antenna confirmed)
  float freq;       // MHz (US 915 MHz ISM band: 902.0 - 928.0)
  float bw;         // kHz (125, 250, 500)
  int sf;           // Spreading factor (7 - 12)
  int cr;           // Coding rate denominator (5 - 8)
  int power;        // SX1262 output dBm (-9 to 10; KCT8103L FEM adds gain on top)
  bool wifiUdp;     // Optional UDP transport on port 4242 when Wi-Fi STA/AP is active and idle
};

void netBegin();
RadioCfg netConfig();
String netSaveConfig(const RadioCfg& c);                       // "" = saved (restart to apply)
String netAnnounce();                                          // "" = queued
String netSend(const String& peerHex, const String& text);     // "" = queued
String netJson();
String netSummary();                                           // short OLED summary
String jsonStr(const String& s);
uint32_t netChangeSeq();                                       // increments on peer/msg/state changes
void netSetWifiBusy(bool busy);                                // pause UDP while Marauder owns Wi-Fi radio
