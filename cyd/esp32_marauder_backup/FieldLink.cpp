#include "configs.h"
#include "FieldLink.h"
#include "fieldlink_tx.h"
#ifdef HAS_GPS
  #include "GpsInterface.h"
  extern GpsInterface gps_obj;
#endif

static constexpr int L1_RX = 35, L1_TX = 22;      // lane 1
static constexpr int L2_RX = 27, L2_TX = 21;      // lane 2 (GPIO21 is on P3)

static HardwareSerial Lane2(1);
static HardwareSerial* port[2] = {&Serial, &Lane2};
static fl::Sender tx;
static fl::Parser rx[2];
static fs::FS* store = nullptr;
static String lines[4], partial;
static uint8_t qHead = 0, qCount = 0;
static volatile uint32_t lost = 0;
static uint32_t sdErrors = 0;
static uint8_t frame[fl::MAX_PAYLOAD + fl::OVERHEAD];

void flBegin() {
  for (auto* p : port) { p->setRxBufferSize(2048); p->setTxBufferSize(2048); }
  Serial.begin(fl::BAUD, SERIAL_8N1, L1_RX, L1_TX);
  Lane2.begin(fl::BAUD, SERIAL_8N1, L2_RX, L2_TX);
  tx.bootId = esp_random() & 0x7FFFFF00;
}
void flCommit(fs::FS* fs, const char* name, uint32_t size) { store = fs; tx.commit(name, size); }
void flLost(uint32_t n) { lost += n; }
void flSdError() { sdErrors++; }
String flTakeLine() {
  if (!qCount) return String();
  String s = lines[qHead]; qHead = (qHead + 1) % 4; qCount--;
  return s;
}

static void readLane(int i) {
  int budget = 512;
  while (budget-- && port[i]->available()) {
    uint8_t c = port[i]->read();
    int r = rx[i].feed(c, millis());
    if (r == 1) tx.reply(i, rx[i].type, rx[i].payload(), rx[i].len, millis());
    else if (r < 0 && i == 0) {
      if (c == '\n') {
        partial.trim();
        if (partial.length() && qCount < 4) { lines[(qHead + qCount) % 4] = partial; qCount++; }
        partial = "";
      } else if (c >= 32 && c < 127 && partial.length() < 200) partial += (char)c;
    }
  }
}

static void sendChunk(int lane) {
  if (port[lane]->availableForWrite() < (int)sizeof(frame)) return;   // never block capture
  if (!tx.plan(lane, millis())) return;
  fl::Slot& s = tx.slot[lane];
  fl::TxFile* f = tx.byId(s.id);
  if (!f || !store) { s.busy = false; return; }
  uint8_t* p = frame + 5;
  fl::put32(p, s.id); fl::put32(p + 4, s.off); memcpy(p + 8, f->name, fl::NAME);
  File in = store->open(f->name, FILE_READ);
  bool ok = in && in.seek(s.off) && in.read(p + fl::DATA_HDR, s.len) == (int)s.len;
  if (in) in.close();
  if (!ok) return;                                // retried after the ack timeout
  port[lane]->write(frame, fl::encode(frame, fl::DATA, p, fl::DATA_HDR + s.len));
}

static void sendStatus() {
  int fix = 0, sats = 0; String lat = "0", lon = "0";
  #ifdef HAS_GPS
    fix = gps_obj.getFixStatus(); sats = gps_obj.getNumSats();
    if (fix) { lat = gps_obj.getLat(); lon = gps_obj.getLon(); }
  #endif
  char text[200];
  int n = snprintf(text, sizeof(text), "fix=%d sats=%d lat=%s lon=%s lost=%u sderr=%u backlog=%u skipped=%u",
                   fix, sats, lat.c_str(), lon.c_str(), (unsigned)lost, (unsigned)sdErrors,
                   (unsigned)tx.backlog(), (unsigned)tx.skipped);
  uint8_t out[220];
  size_t len = fl::encode(out, fl::STATUS, (const uint8_t*)text, n);
  for (auto* p : port) if (p->availableForWrite() >= (int)len) p->write(out, len);
}

static void logLine(const char* path, const String& s) {
  if (!store) return;
  File f = store->open(path, FILE_APPEND);
  if (f) { f.println(s); f.close(); }
}

void flService() {
  static uint32_t lastStatus = 0, lastLoss = 0, lastHealth = 0, seenLost = 0, seenSd = 0;
  uint32_t now = millis();
  for (int i = 0; i < 2; i++) { readLane(i); sendChunk(i); }
  if (now - lastStatus >= 1000) { lastStatus = now; sendStatus(); }
  if (now - lastLoss >= 5000 && (lost != seenLost || sdErrors != seenSd)) {
    lastLoss = now;
    logLine("/LOSS.LOG", "uptime_ms=" + String(now) + " dropped_records=" + String(lost - seenLost) +
                         " sd_errors=" + String(sdErrors - seenSd));
    seenLost = lost; seenSd = sdErrors;
  }
  if (now - lastHealth >= 60000) {
    lastHealth = now;
    logLine("/HEALTH.LOG", "uptime_ms=" + String(now) + " lost=" + String(lost) + " sd_errors=" + String(sdErrors) +
            " sent_bytes=" + String(tx.sentBytes) + " backlog=" + String(tx.backlog()) +
            " retries=" + String(tx.retries) + " bad_frames=" + String(rx[0].badFrames + rx[1].badFrames) +
            " heap=" + String(ESP.getFreeHeap()));
  }
}
