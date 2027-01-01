#pragma once
#include <Arduino.h>

struct MacIdentity {
  String vendor;
  String model;
  String category;
  bool isProtected = false;
  bool isCustom = false;
  bool isRandomized = false;
};

// Initialize local OUI database (/oui_db.csv) and protected IoT MAC list (/protected_macs.txt) on LittleFS.
void ouiDbBegin();

// Reload /oui_db.csv and /protected_macs.txt from LittleFS after an upload or edit.
void ouiDbReload();

// Resolve a MAC ("AA:BB:CC:DD:EE:FF" or 6-byte array) to Vendor, Model, Category, and Protected status.
MacIdentity ouiLookupStr(const String& macStr);
MacIdentity ouiLookupBytes(const uint8_t mac[6]);

// Normalize a MAC or 3-byte OUI string to uppercase colon-separated form ("" if invalid).
String ouiNormalize(const String& raw);

// Add/update a custom MAC or OUI entry in /oui_db.csv (persisted on LittleFS).
bool ouiSaveCustomEntry(const String& macOrOui, const String& vendor, const String& model, const String& category);

// Protected IoT sensor guardrail list (/protected_macs.txt) — prevents accidental disruption.
bool ouiIsProtectedStr(const String& macStr);
bool ouiIsProtectedBytes(const uint8_t mac[6]);
bool ouiSetProtected(const String& macStr, bool protect, const String& label = "");

// JSON summary of protected MACs and custom DB entry counts for BLE sync.
String ouiDbSummaryJson();
size_t ouiCustomCount();
size_t ouiProtectedCount();
