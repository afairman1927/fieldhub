#pragma once
#include <Arduino.h>

// Heltec WiFi LoRa 32 V4.3 R2 — ESP32-S3 hardware TWAI (CAN 2.0B) interface
// Uses two 100% free Header J3 GPIOs on the same rail as GNSS (38/39 untouched):
//   GPIO 4 = CAN_TX (connect to 3.3V CAN transceiver TX -> CANH differential bus)
//   GPIO 6 = CAN_RX (connect to 3.3V CAN transceiver RX -> CANL differential bus)
// Always wire through a 3.3V CAN transceiver (SN65HVD230 or TJA1051T/3) —
// NEVER wire raw automotive CANH/CANL directly to 3.3V ESP32-S3 pins.
static constexpr int FH_CAN_TX_PIN = 4;
static constexpr int FH_CAN_RX_PIN = 6;

void fhCanBegin();
bool fhCanStart(uint32_t kbps, bool obdReadOnly, String& errOut);
void fhCanStop();
void fhCanService();

bool fhCanIsActive();
bool fhCanIsObdMode();
uint32_t fhCanKbps();
uint32_t fhCanUniqueCount();
uint32_t fhCanFps();
uint32_t fhCanRxTotal();
String fhCanFilterHex();
void fhCanSetFilter(const String& hexOrClear);

// Emits @FH:CAN:{...} JSON with wiring pins, bitrate, FPS, OBD-II PIDs, and last 10 unique IDs.
void fhCanEmitJson();
String fhCanSummaryLine();
