#include "oui_db.h"
#include <LittleFS.h>
#include <vector>

struct BuiltinOui {
  uint8_t b0, b1, b2;
  const char* vendor;
  const char* model;
  const char* category;
};

// Curated IEEE OUI + device family database stored in flash (zero RAM overhead).
// Exact 6-byte MAC overrides and additional OUIs can be added in LittleFS /oui_db.csv.
static const BuiltinOui OUI_BUILTIN[] PROGMEM = {
  // Drones & UAVs
  {0x60, 0x60, 0x1F, "DJI", "Mavic/Phantom/Mini", "Drone"},
  {0x34, 0xD2, 0x62, "DJI", "Air/Mini/FPV Series", "Drone"},
  {0x48, 0x1C, 0xB9, "DJI", "OcuSync Controller/UAV", "Drone"},
  {0x04, 0xA8, 0x5A, "DJI", "Mavic/Matrice Series", "Drone"},
  {0xE4, 0x7A, 0x2C, "DJI", "DJI Aircraft/RC", "Drone"},
  {0x58, 0xB8, 0x58, "DJI", "DJI Wireless Module", "Drone"},
  {0xD4, 0x3A, 0x2E, "DJI", "DJI Aircraft/RC", "Drone"},
  {0xAC, 0xB5, 0x7D, "DJI", "DJI Aircraft/RC", "Drone"},
  {0x90, 0x03, 0xB7, "Parrot", "Anafi/Bebop UAV", "Drone"},
  {0xA0, 0x14, 0x3D, "Parrot", "Anafi/AR.Drone", "Drone"},
  {0x00, 0x12, 0x1C, "Parrot", "Parrot UAV/Skycontroller", "Drone"},
  {0x00, 0x26, 0x7E, "Parrot", "Parrot UAV", "Drone"},
  {0xEC, 0x5B, 0xCD, "Autel", "EVO Series UAV", "Drone"},
  {0x70, 0x88, 0x6B, "Autel", "Autel Robotics UAV", "Drone"},
  {0x38, 0x1D, 0x14, "Skydio", "Skydio 2/X2/X10 UAV", "Drone"},
  {0xE0, 0xB6, 0xF5, "Yuneec", "Typhoon/Mantis UAV", "Drone"},

  // Surveillance, ALPR & Trackers
  {0x58, 0x8E, 0x81, "Flock Safety", "ALPR/Penguin Camera", "Surveillance"},
  {0xEC, 0x1B, 0xBD, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0x90, 0x35, 0xEA, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0x04, 0x0D, 0x84, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0xF0, 0x82, 0xC0, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0x1C, 0x34, 0xF1, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0x38, 0x5B, 0x44, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0x94, 0x34, 0x69, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0xB4, 0xE3, 0xF9, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0x70, 0xC9, 0x4E, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0x3C, 0x91, 0x80, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0xD8, 0xF3, 0xBC, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0x80, 0x30, 0x49, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0x14, 0x5A, 0xFC, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0x74, 0x4C, 0xA1, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0x08, 0x3A, 0x88, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0x9C, 0x2F, 0x9D, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0x94, 0x08, 0x53, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0xE4, 0xAA, 0xEA, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0xB4, 0x1E, 0x52, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0xD4, 0x11, 0xD6, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0xC0, 0x35, 0x32, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0xF4, 0x6A, 0xDD, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0x24, 0xB2, 0xB9, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0x00, 0xF4, 0x8D, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0xD0, 0x39, 0x57, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0xE8, 0xD0, 0xFC, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0xB8, 0x1E, 0xA4, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0x70, 0x08, 0x94, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0x58, 0x00, 0xE3, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0x5C, 0x93, 0xA2, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0x64, 0x6E, 0x69, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0x14, 0xB5, 0xCD, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0xE0, 0x0A, 0xF6, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0xF8, 0xA2, 0xD6, "Flock Safety", "ALPR Camera Node", "Surveillance"},
  {0x00, 0x25, 0xDF, "Axon Enterprise", "Fleet/Signal/BodyWorn", "Surveillance"},
  {0x00, 0x1D, 0x20, "Genetec", "AutoVu ALPR System", "Surveillance"},
  {0x00, 0x18, 0x85, "Avigilon", "ALPR/Security Camera", "Surveillance"},
  {0x70, 0x1A, 0xD5, "Avigilon", "ALPR/Security Camera", "Surveillance"},
  {0x00, 0x14, 0x97, "Tattile", "Vega ANPR Camera", "Surveillance"},
  {0x00, 0x0A, 0x8D, "Neology/PIPS", "PIPS ALPR Camera", "Surveillance"},
  {0x00, 0x11, 0x3B, "Jenoptik", "TraffiStar/Vector ANPR", "Surveillance"},
  {0x00, 0x1B, 0x1B, "Kapsch", "TrafficCom ANPR", "Surveillance"},
  {0x00, 0x30, 0x44, "Cradlepoint", "Mobile Fleet Router", "Vehicle"},
  {0x00, 0xA0, 0xD5, "Sierra Wireless", "AirLink Fleet Router", "Vehicle"},
  {0x00, 0x14, 0x3E, "Sierra Wireless", "Mobile Gateway", "Vehicle"},
  {0xC0, 0x56, 0xE3, "Hikvision", "IP Camera/NVR", "Camera"},
  {0x44, 0x19, 0xB6, "Hikvision", "IP Camera/NVR", "Camera"},
  {0xBC, 0xAD, 0x28, "Hikvision", "IP Camera", "Camera"},
  {0xA0, 0xBD, 0x1D, "Dahua", "IP Camera/NVR", "Camera"},
  {0x3C, 0xEF, 0x8C, "Dahua", "IP Camera", "Camera"},
  {0xE0, 0x50, 0x8B, "Dahua", "IP Camera", "Camera"},
  {0x00, 0x40, 0x8C, "Axis", "Network Camera", "Camera"},
  {0xAC, 0xCC, 0x8E, "Axis", "Network Camera", "Camera"},
  {0xA4, 0xC1, 0x38, "Telink/Govee", "Smart LED/BLE Sensor", "IoT"},
  {0x60, 0x74, 0xF4, "Govee", "Smart LED/Sensor", "IoT"},
  {0xD4, 0xAD, 0xFC, "Govee", "Smart LED/Sensor", "IoT"},
  {0x80, 0xE1, 0x26, "Flipper Devices", "Flipper Zero BLE", "RF-Tool"},
  {0x80, 0xE1, 0x27, "Flipper Devices", "Flipper Zero BLE", "RF-Tool"},
  {0x0C, 0xFA, 0x22, "Flipper Devices", "Flipper Zero", "RF-Tool"},
  {0xD4, 0xD6, 0x91, "Meta", "Ray-Ban/Quest Device", "Wearable"},
  {0x2C, 0x26, 0x17, "Meta", "Quest/Smart Glasses", "Wearable"},
  {0x48, 0x05, 0xE2, "Meta", "Ray-Ban Smart Glasses", "Wearable"},
  {0x80, 0xF3, 0xEF, "Meta", "Meta Wearable", "Wearable"},
  {0xD4, 0xF5, 0x13, "Tile", "Tile BLE Tracker", "Tracker"},
  {0x10, 0xC6, 0xFC, "Garmin", "GPS Watch/Tracker", "Wearable"},

  // IoT Sensors & Smart Home
  {0x24, 0x0A, 0xC4, "Espressif", "ESP32 IoT Module", "IoT"},
  {0x30, 0xAE, 0xA4, "Espressif", "ESP32 IoT Module", "IoT"},
  {0x7C, 0x9E, 0xBD, "Espressif", "ESP32 IoT Module", "IoT"},
  {0xA4, 0xCF, 0x12, "Espressif", "ESP8266/ESP32 IoT", "IoT"},
  {0xC8, 0x2B, 0x96, "Espressif", "ESP32/ESP8266 IoT", "IoT"},
  {0xDC, 0xDA, 0x0C, "Espressif", "ESP32-S3 IoT", "IoT"},
  {0x48, 0x27, 0xE2, "Espressif", "ESP32-S3/C3 IoT", "IoT"},
  {0xEC, 0x62, 0x60, "Espressif", "ESP32 IoT Sensor", "IoT"},
  {0x34, 0x85, 0x18, "Espressif", "ESP32-S3 IoT", "IoT"},
  {0xF4, 0x12, 0xFA, "Espressif", "ESP32-S3 IoT", "IoT"},
  {0x84, 0xCC, 0xA8, "Espressif", "ESP8266/ESP32 IoT", "IoT"},
  {0xE8, 0xDB, 0x84, "Espressif/Shelly", "Shelly/ESP Smart Relay", "IoT"},
  {0xB4, 0xE6, 0x2D, "Espressif", "ESP32 IoT Module", "IoT"},
  {0x08, 0x3A, 0xF2, "Espressif", "ESP32 IoT Module", "IoT"},
  {0x94, 0xB9, 0x7E, "Espressif", "ESP32 IoT Module", "IoT"},
  {0xC4, 0x5B, 0xBE, "Shelly", "Shelly Plus/Pro Relay", "IoT"},
  {0xA8, 0x03, 0x2A, "Shelly", "Shelly Smart Sensor", "IoT"},
  {0x3C, 0x61, 0x05, "Shelly", "Shelly Smart Switch", "IoT"},
  {0x8C, 0xAA, 0xB5, "Shelly", "Shelly IoT Device", "IoT"},
  {0xD8, 0xF1, 0x5B, "Tuya", "Smart Plug/Sensor", "IoT"},
  {0x10, 0xD5, 0x61, "Tuya", "Tuya Wi-Fi Sensor", "IoT"},
  {0x70, 0x89, 0x76, "Tuya", "Tuya Smart Device", "IoT"},
  {0x84, 0xE3, 0x42, "Tuya", "Tuya Smart Device", "IoT"},
  {0x50, 0x8A, 0x06, "Tuya", "Tuya Smart Device", "IoT"},
  {0xA0, 0x92, 0x08, "Tuya", "Tuya Smart Device", "IoT"},
  {0x00, 0x17, 0x88, "Philips Hue", "Hue Bridge/Light", "IoT"},
  {0xEC, 0xB5, 0xFA, "Philips Hue", "Hue Bridge v2", "IoT"},
  {0x54, 0xEF, 0x44, "Aqara/Lumi", "Aqara Hub/Sensor", "IoT"},
  {0x04, 0xCF, 0x8C, "Aqara/Xiaomi", "Smart Home Sensor", "IoT"},
  {0x78, 0x11, 0xDC, "Xiaomi/Lumi", "Smart Home Gateway", "IoT"},
  {0x34, 0x3E, 0xA4, "Ring", "Ring Doorbell/Cam", "IoT"},
  {0x54, 0xE0, 0x19, "Ring", "Ring Camera/Alarm", "IoT"},
  {0x9C, 0x76, 0x13, "Ring", "Ring Security Sensor", "IoT"},
  {0xB0, 0x09, 0xDA, "Ring", "Ring Doorbell/Cam", "IoT"},
  {0x18, 0xB4, 0x30, "Nest", "Thermostat/Protect", "IoT"},
  {0x64, 0x16, 0x66, "Nest", "Nest Cam/Thermostat", "IoT"},
  {0xD8, 0xEB, 0x46, "Google Nest", "Nest Hub/Speaker", "IoT"},
  {0xF4, 0xF5, 0xD8, "Google", "Home/Chromecast", "IoT"},
  {0x44, 0x07, 0x0B, "Google", "Nest/Home Device", "IoT"},
  {0x2C, 0xAA, 0x8E, "Wyze", "Wyze Cam/Sensor", "IoT"},
  {0x7C, 0x78, 0xB2, "Wyze", "Wyze Cam v3/v4", "IoT"},
  {0xD0, 0x3F, 0x27, "Wyze", "Wyze Smart Sensor", "IoT"},
  {0xFC, 0x65, 0xDE, "Amazon", "Echo/Smart Home", "IoT"},
  {0x74, 0xC2, 0x46, "Amazon", "Echo/Fire/Blink", "IoT"},
  {0x44, 0x65, 0x0D, "Amazon", "Echo/Kindle", "IoT"},
  {0x68, 0x54, 0xFD, "Amazon", "Echo/Smart Plug", "IoT"},
  {0xA0, 0x02, 0xDC, "Amazon", "Echo/Ring/Blink", "IoT"},
  {0x38, 0xF7, 0x3D, "Amazon", "Echo/Blink Cam", "IoT"},
  {0x44, 0x61, 0x32, "Ecobee", "Smart Thermostat", "IoT"},
  {0x60, 0x01, 0x94, "Sonoff/Itead", "Sonoff Smart Relay", "IoT"},
  {0xCC, 0x50, 0xE3, "Sonoff/Espressif", "Sonoff/Tasmota IoT", "IoT"},
  {0x48, 0xE1, 0xE9, "Meross", "Smart Plug/Garage", "IoT"},
  {0x9C, 0xD3, 0x6D, "Arlo", "Arlo Base/Camera", "IoT"},
  {0xA0, 0x40, 0xA0, "Arlo/Netgear", "Arlo Security Cam", "IoT"},
  {0xC8, 0x47, 0x8C, "SwitchBot", "SwitchBot Hub/Bot", "IoT"},
  {0x00, 0x0E, 0x58, "Sonos", "Sonos Speaker", "IoT"},
  {0x5C, 0xAA, 0xFD, "Sonos", "Sonos Speaker", "IoT"},
  {0x78, 0x28, 0xCA, "Sonos", "Sonos Speaker", "IoT"},
  {0xB8, 0xE9, 0x37, "Sonos", "Sonos Speaker", "IoT"},
  {0x48, 0xA6, 0xB8, "Sonos", "Sonos Era/One", "IoT"},
  {0xB0, 0xA7, 0x37, "Roku", "Roku Streaming Device", "IoT"},
  {0xDC, 0x3A, 0x5E, "Roku", "Roku TV/Stick", "IoT"},
  {0x4C, 0xFC, 0xAA, "Tesla", "Vehicle/Wall Connector", "Vehicle"},
  {0xDC, 0x44, 0x27, "Tesla", "Vehicle Wi-Fi/BLE", "Vehicle"},
  {0x98, 0xED, 0x5C, "Tesla", "Vehicle Module", "Vehicle"},
  {0xB8, 0x27, 0xEB, "Raspberry Pi", "RPi 3/Zero W", "SBC"},
  {0xDC, 0xA6, 0x32, "Raspberry Pi", "RPi 4 Model B", "SBC"},
  {0xE4, 0x5F, 0x01, "Raspberry Pi", "RPi 4/CM4/Zero 2W", "SBC"},
  {0x28, 0xCD, 0xC1, "Raspberry Pi", "RPi Pico W/5", "SBC"},
  {0xD8, 0x3A, 0xDD, "Raspberry Pi", "RPi 5/4B", "SBC"},

  // Networking & Endpoints
  {0x00, 0x15, 0x6D, "Ubiquiti", "airMAX/UniFi AP", "Router"},
  {0x24, 0xA4, 0x3C, "Ubiquiti", "UniFi AP/Switch", "Router"},
  {0x78, 0x8A, 0x20, "Ubiquiti", "UniFi AP", "Router"},
  {0x80, 0x2A, 0xA8, "Ubiquiti", "UniFi AC AP", "Router"},
  {0xFC, 0xEC, 0xDA, "Ubiquiti", "UniFi AP/UDM", "Router"},
  {0xB4, 0xFB, 0xE4, "Ubiquiti", "UniFi Wi-Fi 6 AP", "Router"},
  {0x74, 0x83, 0xC2, "Ubiquiti", "UniFi Gateway/AP", "Router"},
  {0x00, 0x18, 0x0A, "Cisco Meraki", "Meraki MR AP", "Router"},
  {0x0C, 0x8D, 0xDB, "Cisco Meraki", "Meraki AP/Switch", "Router"},
  {0x88, 0x15, 0x44, "Cisco Meraki", "Meraki MR Series", "Router"},
  {0x00, 0x0B, 0x86, "Aruba/HPE", "Aruba Enterprise AP", "Router"},
  {0x24, 0xDE, 0xC6, "Aruba/HPE", "Aruba Instant AP", "Router"},
  {0x9C, 0x1C, 0x12, "Aruba/HPE", "Aruba AP", "Router"},
  {0x4C, 0x5E, 0x0C, "MikroTik", "RouterBOARD", "Router"},
  {0x6C, 0x3B, 0x6B, "MikroTik", "hAP/RouterBOARD", "Router"},
  {0xCC, 0x2D, 0xE0, "MikroTik", "MikroTik AP/Router", "Router"},
  {0xD4, 0xCA, 0x6D, "MikroTik", "RouterBOARD", "Router"},
  {0x14, 0xCC, 0x20, "TP-Link", "Archer/Deco Router", "Router"},
  {0x50, 0xC7, 0xBF, "TP-Link", "Kasa/Archer Device", "Router"},
  {0x60, 0xE3, 0x27, "TP-Link", "Archer/Omada AP", "Router"},
  {0x98, 0xDA, 0xC4, "TP-Link", "Deco/Tapo Device", "Router"},
  {0xC0, 0x06, 0xC3, "TP-Link", "Omada/Archer AP", "Router"},
  {0x20, 0x4E, 0x7F, "Netgear", "Nighthawk/Orbi", "Router"},
  {0x44, 0x94, 0xFC, "Netgear", "Netgear Router/AP", "Router"},
  {0x84, 0x1B, 0x5E, "Netgear", "Orbi/Nighthawk", "Router"},
  {0x04, 0x92, 0x26, "ASUS", "RT-AX/ZenWiFi", "Router"},
  {0x1C, 0x87, 0x2C, "ASUS", "ASUS Router", "Router"},
  {0xAC, 0x9E, 0x17, "ASUS", "ASUS Router", "Router"},
  {0x00, 0x14, 0xBF, "Linksys", "Linksys Router", "Router"},
  {0x14, 0x91, 0x82, "Linksys", "Velop/Linksys AP", "Router"},
  {0x18, 0x90, 0x88, "eero", "eero Mesh Node", "Router"},
  {0x34, 0x1E, 0x6B, "eero", "eero Pro Mesh", "Router"},
  {0x74, 0x24, 0x9F, "Starlink", "Starlink Wi-Fi Router", "Router"},
  {0x00, 0xCD, 0xFE, "Apple", "iPhone/iPad/Mac", "Client"},
  {0x28, 0xCF, 0xE9, "Apple", "MacBook/iPhone", "Client"},
  {0x3C, 0x22, 0xFB, "Apple", "MacBook/iPad", "Client"},
  {0xA4, 0x83, 0xE7, "Apple", "MacBook/iPhone", "Client"},
  {0xF0, 0x18, 0x98, "Apple", "iPhone/Mac", "Client"},
  {0xAC, 0xBC, 0x32, "Apple", "Apple Device", "Client"},
  {0x00, 0x1A, 0x8A, "Samsung", "Galaxy/SmartThings", "Client"},
  {0x34, 0x23, 0xBA, "Samsung", "Galaxy Device", "Client"},
  {0x50, 0x01, 0xBB, "Samsung", "Galaxy/TV", "Client"},
  {0x88, 0x32, 0x9B, "Samsung", "Galaxy Device", "Client"},
  {0xCC, 0x07, 0xAB, "Samsung", "Galaxy/IoT", "Client"},
  {0x00, 0x1B, 0x21, "Intel", "Intel Wi-Fi Adapter", "Client"},
  {0x3C, 0xF8, 0x62, "Intel", "Intel AX/AC NIC", "Client"},
  {0x68, 0x05, 0xCA, "Intel", "Intel NIC", "Client"},
  {0x00, 0xE0, 0x4C, "Realtek", "Realtek Wi-Fi/Eth", "Client"}
};

struct CustomOuiEntry {
  String key;       // "AA:BB:CC" (8 chars) or exact "AA:BB:CC:DD:EE:FF" (17 chars)
  String vendor;
  String model;
  String category;
};

struct ProtectedEntry {
  String mac;       // "AA:BB:CC:DD:EE:FF"
  String label;
};

static std::vector<CustomOuiEntry> sCustomDb;
static std::vector<ProtectedEntry> sProtected;
static const char* OUI_CSV_PATH = "/oui_db.csv";
static const char* PROTECTED_PATH = "/protected_macs.txt";

static String jsonEsc(const String& s) {
  String o = "\"";
  for (size_t i = 0; i < s.length(); i++) {
    char c = s[i];
    if (c == '\\' || c == '"') { o += '\\'; o += c; }
    else if ((uint8_t)c >= 32) o += c;
  }
  o += "\"";
  return o;
}

String ouiNormalize(const String& raw) {
  String hex;
  for (size_t i = 0; i < raw.length(); i++) {
    char c = raw[i];
    if ((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F')) {
      hex += (char)toupper((unsigned char)c);
    }
  }
  if (hex.length() != 6 && hex.length() != 12) return "";
  String out;
  for (size_t i = 0; i < hex.length(); i += 2) {
    if (i > 0) out += ':';
    out += hex[i];
    out += hex[i + 1];
  }
  return out;
}

static bool parseHexByte(const String& s, size_t off, uint8_t& out) {
  if (off + 2 > s.length()) return false;
  char buf[3] = {s[off], s[off + 1], '\0'};
  char* endp = nullptr;
  long v = strtol(buf, &endp, 16);
  if (endp != buf + 2 || v < 0 || v > 255) return false;
  out = (uint8_t)v;
  return true;
}

static void formatMacBytes(const uint8_t mac[6], char out[18]) {
  snprintf(out, 18, "%02X:%02X:%02X:%02X:%02X:%02X",
           mac[0], mac[1], mac[2], mac[3], mac[4], mac[5]);
}

static void loadCustomCsv() {
  sCustomDb.clear();
  if (!LittleFS.exists(OUI_CSV_PATH)) return;
  File f = LittleFS.open(OUI_CSV_PATH, FILE_READ);
  if (!f) return;
  while (f.available() && sCustomDb.size() < 400) {
    String line = f.readStringUntil('\n');
    line.trim();
    if (!line.length() || line.startsWith("#")) continue;
    int c1 = line.indexOf(',');
    if (c1 <= 0) continue;
    String key = ouiNormalize(line.substring(0, c1));
    if (!key.length()) continue;
    String rest = line.substring(c1 + 1);
    int c2 = rest.indexOf(',');
    String vendor = (c2 < 0) ? rest : rest.substring(0, c2);
    String rest2 = (c2 < 0) ? String("") : rest.substring(c2 + 1);
    int c3 = rest2.indexOf(',');
    String model = (c3 < 0) ? rest2 : rest2.substring(0, c3);
    String category = (c3 < 0) ? String("Custom") : rest2.substring(c3 + 1);
    vendor.trim(); model.trim(); category.trim();
    if (!category.length()) category = "Custom";
    sCustomDb.push_back(CustomOuiEntry{key, vendor, model, category});
  }
  f.close();
}

static void loadProtectedList() {
  sProtected.clear();
  if (!LittleFS.exists(PROTECTED_PATH)) return;
  File f = LittleFS.open(PROTECTED_PATH, FILE_READ);
  if (!f) return;
  while (f.available() && sProtected.size() < 128) {
    String line = f.readStringUntil('\n');
    line.trim();
    if (!line.length() || line.startsWith("#")) continue;
    int bar = line.indexOf('|');
    String macRaw = (bar < 0) ? line : line.substring(0, bar);
    String label = (bar < 0) ? String("Protected IoT") : line.substring(bar + 1);
    String mac = ouiNormalize(macRaw);
    if (mac.length() != 17) continue;
    label.trim();
    sProtected.push_back(ProtectedEntry{mac, label});
  }
  f.close();
}

static bool persistProtectedList() {
  File f = LittleFS.open(PROTECTED_PATH, FILE_WRITE);
  if (!f) return false;
  for (const auto& e : sProtected) {
    f.println(e.mac + "|" + e.label);
  }
  f.close();
  return true;
}

void ouiDbBegin() {
  if (!LittleFS.exists(OUI_CSV_PATH)) {
    File f = LittleFS.open(OUI_CSV_PATH, FILE_WRITE);
    if (f) {
      f.println("# FIELDHUB Local MAC/OUI Model Database");
      f.println("# Format: MAC_OR_OUI,Vendor,Model,Category");
      f.println("# Example: AA:BB:CC:DD:EE:FF,Shelly,Plus 1PM Sensor,IoT");
      f.close();
    }
  }
  ouiDbReload();
}

void ouiDbReload() {
  loadCustomCsv();
  loadProtectedList();
}

bool ouiIsProtectedStr(const String& macStr) {
  String norm = ouiNormalize(macStr);
  if (norm.length() != 17) return false;
  for (const auto& p : sProtected) {
    if (p.mac == norm) return true;
  }
  return false;
}

bool ouiIsProtectedBytes(const uint8_t mac[6]) {
  if (!mac) return false;
  char buf[18];
  formatMacBytes(mac, buf);
  String norm(buf);
  for (const auto& p : sProtected) {
    if (p.mac == norm) return true;
  }
  return false;
}

bool ouiSetProtected(const String& macStr, bool protect, const String& label) {
  String norm = ouiNormalize(macStr);
  if (norm.length() != 17) return false;
  for (size_t i = 0; i < sProtected.size(); i++) {
    if (sProtected[i].mac == norm) {
      if (!protect) {
        sProtected.erase(sProtected.begin() + i);
      } else if (label.length()) {
        sProtected[i].label = label;
      }
      return persistProtectedList();
    }
  }
  if (protect) {
    String lbl = label.length() ? label : String("Protected IoT");
    sProtected.push_back(ProtectedEntry{norm, lbl});
    return persistProtectedList();
  }
  return true;
}

bool ouiSaveCustomEntry(const String& macOrOui, const String& vendor, const String& model, const String& category) {
  String key = ouiNormalize(macOrOui);
  if (!key.length()) return false;
  String v = vendor; v.replace(",", " "); v.trim();
  String m = model;  m.replace(",", " "); m.trim();
  String c = category; c.replace(",", " "); c.trim();
  if (!c.length()) c = "Custom";

  bool replaced = false;
  for (auto& e : sCustomDb) {
    if (e.key == key) {
      e.vendor = v; e.model = m; e.category = c;
      replaced = true;
      break;
    }
  }
  if (!replaced) sCustomDb.push_back(CustomOuiEntry{key, v, m, c});

  File f = LittleFS.open(OUI_CSV_PATH, FILE_WRITE);
  if (!f) return false;
  f.println("# FIELDHUB Local MAC/OUI Model Database");
  f.println("# Format: MAC_OR_OUI,Vendor,Model,Category");
  for (const auto& e : sCustomDb) {
    f.println(e.key + "," + e.vendor + "," + e.model + "," + e.category);
  }
  f.close();
  return true;
}

MacIdentity ouiLookupStr(const String& macStr) {
  MacIdentity id;
  String norm = ouiNormalize(macStr);
  if (!norm.length()) {
    id.vendor = "Invalid";
    id.category = "Unknown";
    return id;
  }

  // Check protected status first
  if (norm.length() == 17) {
    for (const auto& p : sProtected) {
      if (p.mac == norm) {
        id.isProtected = true;
        if (p.label.length()) id.model = p.label;
        break;
      }
    }
  }

  String prefix = norm.substring(0, 8);

  // 1. Exact 6-byte MAC match in /oui_db.csv (highest priority)
  if (norm.length() == 17) {
    for (const auto& e : sCustomDb) {
      if (e.key == norm) {
        id.vendor = e.vendor;
        id.model = e.model;
        id.category = e.category;
        id.isCustom = true;
        return id;
      }
    }
  }

  // 2. 3-byte OUI match in /oui_db.csv
  for (const auto& e : sCustomDb) {
    if (e.key == prefix) {
      id.vendor = e.vendor;
      if (!id.model.length()) id.model = e.model;
      id.category = e.category;
      id.isCustom = true;
      return id;
    }
  }

  // 3. Built-in PROGMEM OUI table
  uint8_t b0 = 0, b1 = 0, b2 = 0;
  if (parseHexByte(prefix, 0, b0) && parseHexByte(prefix, 3, b1) && parseHexByte(prefix, 6, b2)) {
    const size_t n = sizeof(OUI_BUILTIN) / sizeof(OUI_BUILTIN[0]);
    for (size_t i = 0; i < n; i++) {
      uint8_t e0 = pgm_read_byte(&OUI_BUILTIN[i].b0);
      uint8_t e1 = pgm_read_byte(&OUI_BUILTIN[i].b1);
      uint8_t e2 = pgm_read_byte(&OUI_BUILTIN[i].b2);
      if (e0 == b0 && e1 == b1 && e2 == b2) {
        id.vendor = String((const char*)pgm_read_ptr(&OUI_BUILTIN[i].vendor));
        if (!id.model.length()) id.model = String((const char*)pgm_read_ptr(&OUI_BUILTIN[i].model));
        id.category = String((const char*)pgm_read_ptr(&OUI_BUILTIN[i].category));
        return id;
      }
    }
    if ((b0 & 0x02) != 0) {
      id.vendor = "Private/Random";
      if (!id.model.length()) id.model = "Locally Administered MAC";
      id.category = "Randomized";
      id.isRandomized = true;
      return id;
    }
  }

  id.vendor = "Unknown";
  if (!id.model.length()) id.model = "OUI " + prefix;
  id.category = "Unknown";
  return id;
}

MacIdentity ouiLookupBytes(const uint8_t mac[6]) {
  if (!mac) return ouiLookupStr("");
  char buf[18];
  formatMacBytes(mac, buf);
  return ouiLookupStr(String(buf));
}

size_t ouiCustomCount() { return sCustomDb.size(); }
size_t ouiProtectedCount() { return sProtected.size(); }

String ouiDbSummaryJson() {
  const size_t builtinN = sizeof(OUI_BUILTIN) / sizeof(OUI_BUILTIN[0]);
  String j = "{\"builtin\":" + String((unsigned long)builtinN) +
             ",\"custom\":" + String((unsigned long)sCustomDb.size()) +
             ",\"protected\":[";
  for (size_t i = 0; i < sProtected.size(); i++) {
    if (i) j += ",";
    j += "{\"mac\":" + jsonEsc(sProtected[i].mac) +
         ",\"label\":" + jsonEsc(sProtected[i].label) + "}";
  }
  j += "]}";
  return j;
}
