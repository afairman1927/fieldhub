#pragma once
#include <Arduino.h>

// Temporary Heltec SoftAP + TCP line bridge (port 7337) used during long (>60s)
// or untimed Bluetooth scans so the Android companion app stays connected live
// while NimBLE is dedicated to Marauder BLE scanning.
static constexpr uint16_t FH_WIFI_BRIDGE_PORT = 7337;

bool fhWifiBridgeStart(String& outSsid, String& outPass, String& outIp);
void fhWifiBridgeStop();
void fhWifiBridgeService();

bool fhWifiBridgeActive();
bool fhWifiBridgeClientConnected();
String fhWifiBridgeSsid();
String fhWifiBridgePass();

// Low-level TX helper called by CliIO::flush() when BLE is suspended.
size_t fhWifiBridgeWrite(const uint8_t* data, size_t len);
