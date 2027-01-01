#pragma once
#include <Arduino.h>

// LittleFS target watchlist (/watchlist.txt) and Off-Grid 915 MHz LoRa Sentry alert engine.
void fhWatchlistBegin();
void fhWatchlistService();

bool fhWatchAddOrRemove(const String& key, bool add, const String& label);
bool fhWatchMatches(const String& mac, const String& name, String* matchedLabelOut = nullptr);
size_t fhWatchCount();

bool fhSentryEnabled();
String fhSentryPeer();
void fhSentrySet(bool enabled, const String& peer32Hex);

// Trigger a rate-limited alert (OLED toast + LED + BLE @FH:EVENT + optional LoRa Sentry push).
void fhSentryNotifyEvent(const String& category, const String& key, const String& detail);

// Build and emit @FH:WATCHLIST:{...} JSON.
void fhWatchlistEmitJson();
String fhBuildCompactTelemetryLine();
