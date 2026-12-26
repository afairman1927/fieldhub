// Reticulum over Wi-Fi (UDP) and the V4.3 radio, running in its own task so the UART lanes never wait on LoRa.
#pragma once
#include <Arduino.h>
struct RadioCfg { bool enabled; float freq, bw; int sf, cr, power; };
void netBegin();
RadioCfg netConfig();
String netSaveConfig(const RadioCfg& c);                        // "" = saved (restart to apply)
String netAnnounce();                                           // "" = queued
String netSend(const String& peerHex, const String& text);      // "" = queued
String netJson();
String netSummary();                                            // short line for the OLED
String jsonStr(const String& s);
