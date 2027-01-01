#pragma once
#include <Arduino.h>

// Temporary Heltec SoftAP + TCP line bridge (port 7337) used during untimed or >60s
// Bluetooth scans so the Android companion app stays connected live while NimBLE is
// dedicated to Marauder BLE scanning.
static constexpr uint16_t FH_WIFI_BRIDGE_PORT = 7337;

// Two-phase zero-OOM startup:
// 1. fhWifiBridgePrepare() creates SSID/pass with zero Wi-Fi RAM while BLE is still up.
// 2. After BLE NimBLEDevice::deinit(true) frees ~45 KB DRAM, call fhWifiBridgeStartPrepared().
void fhWifiBridgePrepare(String& outSsid, String& outPass, String& outIp);
bool fhWifiBridgeStartPrepared();
bool fhWifiBridgeStart(String& outSsid, String& outPass, String& outIp);
void fhWifiBridgeStop();
void fhWifiBridgeService();

bool fhWifiBridgeActive();
bool fhWifiBridgeClientConnected();
String fhWifiBridgeSsid();
String fhWifiBridgePass();

// Low-level TX helper called by CliIO::flush() when BLE is suspended.
size_t fhWifiBridgeWrite(const uint8_t* data, size_t len);
