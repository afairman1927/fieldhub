// Thread-safe BLE + Wi-Fi Bridge + USB CDC console bridge for standalone Heltec FIELDHUB.
// Translation units that redirect `#define Serial cliIO` stream live output to
// BOTH the BLE CONSOLE characteristic (or SoftAP Wi-Fi bridge) and USB CDC.
// All NimBLE notify() calls are deferred to flush() on Core 1's loop() and check
// notify() return values so zero JSON chunks are dropped under congestion.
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

    // Called from BLE CMD onWrite OR Wi-Fi Bridge TCP RX; queues wireless raw bytes.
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

    // Convenience: push a complete wireless command line (appends '\n' if missing).
    void pushInput(const uint8_t* data, size_t len) {
      pushRawInput(data, len);
      if (len == 0 || data[len - 1] != '\n') {
        uint8_t nl = '\n';
        pushRawInput(&nl, 1);
      }
    }

    // Pop next byte from wireless raw input ring (called from fieldhubUiService on Core 1).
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

    // Local USB-C CDC serial input (kept separate from wireless BLE/Wi-Fi input for auth gating).
    void pumpUsb() {
      if (!usb) return;
      int budget = 128;
      while (budget-- && usb->available()) {
        uint8_t c = (uint8_t)usb->read();
        if (c == '\r') c = '\n';
        portENTER_CRITICAL(&mux);
        size_t next = (usbTail + 1) % sizeof(usbBuf);
        if (next != usbHead) {
          usbBuf[usbTail] = c;
          usbTail = next;
        }
        portEXIT_CRITICAL(&mux);
      }
    }

    int popUsbByte() {
      int c = -1;
      portENTER_CRITICAL(&mux);
      if (usbHead != usbTail) {
        c = usbBuf[usbHead];
        usbHead = (usbHead + 1) % sizeof(usbBuf);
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

    // Atomically enqueue a complete structured CTRL JSON line (never truncates mid-line).
    void sendCtrlLine(const String& line) {
      if (!line.length()) return;
      if (usb && !linked && !fhWifiBridgeClientConnected() && !xPortInIsrContext()) {
        usb->write((const uint8_t*)line.c_str(), line.length());
        if (line[line.length() - 1] != '\n') usb->write('\n');
      }
      const size_t cap = sizeof(ctrlBuf);
      const bool addNl = (line[line.length() - 1] != '\n');
      const size_t need = line.length() + (addNl ? 1 : 0);
      if (need >= cap - 1) return;

      portENTER_CRITICAL(&mux);
      // Drop oldest complete line(s) through '\n' if needed so we NEVER splice half-JSONs.
      while (true) {
        size_t used = (ctrlTail - ctrlHead + cap) % cap;
        size_t freeSpace = (cap - 1) - used;
        if (freeSpace >= need) break;
        if (ctrlHead == ctrlTail) break;
        while (ctrlHead != ctrlTail) {
          uint8_t b = ctrlBuf[ctrlHead];
          ctrlHead = (ctrlHead + 1) % cap;
          if (b == '\n') break;
        }
      }
      for (size_t i = 0; i < line.length(); i++) {
        ctrlBuf[ctrlTail] = (uint8_t)line[i];
        ctrlTail = (ctrlTail + 1) % cap;
      }
      if (addNl) {
        ctrlBuf[ctrlTail] = '\n';
        ctrlTail = (ctrlTail + 1) % cap;
      }
      portEXIT_CRITICAL(&mux);
    }

    size_t pendingCtrlBytes() {
      portENTER_CRITICAL(&mux);
      size_t n = (ctrlTail - ctrlHead + sizeof(ctrlBuf)) % sizeof(ctrlBuf);
      portEXIT_CRITICAL(&mux);
      return n;
    }

    // Heltec -> phone + USB CDC. Safe from any task (never calls NimBLE notify directly).
    size_t write(uint8_t c) override {
      if (usb && !xPortInIsrContext()) usb->write(c);
      portENTER_CRITICAL(&mux);
      size_t next = (outTail + 1) % sizeof(outBuf);
      if (next == outHead) outHead = (outHead + 1) % sizeof(outBuf);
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

    // Drain queued CONSOLE and CTRL bytes over BLE (with retry on mbuf congestion)
    // or over Wi-Fi SoftAP bridge while BLE is suspended. Call from Core 1 loop() only.
    void flush() override {
      if (linked && !suspended) {
        if (ctrlChar) drainRing(ctrlBuf, sizeof(ctrlBuf), ctrlHead, ctrlTail, ctrlChar, 2);
        if (outChar)  drainRing(outBuf,  sizeof(outBuf),  outHead,  outTail,  outChar,  2);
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
    // Stream contiguous raw bytes to Wi-Fi SoftAP TCP without slicing long JSON lines.
    void drainLinesToWifi(uint8_t* ring, size_t cap, volatile size_t& head, volatile size_t& tail, int maxChunks) {
      uint8_t chunk[512];
      for (int c = 0; c < maxChunks; c++) {
        size_t n = 0;
        size_t origHead = 0;
        portENTER_CRITICAL(&mux);
        origHead = head;
        size_t scan = head;
        while (scan != tail && n < sizeof(chunk)) {
          chunk[n++] = ring[scan];
          scan = (scan + 1) % cap;
        }
        portEXIT_CRITICAL(&mux);
        if (!n) break;
        size_t written = fhWifiBridgeWrite(chunk, n);
        if (written == 0) break;
        portENTER_CRITICAL(&mux);
        if (head == origHead) {
          head = (origHead + written) % cap;
        }
        portEXIT_CRITICAL(&mux);
        if (written < n) break;
      }
    }

    // Peek chunk -> call notify(pkt, n) -> ONLY advance head if NimBLE accepted it!
    void drainRing(uint8_t* ring, size_t cap, volatile size_t& head, volatile size_t& tail,
                   NimBLECharacteristic* ch, int maxPackets) {
      uint8_t pkt[180];
      for (int p = 0; p < maxPackets; p++) {
        size_t n = 0;
        size_t origHead = 0;
        size_t scan = 0;
        portENTER_CRITICAL(&mux);
        origHead = head;
        scan = head;
        while (n < sizeof(pkt) && scan != tail) {
          pkt[n++] = ring[scan];
          scan = (scan + 1) % cap;
        }
        portEXIT_CRITICAL(&mux);
        if (!n) break;
        if (!ch->notify(pkt, n)) {
          // NimBLE TX mbuf temporarily full — retry this exact chunk on next flush tick.
          break;
        }
        portENTER_CRITICAL(&mux);
        if (head == origHead) {
          head = scan;
        }
        portEXIT_CRITICAL(&mux);
      }
    }

    portMUX_TYPE mux = portMUX_INITIALIZER_UNLOCKED;
    Stream* usb = nullptr;
    uint8_t rawBuf[2048];
    volatile size_t rawHead = 0, rawTail = 0;
    uint8_t usbBuf[1024];
    volatile size_t usbHead = 0, usbTail = 0;
    uint8_t inBuf[1024];
    volatile size_t inHead = 0, inTail = 0;
    uint8_t outBuf[8192];
    volatile size_t outHead = 0, outTail = 0;
    uint8_t ctrlBuf[16384];
    volatile size_t ctrlHead = 0, ctrlTail = 0;
};

extern CliIO cliIO;
