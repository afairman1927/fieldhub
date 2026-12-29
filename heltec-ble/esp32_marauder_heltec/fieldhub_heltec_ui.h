// FIELDHUB standalone Heltec UI: BLE link to the phone (console in/out) plus
// the OLED/button menu for quick commands with no phone attached.
// Button: short press = next, hold 0.65 s and release = select, hold 5 s = stop + home.
#pragma once
#include <NimBLEDevice.h>
#include <U8g2lib.h>
#include "cli_io.h"

#define FH_SERVICE_UUID "7f1d0001-5b7a-4c2e-9a3e-2f6c1d8a4b10"
#define FH_CMD_UUID     "7f1d0002-5b7a-4c2e-9a3e-2f6c1d8a4b10" // phone -> Heltec, write
#define FH_CONSOLE_UUID "7f1d0004-5b7a-4c2e-9a3e-2f6c1d8a4b10" // Heltec -> phone, notify

static constexpr int FH_OLED_SDA = 17, FH_OLED_SCL = 18, FH_OLED_RST = 21;
static constexpr int FH_VEXT = 36;

CliIO cliIO;
static U8G2_SSD1306_128X64_NONAME_F_HW_I2C fhOled(U8G2_R0, FH_OLED_RST, FH_OLED_SCL, FH_OLED_SDA);

static const char* FH_MENU[] = {"Status", "scanall", "stopscan", "gpsdata", "help", "Restart"};
static constexpr int FH_MENU_COUNT = 6;
int fhMenu = 0;
String fhNote = "Ready";

class FhCmdCb : public NimBLECharacteristicCallbacks {
  void onWrite(NimBLECharacteristic* c, NimBLEConnInfo&) override {
    std::string v = c->getValue();
    cliIO.pushInput((const uint8_t*)v.data(), v.size());
  }
};
class FhServerCb : public NimBLEServerCallbacks {
  void onConnect(NimBLEServer*, NimBLEConnInfo&) override { cliIO.linked = true; }
  void onDisconnect(NimBLEServer*, NimBLEConnInfo&, int) override {
    cliIO.linked = false;
    NimBLEDevice::startAdvertising();
  }
};

void fhSelectMenu() {
  if (fhMenu == 0) return;                         // Status: nothing to send
  if (fhMenu == FH_MENU_COUNT - 1) { ESP.restart(); return; }
  String cmd = String(FH_MENU[fhMenu]) + "\n";
  cliIO.pushInput((const uint8_t*)cmd.c_str(), cmd.length());
  fhNote = "Sent: " + String(FH_MENU[fhMenu]);
}
void fhServiceButton() {
  static bool raw = HIGH, stable = HIGH, held = false;
  static uint32_t changed = 0, downAt = 0;
  uint32_t now = millis();
  bool r = digitalRead(0);                          // PRG button, GPIO0
  if (r != raw) { raw = r; changed = now; }
  if (now - changed >= 35 && r != stable) {
    stable = r;
    if (stable == LOW) { downAt = now; held = false; }
    else if (!held) { if (now - downAt >= 650) fhSelectMenu(); else fhMenu = (fhMenu + 1) % FH_MENU_COUNT; }
  }
  if (stable == LOW && !held && now - downAt >= 5000) {
    held = true;
    const char* stop = "stopscan\n";
    cliIO.pushInput((const uint8_t*)stop, strlen(stop));
    fhNote = "Stopped";
    fhMenu = 0;
  }
}
void fhDraw() {
  fhOled.clearBuffer();
  fhOled.setFont(u8g2_font_6x12_tf);
  fhOled.drawStr(0, 10, (String("> ") + FH_MENU[fhMenu]).c_str());
  fhOled.drawHLine(0, 13, 128);
  fhOled.drawStr(0, 28, cliIO.linked ? "Phone: connected" : "Phone: waiting");
  fhOled.drawStr(0, 44, fhNote.c_str());
  fhOled.sendBuffer();
}

void fieldhubUiBegin() {
  pinMode(0, INPUT_PULLUP);
  pinMode(FH_VEXT, OUTPUT); digitalWrite(FH_VEXT, LOW);
  delay(100);
  fhOled.begin();

  NimBLEDevice::init("FIELDHUB");
  NimBLEServer* server = NimBLEDevice::createServer();
  server->setCallbacks(new FhServerCb());
  NimBLEService* svc = server->createService(FH_SERVICE_UUID);
  NimBLECharacteristic* cmd = svc->createCharacteristic(FH_CMD_UUID, NIMBLE_PROPERTY::WRITE);
  cmd->setCallbacks(new FhCmdCb());
  cliIO.outChar = svc->createCharacteristic(FH_CONSOLE_UUID, NIMBLE_PROPERTY::NOTIFY);
  svc->start();
  NimBLEAdvertising* adv = NimBLEDevice::getAdvertising();
  adv->addServiceUUID(FH_SERVICE_UUID);
  NimBLEDevice::startAdvertising();
}

void fieldhubUiService() {
  static uint32_t lastFlush = 0, lastDraw = 0;
  fhServiceButton();
  uint32_t now = millis();
  if (now - lastFlush >= 40) { lastFlush = now; cliIO.flush(); }
  if (now - lastDraw >= 250) { lastDraw = now; fhDraw(); }
}
