#pragma once
#include <Arduino.h>

// Animated SSD1306 128x64 icon carousel, 2FA->AUTOMATION boot animation,
// 3-second auto-return live status screen with dynamic scanner counters,
// MAJOR 4/4 Auth capture alert, CAN Bus pinout screen, Stealth OLED mode,
// PRG button controller, and bidirectional BLE/Wi-Fi UI sync.
void fhCarouselBegin();
void fhCarouselService();
void fhCarouselEmitUi(const char* src = "board");
void fhCarouselEmitTargets();
void fhCarouselEmitScanResults();
void fhCarouselShowToast(const String& text, uint32_t durationMs = 1900);
void fhCarouselTriggerAuthAlert(const String& ssid, const String& bssid, uint32_t totalComplete);
void fhCarouselShowCanPinout();
bool fhCarouselNavById(const String& catId, int subIdx = -1, const char* src = "app");
void fhCarouselStep(int delta, const char* src = "app");
void fhCarouselSelect(const char* src = "app");
void fhCarouselBack(const char* src = "app");
void fhCarouselSetPhoneWdState(bool active);
void fhCarouselSetStealth(bool enabled);
bool fhCarouselIsStealth();
void fhCarouselForceRedraw();
