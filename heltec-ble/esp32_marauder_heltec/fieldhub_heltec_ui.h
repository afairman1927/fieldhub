// FIELDHUB standalone Heltec V4.3 R2 UI & BLE companion interface:
// - 4-characteristic NimBLE GATT server (CMD write, CTRL JSON notify, CONSOLE notify, DATA binary file notify)
// - Reticulum 915 MHz LoRa control, LittleFS capture transfer/management, 6 NVS macros
// - Coordinated BLE phone-link suspend/resume during Marauder BT scans/attacks
// - 0.96" OLED dashboard + PRG button (GPIO 0) standalone menu
#pragma once
#include <Arduino.h>
#include "cli_io.h"

#define FH_SERVICE_UUID "7f1d0001-5b7a-4c2e-9a3e-2f6c1d8a4b10"
#define FH_CMD_UUID     "7f1d0002-5b7a-4c2e-9a3e-2f6c1d8a4b10" // phone -> Heltec, write
#define FH_CTRL_UUID    "7f1d0003-5b7a-4c2e-9a3e-2f6c1d8a4b10" // Heltec -> phone, JSON notify
#define FH_CONSOLE_UUID "7f1d0004-5b7a-4c2e-9a3e-2f6c1d8a4b10" // Heltec -> phone, console notify
#define FH_DATA_UUID    "7f1d0005-5b7a-4c2e-9a3e-2f6c1d8a4b10" // Heltec -> phone, binary file notify

void fieldhubUiBegin();
void fieldhubUiService();

// Called by WiFiScan for concurrent BLE scanning (keeps phone BLE link alive)
// or exclusive BLE advertising/central ops that must temporarily suspend the GATT server.
void fieldhubStartBtScanTimer(const char* reason);
void fieldhubBleSuspendForBt(const char* reason);
void fieldhubBleResumeAfterBt();
bool fieldhubIsBleSuspended();
bool fieldhubHasActiveTransfer();
