#pragma once
#include <Arduino.h>

// Animated SSD1306 128x64 icon carousel, PRG button controller, and bidirectional BLE UI sync.
void fhCarouselBegin();
void fhCarouselService();
void fhCarouselEmitUi(const char* src = "board");
void fhCarouselEmitTargets();
void fhCarouselShowToast(const String& text, uint32_t durationMs = 1900);
bool fhCarouselNavById(const String& catId, int subIdx = -1, const char* src = "app");
void fhCarouselStep(int delta, const char* src = "app");
void fhCarouselSelect(const char* src = "app");
void fhCarouselBack(const char* src = "app");
void fhCarouselSetPhoneWdState(bool active);
void fhCarouselForceRedraw();
