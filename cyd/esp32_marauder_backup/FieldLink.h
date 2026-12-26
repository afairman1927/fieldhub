#pragma once
#include <Arduino.h>
#include <FS.h>
void flBegin();                                   // brings up both lanes (UART0: RX35 TX22, UART1: RX27 TX21)
void flService();                                 // call every loop
String flTakeLine();                              // next CLI command received on lane 1, or ""
void flCommit(fs::FS* fs, const char* name, uint32_t size);
void flLost(uint32_t records);                    // confirmed software drop
void flSdError();
