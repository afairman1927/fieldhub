// Heltec side: reassembles chunks from both lanes into capture files held in (PS)RAM until downloaded and deleted.
#pragma once
#include <stdlib.h>
#include "fieldlink_wire.h"

namespace fl {
static constexpr int STORE = 8;
struct RxFile { char name[NAME]; uint32_t id, have, cap; uint8_t* data; bool used; };
struct Receiver {
  RxFile files[STORE] = {};
  uint32_t dead[16] = {}; int deadAt = 0;
  uint32_t budget = 1200 * 1024, held = 0, dups = 0, busy = 0, total = 0;
  uint8_t pend[CHUNK]; uint32_t pendId = 0, pendOff = 0, pendLen = 0;
  void* (*grow)(void*, size_t) = realloc;

  RxFile* byId(uint32_t id) { for (auto& f : files) if (f.used && f.id == id) return &f; return nullptr; }
  bool isDead(uint32_t id) const { for (uint32_t d : dead) if (d == id) return true; return false; }
  void drop(int i) {
    if (i < 0 || i >= STORE || !files[i].used) return;
    dead[deadAt++ % 16] = files[i].id;
    if (pendId == files[i].id) pendLen = 0;
    held -= files[i].have; free(files[i].data); files[i] = RxFile{};
  }
  bool append(RxFile& f, const uint8_t* d, uint32_t n) {
    if (held + n > budget) return false;
    if (f.have + n > f.cap) {
      uint32_t cap = f.have + n + 16 * 1024;
      uint8_t* p = (uint8_t*)grow(f.data, cap);
      if (!p) return false;
      f.data = p; f.cap = cap;
    }
    memcpy(f.data + f.have, d, n); f.have += n; held += n; total += n;
    return true;
  }
  // Handles one DATA payload; returns the reply type and fills 8 bytes of reply payload.
  uint8_t data(const uint8_t* p, size_t n, uint8_t out[8]) {
    memset(out, 0, 8);
    if (n <= DATA_HDR) return BUSY;
    uint32_t id = get32(p), off = get32(p + 4), len = n - DATA_HDR;
    put32(out, id); put32(out + 4, off);
    if (isDead(id)) return ACK;                       // user deleted it: discard
    RxFile* f = byId(id);
    if (!f) {
      for (auto& x : files) if (!x.used) { f = &x; break; }
      if (!f) { busy++; return BUSY; }
      *f = RxFile{}; f->used = true; f->id = id; memcpy(f->name, p + 8, NAME - 1);
    }
    if (off + len <= f->have) { dups++; return ACK; }
    if (off == f->have) {
      if (!append(*f, p + DATA_HDR, len)) { busy++; return BUSY; }
      if (pendLen && pendId == id && pendOff == f->have && append(*f, pend, pendLen)) pendLen = 0;
      return ACK;
    }
    if (off > f->have && off - f->have <= CHUNK) {    // other lane's chunk is still in flight
      if (pendLen && pendId == id && pendOff == off) { dups++; return ACK; }
      if (!pendLen && held + (off - f->have) + len <= budget) { memcpy(pend, p + DATA_HDR, len); pendId = id; pendOff = off; pendLen = len; return ACK; }
      busy++; return BUSY;
    }
    put32(out + 4, f->have); return WANT;
  }
};
}  // namespace fl
