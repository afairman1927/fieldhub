// Thread-safe BLE + USB CDC console bridge for standalone Heltec FIELDHUB.
// Translation units that redirect `#define Serial cliIO` stream live output to
// BOTH the BLE CONSOLE characteristic (when a phone is connected) and USB CDC.
// All NimBLE notify() calls are deferred to flush() on Core 1's loop() so it is
// safe to call Serial.print*() from Core 0 Wi-Fi/BT callbacks without deadlocking.
#pragma once
#include <Arduino.h>
#include <NimBLECharacteristic.h>

bool fhWifiBridgeClientConnected();
size_t fhWifiBridgeWrite(const uint8_t* data, size_t len);

class CliIO : public Stream {
  public:
    NimBLECharacteristic* outChar = nullptr;
    NimBLECharacteristic* ctrlChar = nullptr;
    NimBLECharacteristic* dataChar = nullptr;
    volatile bool linked = false;
    volatile bool suspended = false;

    void attachUsb(Stream* usbStream) { usb = usbStream; }

    // Called from BLE CMD onWrite OR USB serial pump; queues raw bytes for line parsing.
    void pushRawInput(const uint8_t* data, size_t len) {
      portENTER_CRITICAL(&mux);
      for (size_t i = 0; i < len; i++) {
        size_t next = (rawTail + 1) % sizeof(rawBuf);
        if (next == rawHead) break;
        rawBuf[rawTail] = data[i];
        rawTail = next;
      }
      portEXIT_CRITICAL(&mux);
    }

    // Convenience: push a complete command line (appends '\n' if missing).
    void pushInput(const uint8_t* data, size_t len) {
      pushRawInput(data, len);
      if (len == 0 || data[len - 1] != '\n') {
        uint8_t nl = '\n';
        pushRawInput(&nl, 1);
      }
    }

    // Pop next byte from raw input ring (called from fieldhubUiService on Core 1).
    int popRawByte() {
      int c = -1;
      portENTER_CRITICAL(&mux);
      if (rawHead != rawTail) {
        c = rawBuf[rawHead];
        rawHead = (rawHead + 1) % sizeof(rawBuf);
      }
      portEXIT_CRITICAL(&mux);
      return c;
    }

    // Queue a Marauder CLI command line for CommandLine::getSerialInput().
    void enqueueMarauderLine(const String& line) {
      if (!line.length()) return;
      portENTER_CRITICAL(&mux);
      for (size_t i = 0; i < line.length(); i++) {
        size_t next = (inTail + 1) % sizeof(inBuf);
        if (next == inHead) break;
        inBuf[inTail] = (uint8_t)line[i];
        inTail = next;
      }
      size_t next = (inTail + 1) % sizeof(inBuf);
      if (next != inHead) { inBuf[inTail] = '\n'; inTail = next; }
      portEXIT_CRITICAL(&mux);
    }

    // Pump bytes typed over USB-C CDC Serial into the unified raw line parser.
    void pumpUsb() {
      if (!usb) return;
      int budget = 128;
      while (budget-- && usb->available()) {
        uint8_t c = (uint8_t)usb->read();
        if (c == '\r') c = '\n';
        pushRawInput(&c, 1);
      }
    }

    int available() override {
      portENTER_CRITICAL(&mux);
      int n = (int)((inTail - inHead + sizeof(inBuf)) % sizeof(inBuf));
      portEXIT_CRITICAL(&mux);
      return n;
    }
    int read() override {
      int c = -1;
      portENTER_CRITICAL(&mux);
      if (inHead != inTail) {
        c = inBuf[inHead];
        inHead = (inHead + 1) % sizeof(inBuf);
      }
      portEXIT_CRITICAL(&mux);
      return c;
    }
    int peek() override {
      int c = -1;
      portENTER_CRITICAL(&mux);
      if (inHead != inTail) c = inBuf[inHead];
      portEXIT_CRITICAL(&mux);
      return c;
    }

    // Enqueue a structured CTRL notification line (newline-terminated).
    void sendCtrlLine(const String& line) {
      if (!line.length()) return;
      if (usb && !linked && !fhWifiBridgeClientConnected() && !xPortInIsrContext()) {
        usb->write((const uint8_t*)line.c_str(), line.length());
        if (line[line.length() - 1] != '\n') usb->write('\n');
      }
      portENTER_CRITICAL(&mux);
      for (size_t i = 0; i < line.length(); i++) {
        size_t next = (ctrlTail + 1) % sizeof(ctrlBuf);
        if (next == ctrlHead) break;
        ctrlBuf[ctrlTail] = (uint8_t)line[i];
        ctrlTail = next;
      }
      if (line[line.length() - 1] != '\n') {
        size_t next = (ctrlTail + 1) % sizeof(ctrlBuf);
        if (next != ctrlHead) { ctrlBuf[ctrlTail] = '\n'; ctrlTail = next; }
      }
      portEXIT_CRITICAL(&mux);
    }

    // Heltec -> phone + USB CDC. Safe from any task (never calls NimBLE notify directly).
    size_t write(uint8_t c) override {
      if (usb && !xPortInIsrContext()) usb->write(c);
      portENTER_CRITICAL(&mux);
      size_t next = (outTail + 1) % sizeof(outBuf);
      if (next == outHead) outHead = (outHead + 1) % sizeof(outBuf); // drop oldest byte on overflow
      outBuf[outTail] = c;
      outTail = next;
      portEXIT_CRITICAL(&mux);
      return 1;
    }
    size_t write(const uint8_t* buf, size_t n) override {
      if (!buf || !n) return 0;
      if (usb && !xPortInIsrContext()) usb->write(buf, n);
      portENTER_CRITICAL(&mux);
      for (size_t i = 0; i < n; i++) {
        size_t next = (outTail + 1) % sizeof(outBuf);
        if (next == outHead) outHead = (outHead + 1) % sizeof(outBuf);
        outBuf[outTail] = buf[i];
        outTail = next;
      }
      portEXIT_CRITICAL(&mux);
      return n;
    }

    // Drain queued CONSOLE and CTRL bytes over BLE (or over Wi-Fi SoftAP bridge while BLE is suspended).
    // Call from Core 1 loop() only.
    void flush() override {
      if (linked && !suspended) {
        if (ctrlChar) drainRing(ctrlBuf, sizeof(ctrlBuf), ctrlHead, ctrlTail, ctrlChar, 4);
        if (outChar)  drainRing(outBuf,  sizeof(outBuf),  outHead,  outTail,  outChar,  3);
        return;
      }
      if (suspended && fhWifiBridgeClientConnected()) {
        drainLinesToWifi(ctrlBuf, sizeof(ctrlBuf), ctrlHead, ctrlTail, 8);
        drainLinesToWifi(outBuf,  sizeof(outBuf),  outHead,  outTail,  8);
      }
    }

    void clearPendingBle() {
      portENTER_CRITICAL(&mux);
      outHead = outTail = 0;
      ctrlHead = ctrlTail = 0;
      portEXIT_CRITICAL(&mux);
    }

  private:
    void drainLinesToWifi(uint8_t* ring, size_t cap, volatile size_t& head, volatile size_t& tail, int maxLines) {
      uint8_t line[512];
      for (int l = 0; l < maxLines; l++) {
        size_t n = 0;
        bool hasNewline = false;
        portENTER_CRITICAL(&mux);
        size_t scan = head;
        while (scan != tail && n < sizeof(line) - 1) {
          uint8_t b = ring[scan];
          scan = (scan + 1) % cap;
          line[n++] = b;
          if (b == '\n') { hasNewline = true; break; }
        }
        if (hasNewline || n == sizeof(line) - 1) {
          head = scan;
        } else {
          n = 0;
        }
        portEXIT_CRITICAL(&mux);
        if (!n) break;
        if (!hasNewline) line[n++] = '\n';
        fhWifiBridgeWrite(line, n);
      }
    }

    void drainRing(uint8_t* ring, size_t cap, volatile size_t& head, volatile size_t& tail,
                   NimBLECharacteristic* ch, int maxPackets) {
      uint8_t pkt[200];
      for (int p = 0; p < maxPackets; p++) {
        size_t n = 0;
        portENTER_CRITICAL(&mux);
        while (n < sizeof(pkt) && head != tail) {
          pkt[n++] = ring[head];
          head = (head + 1) % cap;
        }
        portEXIT_CRITICAL(&mux);
        if (!n) break;
        ch->setValue(pkt, n);
        ch->notify();
      }
    }

    portMUX_TYPE mux = portMUX_INITIALIZER_UNLOCKED;
    Stream* usb = nullptr;
    uint8_t rawBuf[2048];
    volatile size_t rawHead = 0, rawTail = 0;
    uint8_t inBuf[1024];
    volatile size_t inHead = 0, inTail = 0;
    uint8_t outBuf[8192];
    volatile size_t outHead = 0, outTail = 0;
    uint8_t ctrlBuf[8192];
    volatile size_t ctrlHead = 0, ctrlTail = 0;
};

extern CliIO cliIO;
