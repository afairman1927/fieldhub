// CYD side: the SD card is the queue. Committed bytes are sent in chunks over both lanes, one outstanding chunk per lane.
#pragma once
#include "fieldlink_wire.h"

namespace fl {
static constexpr int FILES = 8, LANES = 2;
struct TxFile { char name[NAME]; uint32_t id, size, next, acked; bool used; };
struct Slot { bool busy; uint32_t id, off, len, sentAt, holdUntil; uint8_t tries; };
struct Sender {
  TxFile files[FILES] = {};
  Slot slot[LANES] = {};
  uint32_t bootId = 0, seq = 0, sentBytes = 0, retries = 0, skipped = 0;

  TxFile* byId(uint32_t id) { for (auto& f : files) if (f.used && f.id == id) return &f; return nullptr; }
  // Call after bytes are safely on SD. size = total file size now.
  void commit(const char* name, uint32_t size) {
    for (auto& f : files) if (f.used && !strncmp(f.name, name, NAME - 1)) { if (size >= f.size) f.size = size; return; }
    TxFile* pick = nullptr;
    for (auto& f : files) if (!f.used) { pick = &f; break; }
    if (!pick) for (auto& f : files) if (f.acked >= f.size && (!pick || f.id < pick->id)) pick = &f;
    if (!pick) { skipped++; return; }          // still on SD, just not forwarded
    *pick = TxFile{};
    strncpy(pick->name, name, NAME - 1);
    pick->id = bootId + (++seq); pick->size = size; pick->used = true;
  }
  // Choose the next chunk for a lane. Returns false if nothing to send.
  bool plan(int lane, uint32_t now) {
    Slot& s = slot[lane];
    if (s.busy) {
      if (now - s.sentAt < 500 || (int32_t)(now - s.holdUntil) < 0) return false;
      retries++; if (s.tries < 255) s.tries++;
      s.sentAt = now; s.holdUntil = now + (s.tries > 5 ? 2000 : 0);
      return true;
    }
    TxFile* best = nullptr;
    for (auto& f : files) if (f.used && f.next < f.size && (!best || f.id < best->id)) best = &f;
    if (!best) return false;
    uint32_t len = best->size - best->next; if (len > CHUNK) len = CHUNK;
    s = Slot{true, best->id, best->next, len, now, now, 0};
    best->next += len;
    return true;
  }
  void reply(int lane, uint8_t type, const uint8_t* p, size_t n, uint32_t now) {
    if (n < 8) return;
    uint32_t id = get32(p), off = get32(p + 4);
    TxFile* f = byId(id);
    if (type == WANT && f) {                   // receiver is behind (e.g. rebooted): rewind
      f->next = f->acked = off;
      for (auto& s : slot) if (s.busy && s.id == id) s.busy = false;
      return;
    }
    for (int i = 0; i < LANES; i++) {
      Slot& s = slot[i];
      if (!s.busy || s.id != id || s.off != off) continue;
      if (type == ACK) { s.busy = false; sentBytes += s.len; TxFile* g = byId(id); if (g && off + s.len > g->acked) g->acked = off + s.len; }
      else if (type == BUSY) { s.sentAt = now; s.holdUntil = now + 1000; s.tries = 0; }
    }
  }
  uint32_t backlog() const { uint32_t t = 0; for (auto& f : files) if (f.used && f.size > f.acked) t += f.size - f.acked; return t; }
};
}  // namespace fl
