// Feeds Marauder's CommandLine from the phone over BLE instead of USB Serial.
// CommandLine.cpp redirects its own "Serial.*" calls to this object (see the
// #define Serial cliIO / #undef Serial pair added at the top and bottom of
// that file only -- no other file is affected).
#pragma once
#include <Arduino.h>
#include <NimBLECharacteristic.h>

class CliIO : public Stream {
  public:
    NimBLECharacteristic* outChar = nullptr;
    volatile bool linked = false;

    // Phone -> Heltec. Called from the CMD characteristic's onWrite.
    void pushInput(const uint8_t* data, size_t len) {
      for (size_t i = 0; i < len; i++) {
        size_t next = (inTail + 1) % sizeof(inBuf);
        if (next == inHead) return;          // full: drop the rest of this write
        inBuf[inTail] = data[i];
        inTail = next;
      }
      // CommandLine.cpp reads a whole line with readStringUntil('\n'); make sure
      // one is always there so it never waits out the 1 s default timeout.
      if (len == 0 || data[len - 1] != '\n') {
        size_t next = (inTail + 1) % sizeof(inBuf);
        if (next != inHead) { inBuf[inTail] = '\n'; inTail = next; }
      }
    }

    int available() override { return (inTail - inHead + sizeof(inBuf)) % sizeof(inBuf); }
    int read() override {
      if (inHead == inTail) return -1;
      uint8_t c = inBuf[inHead];
      inHead = (inHead + 1) % sizeof(inBuf);
      return c;
    }
    int peek() override { return (inHead == inTail) ? -1 : inBuf[inHead]; }

    // Heltec -> phone. CommandLine.cpp's Serial.print/println/printf land here
    // via the Print base class, which calls this for every byte.
    size_t write(uint8_t c) override {
      outBuf[outLen++] = c;
      if (outLen >= sizeof(outBuf)) flush();
      return 1;
    }
    size_t write(const uint8_t* buf, size_t n) override {
      size_t done = 0;
      while (done < n) {
        size_t room = sizeof(outBuf) - outLen;
        size_t chunk = min(room, n - done);
        memcpy(outBuf + outLen, buf + done, chunk);
        outLen += chunk;
        done += chunk;
        if (outLen >= sizeof(outBuf)) flush();
      }
      return n;
    }
    void flush() {
      if (outLen && linked && outChar) {
        outChar->setValue(outBuf, outLen);
        outChar->notify();
      }
      outLen = 0;
    }

  private:
    uint8_t inBuf[512];
    volatile size_t inHead = 0, inTail = 0;
    uint8_t outBuf[200];
    size_t outLen = 0;
};

extern CliIO cliIO;
