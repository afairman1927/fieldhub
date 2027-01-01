#pragma once

#include <Arduino.h>
#include <stdint.h>
#include <stddef.h>

// Worldwide Stationary & Vehicle-Mounted FLOCK / ALPR / LPRD Proximity Alarm
// - Spinlock-protected, zero-allocation callback path (safe from Core 0 BLE & Wi-Fi ISRs).
// - Default 10-second hold window, repeating continuously while still in range.
// - Auto-clears strobing LED, flashing OLED, and Android radar/haptics once out of range.
// - Mute mode silences the Heltec strobing LED and Android radar/haptics WITHOUT stopping the OLED alert.

struct FhFlockSnapshot {
  bool active;
  bool muted;
  char kind[20];    // e.g. "FLOCK CAM", "FLOCK BATT", "MOBILE CAR LPR", "AXON FLEET", "GLOBAL ANPR"
  char label[32];   // SSID, BLE name, or serial
  char mac[18];     // "AA:BB:CC:DD:EE:FF"
  char radio[8];    // "BLE" or "WiFi"
  int8_t rssi;
  uint32_t lastHitMs;
  uint32_t totalHits;
  uint32_t holdMs;
  uint32_t remSec;
};

void fhFlockAlarmBegin();
void fhFlockAlarmService();

// Passive classifiers (ISR/callback safe — zero String heap allocation)
bool fhFlockClassifyBle(const uint8_t mac[6], const uint8_t* payload, size_t len,
                        const char* name, char* kindOut, size_t kindSz,
                        char* labelOut, size_t labelSz);

bool fhFlockClassifyWifi(const uint8_t mac[6], const uint8_t* frame, size_t len,
                         const char* ssid, char* kindOut, size_t kindSz,
                         char* labelOut, size_t labelSz);

// Record a verified hit (safe from Core 0 BLE / Wi-Fi callbacks)
void fhFlockRecordHit(const char* radio, const char* kind, const uint8_t mac[6],
                      const char* label, int8_t rssi);

// State queries & controls
bool fhFlockIsActive();
bool fhFlockIsMuted();
uint32_t fhFlockHoldSec();
void fhFlockSetHoldSec(uint32_t sec);
void fhFlockSetMuted(bool muted);
void fhFlockClearNow(bool emitClearEvent = true);
void fhFlockTriggerTest();
FhFlockSnapshot fhFlockGetSnapshot();
