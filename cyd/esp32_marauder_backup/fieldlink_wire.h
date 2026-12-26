// FIELDHUB UART framing, shared by CYD and Heltec (keep both copies identical).
// Frame: A5 5A | type u8 | len u16 LE | payload | crc32 LE (over type, len, payload)
#pragma once
#include <stdint.h>
#include <stddef.h>
#include <string.h>

namespace fl {
static constexpr uint32_t BAUD = 460800;
static constexpr size_t CHUNK = 1024, NAME = 40;
static constexpr size_t DATA_HDR = 4 + 4 + NAME;        // fileId, offset, name
static constexpr size_t MAX_PAYLOAD = DATA_HDR + CHUNK;
static constexpr size_t OVERHEAD = 9;
enum Type : uint8_t { DATA = 1, ACK = 2, BUSY = 3, WANT = 4, STATUS = 5 };

inline uint32_t crc32(uint32_t crc, const uint8_t* p, size_t n) {
  crc = ~crc;
  while (n--) { crc ^= *p++; for (int k = 0; k < 8; k++) crc = (crc >> 1) ^ (0xEDB88320u & (0u - (crc & 1))); }
  return ~crc;
}
inline void put32(uint8_t* p, uint32_t v) { p[0] = v; p[1] = v >> 8; p[2] = v >> 16; p[3] = v >> 24; }
inline uint32_t get32(const uint8_t* p) { return p[0] | (p[1] << 8) | ((uint32_t)p[2] << 16) | ((uint32_t)p[3] << 24); }

// out must hold len + OVERHEAD bytes
inline size_t encode(uint8_t* out, uint8_t type, const uint8_t* payload, size_t len) {
  out[0] = 0xA5; out[1] = 0x5A; out[2] = type; out[3] = len; out[4] = len >> 8;
  if (len) memmove(out + 5, payload, len);
  put32(out + 5 + len, crc32(0, out + 2, len + 3));
  return len + OVERHEAD;
}

struct Parser {
  uint8_t buf[MAX_PAYLOAD + OVERHEAD];
  size_t n = 0, len = 0;
  uint32_t badFrames = 0, lastByteMs = 0;
  uint8_t type = 0;
  const uint8_t* payload() const { return buf + 5; }
  // Returns 1: frame ready. 0: byte consumed by framing. -1: byte is not part of a frame (text).
  int feed(uint8_t c, uint32_t nowMs) {
    if (n && nowMs - lastByteMs > 100) { n = 0; badFrames++; }   // stalled or truncated frame
    lastByteMs = nowMs;
    if (n == 0) { if (c != 0xA5) return -1; buf[n++] = c; return 0; }
    if (n == 1) { if (c == 0x5A) { buf[n++] = c; return 0; } n = 0; return feed(c, nowMs); }
    buf[n++] = c;
    if (n == 5) { len = buf[3] | (buf[4] << 8); if (len > MAX_PAYLOAD) { n = 0; badFrames++; } return 0; }
    if (n < 5 || n < len + OVERHEAD) return 0;
    n = 0;
    if (crc32(0, buf + 2, len + 3) != get32(buf + 5 + len)) { badFrames++; return 0; }
    type = buf[2];
    return 1;
  }
};
}  // namespace fl
