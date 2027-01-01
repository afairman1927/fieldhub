#include "net.h"
#include <SPI.h>
#include <Preferences.h>
#include <LittleFS.h>
#include <RadioLib.h>
#include <WiFi.h>
#include <WiFiUdp.h>
#include <microStore.h>
#include <microReticulum.h>
#include <microStore/FileSystem.h>
#include <microStore/Adapters/LittleFSFileSystem.h>

// Heltec WiFi LoRa 32 V4.3 R2: SX1262 behind a KCT8103L PA/LNA front-end module.
static constexpr int LORA_NSS = 8, LORA_SCK = 9, LORA_MOSI = 10, LORA_MISO = 11,
                     LORA_RST = 12, LORA_BUSY = 13, LORA_DIO1 = 14;
static constexpr int FEM_POWER = 7, FEM_ENABLE = 2, FEM_TX = 5;   // FEM_TX: HIGH = PA transmit, LOW = LNA receive
static constexpr int MAX_DBM = 10;            // SX1262 output; the KCT8103L front end adds gain on top
static constexpr size_t MAX_TEXT = 200;
static const char* APP = "fieldhub";
static const char* ASPECT = "node";

static SemaphoreHandle_t mux = nullptr;
static RadioCfg cfg = {false, 915.0f, 125.0f, 8, 5, 2, true};
static const uint16_t UDP_PORT = 4242;
static String state = "starting", lora = "off", myHash, lastError, reqSendHash, reqSendText;
static bool reqAnnounce = false, reqSend = false;
static volatile bool wifiBusy = false;
static volatile uint32_t changeSeq = 1;

struct Peer { String hash, name; uint32_t at; };
struct Msg { String dir, peer, text, status; uint32_t at, id; };
static Peer peers[8];
static Msg msgs[12];
static uint32_t msgSeq = 0, rxFrames = 0, txFrames = 0, txErrors = 0;
static float rssi = 0, snr = 0;

struct Lock {
  Lock() { if (mux) xSemaphoreTake(mux, portMAX_DELAY); }
  ~Lock() { if (mux) xSemaphoreGive(mux); }
};

static void bumpSeq() { changeSeq++; }

static uint32_t addMsg(const char* dir, const String& peer, const String& text, const char* status) {
  Lock l;
  msgs[msgSeq % 12] = Msg{dir, peer, text, status, (uint32_t)(millis() / 1000), msgSeq + 1};
  bumpSeq();
  return ++msgSeq;
}
static void setMsgStatus(uint32_t id, const char* status) {
  Lock l;
  for (auto& m : msgs) if (m.id == id) { m.status = status; bumpSeq(); }
}
static String cleanText(const uint8_t* p, size_t n, size_t max) {
  String s;
  for (size_t i = 0; i < n && i < max; i++) s += (p[i] >= 32 && p[i] != 127) ? (char)p[i] : ' ';
  return s;
}

// RNode-compatible LoRa framing: 1 header byte (random high nibble, bit 0 = split).
class LoRaIf : public RNS::InterfaceImpl {
public:
  LoRaIf() : RNS::InterfaceImpl("FieldhubLoRa"),
             module(LORA_NSS, LORA_DIO1, LORA_RST, LORA_BUSY, SPI), radio(&module) {
    _IN = true; _OUT = true; _HW_MTU = 508;
    _bitrate = (uint32_t)(cfg.sf * (4.0f / cfg.cr) / (powf(2, cfg.sf) / cfg.bw) * 1000.0f);
  }
  bool start() override {
    pinMode(FEM_POWER, OUTPUT); digitalWrite(FEM_POWER, HIGH);
    pinMode(FEM_ENABLE, OUTPUT); digitalWrite(FEM_ENABLE, HIGH);
    pinMode(FEM_TX, OUTPUT); digitalWrite(FEM_TX, LOW);
    delay(10);
    SPI.begin(LORA_SCK, LORA_MISO, LORA_MOSI, LORA_NSS);
    int rc = radio.begin(cfg.freq, cfg.bw, cfg.sf, cfg.cr, RADIOLIB_SX126X_SYNC_WORD_PRIVATE,
                         cfg.power, 18, 1.8, false);
    if (rc == RADIOLIB_ERR_NONE) rc = radio.setDio2AsRfSwitch(true);
    if (rc == RADIOLIB_ERR_NONE) rc = radio.startReceive();
    if (rc != RADIOLIB_ERR_NONE) { Lock l; lastError = "radio init failed, code " + String(rc); bumpSeq(); return false; }
    _online = true;
    return true;
  }
  void loop() override {
    if (!_online || digitalRead(LORA_DIO1) != HIGH) return;
    if (!radio.checkIrq(RADIOLIB_IRQ_RX_DONE)) return;
    uint8_t f[256];
    size_t n = radio.getPacketLength();
    int rc = radio.readData(f, n > 255 ? 255 : n);
    float r = radio.getRSSI(), s = radio.getSNR();
    radio.startReceive();
    if (rc != RADIOLIB_ERR_NONE || n < 2 || n > 255) return;
    { Lock l; rxFrames++; rssi = r; snr = s; bumpSeq(); }
    bool split = f[0] & 0x01;
    int seq = f[0] >> 4;
    if (split && pendingSeq == seq && millis() - pendingAt < 5000) {
      pending.append(f + 1, n - 1);
      pendingSeq = -1;
      handle_incoming(pending);
    } else if (split) {
      pending.clear(); pending.append(f + 1, n - 1); pendingSeq = seq; pendingAt = millis();
    } else {
      pendingSeq = -1;
      RNS::Bytes b; b.append(f + 1, n - 1);
      handle_incoming(b);
    }
  }
protected:
  bool send_outgoing(const RNS::Bytes& data) override {
    if (!_online || data.size() == 0 || data.size() > 508) return false;
    uint8_t f[255];
    uint8_t hdr = esp_random() & 0xF0;
    if (data.size() > 254) hdr |= 0x01;
    bool ok = true;
    for (size_t off = 0; off < data.size(); off += 254) {
      size_t n = data.size() - off; if (n > 254) n = 254;
      f[0] = hdr; memcpy(f + 1, data.data() + off, n);
      digitalWrite(FEM_TX, HIGH);
      int rc = radio.transmit(f, n + 1);
      digitalWrite(FEM_TX, LOW);
      { Lock l; if (rc == RADIOLIB_ERR_NONE) txFrames++; else { txErrors++; ok = false; } bumpSeq(); }
    }
    radio.startReceive();
    RNS::InterfaceImpl::handle_outgoing(data);
    return ok;
  }
private:
  Module module;
  SX1262 radio;
  RNS::Bytes pending;
  int pendingSeq = -1;
  uint32_t pendingAt = 0;
};

// Optional Reticulum UDPInterface: automatically yields while Marauder is scanning Wi-Fi
// so it never touches lwIP sockets while Wi-Fi is in promiscuous/off mode.
class WifiIf : public RNS::InterfaceImpl {
public:
  WifiIf() : RNS::InterfaceImpl("FieldhubWiFi") { _IN = true; _OUT = true; _HW_MTU = 508; _bitrate = 1000000; }
  bool start() override {
    _online = true;
    return true;
  }
  void loop() override {
    if (!_online) return;
    bool canUse = cfg.wifiUdp && !wifiBusy && wifiReady();
    if (!canUse) {
      if (udpBound) { udp.stop(); udpBound = false; }
      return;
    }
    if (!udpBound) {
      udpBound = (udp.begin(UDP_PORT) == 1);
      if (!udpBound) return;
    }
    for (int i = 0; i < 4 && udp.parsePacket() > 0; i++) {
      uint8_t f[600];
      int n = udp.read(f, sizeof(f));
      if (n <= 0 || n > 508) continue;
      RNS::Bytes b; b.append(f, n);
      handle_incoming(b);
    }
  }
protected:
  bool send_outgoing(const RNS::Bytes& data) override {
    if (!_online || !cfg.wifiUdp || wifiBusy || !udpBound || !wifiReady()) return false;
    wifi_mode_t m = WiFi.getMode();
    if (m == WIFI_AP || m == WIFI_AP_STA) sendTo(WiFi.softAPIP(), IPAddress(255, 255, 255, 0), data);
    if ((m == WIFI_STA || m == WIFI_AP_STA) && WiFi.status() == WL_CONNECTED)
      sendTo(WiFi.localIP(), WiFi.subnetMask(), data);
    RNS::InterfaceImpl::handle_outgoing(data);
    return true;
  }
private:
  bool wifiReady() const {
    wifi_mode_t m = WiFi.getMode();
    if (m == WIFI_AP) return true;
    if (m == WIFI_AP_STA) return true;
    if (m == WIFI_STA) return WiFi.status() == WL_CONNECTED;
    return false;
  }
  void sendTo(IPAddress ip, IPAddress mask, const RNS::Bytes& data) {
    for (int i = 0; i < 4; i++) ip[i] = ip[i] | (uint8_t)~mask[i];
    if (udp.beginPacket(ip, UDP_PORT)) { udp.write(data.data(), data.size()); udp.endPacket(); }
  }
  WiFiUDP udp;
  bool udpBound = false;
};

class Heard : public RNS::AnnounceHandler {
public:
  Heard() : RNS::AnnounceHandler("fieldhub.node") {}
  void received_announce(const RNS::Bytes& hash, const RNS::Identity&, const RNS::Bytes& app) override {
    String h = hash.toHex().c_str();
    String name = app ? cleanText(app.data(), app.size(), 24) : String("?");
    Lock l;
    int slot = 0;
    for (int i = 0; i < 8; i++) {
      if (peers[i].hash == h) { slot = i; break; }
      if (peers[i].at < peers[slot].at) slot = i;
    }
    peers[slot] = Peer{h, name, (uint32_t)(millis() / 1000) + 1};
    bumpSeq();
  }
};

static RNS::Reticulum reticulum({RNS::Type::NONE});
static RNS::Interface iface({RNS::Type::NONE});
static RNS::Interface wifiIface({RNS::Type::NONE});
static RNS::Identity identity({RNS::Type::NONE});
static RNS::Destination inbox({RNS::Type::NONE});

extern String fhBuildCompactTelemetryLine();
extern String fhSentryPeer();

static void onPacket(const RNS::Bytes& data, const RNS::Packet&) {
  String text = cleanText(data.data(), data.size(), MAX_TEXT);
  addMsg("in", "", text, "received");

  String low = text;
  low.trim();
  low.toLowerCase();
  if (low == "@status" || low == "status?" || low == "fh status") {
    String replyPeer = fhSentryPeer();
    if (replyPeer.length() != 32) {
      Lock l;
      uint32_t newestAt = 0;
      for (auto& p : peers) {
        if (p.at > newestAt && p.hash.length() == 32) {
          newestAt = p.at;
          replyPeer = p.hash;
        }
      }
    }
    if (replyPeer.length() == 32) {
      String reply = fhBuildCompactTelemetryLine();
      if (reply.length() > MAX_TEXT) reply = reply.substring(0, MAX_TEXT);
      Lock l;
      if (!reqSend) {
        reqSendHash = replyPeer;
        reqSendText = reply;
        reqSend = true;
      }
    }
  }
}

static void loadIdentity() {
  Preferences p;
  p.begin("fh-rns", false);
  uint8_t key[128];
  size_t n = p.getBytesLength("key");
  identity = RNS::Identity(false);
  if (n > 0 && n <= sizeof(key)) {
    p.getBytes("key", key, n);
    RNS::Bytes prv; prv.append(key, n);
    identity.load_private_key(prv);
  } else {
    identity = RNS::Identity();
    RNS::Bytes prv = identity.get_private_key();
    p.putBytes("key", prv.data(), prv.size());
  }
  p.end();
}

static bool startStack() {
  if (!LittleFS.begin(true)) { Lock l; lastError = "LittleFS mount failed"; bumpSeq(); return false; }
  static microStore::FileSystem fs{microStore::Adapters::LittleFSFileSystem("/littlefs")};
  fs.init();
  RNS::Utilities::OS::register_filesystem(fs);

  wifiIface = new WifiIf();
  wifiIface.mode(RNS::Type::Interface::MODE_FULL);
  RNS::Transport::register_interface(wifiIface);
  wifiIface.start();

  if (cfg.enabled) {                        // otherwise SX1262 + KCT8103L stay unpowered until antenna confirmed
    iface = new LoRaIf();
    iface.mode(RNS::Type::Interface::MODE_FULL);
    bool ok = iface.start();                // a radio fault leaves BLE/Wi-Fi working
    if (ok) RNS::Transport::register_interface(iface);
    { Lock l; lora = ok ? "on" : "failed"; bumpSeq(); }
    ::Serial.printf("[RNS] SX1262 LoRa %.3fMHz BW%.0f SF%d CR%d %ddBm -> %s\n",
                    cfg.freq, cfg.bw, cfg.sf, cfg.cr, cfg.power,
                    ok ? "OK" : lastError.c_str());
  } else {
    ::Serial.println(F("[RNS] LoRa radio disabled in config (attach 915MHz antenna & enable in LoRa RNS)"));
  }

  reticulum = RNS::Reticulum();
  reticulum.transport_enabled(false);
  reticulum.start();
  loadIdentity();
  inbox = RNS::Destination(identity, RNS::Type::Destination::IN, RNS::Type::Destination::SINGLE, APP, ASPECT);
  inbox.set_packet_callback(onPacket);
  inbox.set_proof_strategy(RNS::Type::Destination::PROVE_ALL);
  static RNS::HAnnounceHandler handler(new Heard());
  RNS::Transport::register_announce_handler(handler);

  {
    Lock l;
    myHash = inbox.hash().toHex().c_str();
    bumpSeq();
  }
  ::Serial.printf("[RNS] Reticulum running — node hash: %s\n", myHash.c_str());
  return true;
}

static void announceNow() {
  String name = "FIELDHUB-" + myHash.substring(0, 4);
  RNS::Bytes app; app.append((const uint8_t*)name.c_str(), name.length());
  inbox.announce(app);
}

static void sendNow(const String& hex, const String& text) {
  uint32_t id = addMsg("out", hex, text, "sending");
  RNS::Bytes dest; dest.assignHex(hex.c_str());
  RNS::Identity remote = RNS::Identity::recall(dest);
  if (!remote) { setMsgStatus(id, "unknown peer: wait for its announce"); return; }
  RNS::Destination out(remote, RNS::Type::Destination::OUT, RNS::Type::Destination::SINGLE, APP, ASPECT);
  if (out.hash() != dest) { setMsgStatus(id, "peer is not a fieldhub.node"); return; }
  RNS::Bytes payload; payload.append((const uint8_t*)text.c_str(), text.length());
  RNS::Packet packet(out, payload);
  RNS::PacketReceipt receipt = packet.receipt_send();
  if (!receipt) { setMsgStatus(id, "send failed"); return; }
  setMsgStatus(id, "sent, no proof yet");
  receipt.set_timeout(30);
  receipt.set_delivery_handler([id](const RNS::PacketReceipt&) { setMsgStatus(id, "delivered"); });
  receipt.set_timeout_handler([id](const RNS::PacketReceipt&) { setMsgStatus(id, "no proof (timeout)"); });
}

static void netTask(void*) {
  try {
    if (!startStack()) {
      { Lock l; state = "failed"; bumpSeq(); }
      ::Serial.printf("[RNS] Stack failed: %s\n", lastError.c_str());
      vTaskDelete(nullptr);
      return;
    }
  } catch (const std::exception& e) {
    { Lock l; state = "failed"; lastError = e.what(); bumpSeq(); }
    ::Serial.printf("[RNS] Startup exception: %s\n", e.what());
    vTaskDelete(nullptr);
    return;
  }
  { Lock l; state = "running"; reqAnnounce = cfg.enabled; bumpSeq(); }
  for (;;) {
    bool announce, send; String hex, text;
    {
      Lock l;
      announce = reqAnnounce; reqAnnounce = false;
      send = reqSend; reqSend = false;
      if (send) { hex = reqSendHash; text = reqSendText; }
    }
    try {
      reticulum.loop();
      if (announce) announceNow();
      if (send) sendNow(hex, text);
    } catch (const std::exception& e) { Lock l; lastError = e.what(); bumpSeq(); }
    vTaskDelay(pdMS_TO_TICKS(15));
  }
}

static bool validCfg(const RadioCfg& c) {
  bool bw = c.bw == 125.0f || c.bw == 250.0f || c.bw == 500.0f;
  return c.freq >= 902.0f && c.freq <= 928.0f && bw && c.sf >= 7 && c.sf <= 12 &&
         c.cr >= 5 && c.cr <= 8 && c.power >= -9 && c.power <= MAX_DBM;
}

void netBegin() {
  mux = xSemaphoreCreateMutex();
  Preferences p;
  p.begin("fh-radio", false);
  RadioCfg c = {p.getBool("on", false), p.getFloat("freq", 915.0f), p.getFloat("bw", 125.0f),
                p.getInt("sf", 8), p.getInt("cr", 5), p.getInt("pwr", 2), p.getBool("udp", true)};
  p.end();
  if (validCfg(c)) cfg = c;
  xTaskCreatePinnedToCore(netTask, "rns", 20480, nullptr, 1, nullptr, 0);
}

void netSetWifiBusy(bool busy) { wifiBusy = busy; }
uint32_t netChangeSeq() { return changeSeq; }

RadioCfg netConfig() { return cfg; }

String netSaveConfig(const RadioCfg& c) {
  if (!validCfg(c)) return "Out of range: 902-928 MHz, BW 125/250/500, SF 7-12, CR 5-8, power -9 to " + String(MAX_DBM);
  Preferences p;
  p.begin("fh-radio", false);
  p.putBool("on", c.enabled); p.putFloat("freq", c.freq); p.putFloat("bw", c.bw);
  p.putInt("sf", c.sf); p.putInt("cr", c.cr); p.putInt("pwr", c.power);
  p.putBool("udp", c.wifiUdp);
  p.end();
  return "";
}

String netAnnounce() {
  Lock l;
  if (state != "running") return "Reticulum is not running";
  reqAnnounce = true;
  return "";
}

String netSend(const String& hex, const String& text) {
  if (hex.length() != 32) return "Peer hash must be 32 hex characters";
  for (size_t i = 0; i < hex.length(); i++) if (!isxdigit((unsigned char)hex[i])) return "Peer hash must be hex";
  if (!text.length() || text.length() > MAX_TEXT) return "Message must be 1-200 characters";
  Lock l;
  if (state != "running") return "Reticulum is not running";
  if (reqSend) return "Previous message still queued";
  reqSendHash = hex; reqSendHash.toLowerCase(); reqSendText = text; reqSend = true;
  return "";
}

String jsonStr(const String& s) {
  String o = "\"";
  for (size_t i = 0; i < s.length(); ++i) {
    char c = s[i];
    if (c == '"' || c == '\\') { o += '\\'; o += c; }
    else if (c == '\n') o += "\\n";
    else if (c == '\r') o += "\\r";
    else if (c == '\t') o += "\\t";
    else if ((uint8_t)c >= 32) o += c;
  }
  return o + "\"";
}

String netJson() {
  Lock l;
  String j = "{\"state\":" + jsonStr(state) + ",\"lora\":" + jsonStr(lora) + ",\"hash\":" + jsonStr(myHash) + ",\"error\":" + jsonStr(lastError) +
    ",\"rx\":" + rxFrames + ",\"tx\":" + txFrames + ",\"txerr\":" + txErrors + ",\"rssi\":" + String(rssi, 1) +
    ",\"snr\":" + String(snr, 1) + ",\"cfg\":{\"on\":" + (cfg.enabled ? "true" : "false") + ",\"freq\":" + String(cfg.freq, 3) +
    ",\"bw\":" + String(cfg.bw, 0) + ",\"sf\":" + cfg.sf + ",\"cr\":" + cfg.cr + ",\"power\":" + cfg.power +
    ",\"udp\":" + (cfg.wifiUdp ? "true" : "false") + "},\"peers\":[";
  bool first = true;
  uint32_t now = millis() / 1000 + 1;
  for (auto& p : peers) if (p.at) {
    j += String(first ? "" : ",") + "{\"hash\":" + jsonStr(p.hash) + ",\"name\":" + jsonStr(p.name) + ",\"age\":" + (now - p.at) + "}";
    first = false;
  }
  j += "],\"msgs\":[";
  first = true;
  for (auto& m : msgs) if (m.id) {
    j += String(first ? "" : ",") + "{\"id\":" + m.id + ",\"at\":" + m.at + ",\"dir\":" + jsonStr(m.dir) +
         ",\"peer\":" + jsonStr(m.peer) + ",\"text\":" + jsonStr(m.text) + ",\"status\":" + jsonStr(m.status) + "}";
    first = false;
  }
  return j + "]}";
}

String netSummary() {
  Lock l;
  int n = 0; for (auto& p : peers) if (p.at) n++;
  if (state == "running") return "RNS " + String(lora == "on" ? "LoRa" : (lora == "failed" ? "Err" : "Off")) + " p" + n;
  return "RNS " + state;
}
