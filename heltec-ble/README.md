<p align="center">
  <img src="../assets/banner-fieldhub-marauder.jpg" alt="FIELDHUB Marauder FHM v0.4.0 Banner" width="100%" />
</p>

# FIELDHUB Marauder (FHM v2.0.0-beta.1) — Heltec WiFi LoRa 32 V4.3 R2 + Android BLE Companion

A **single-board, headless custom ESP32 Marauder build** for the **Heltec WiFi LoRa 32 V4.3 R2** (`ESP32-S3R2`, 16 MB flash, 2 MB QSPI PSRAM, SX1262 + KCT8103L FEM) with a **custom `2FA -> AUTOMATION` OLED boot animation**, **3-second auto-return Live Status Display**, **9-category animated OLED carousel** (including **CAN Bus**), **Bluetooth `≤ 60 s` countdown & `> 60 s` Temporary SoftAP Wi-Fi Bridge failover**, **bidirectional OLED <-> Android sync**, **local OUI DB + Watchlist + 915 MHz LoRa Sentry**, **conflict-free `/portals/` manager**, **Interactive Wardrive Map Overlay (KML/GPX export)**, and an **auto-pairing Android Studio (Gradle)** companion app.

> **Use only on networks, vehicles, spectrum, and devices you own or have explicit permission to assess.**
>
> **RF Hardware Safety:** Always attach a 915 MHz LoRa antenna before enabling the LoRa radio. The radio ships **OFF by default** in NVS, and SX1262 drive power is capped at `+10 dBm` because the KCT8103L front-end PA adds gain on top.
>
> **CAN Bus Electrical Safety:** Always wire automotive or bench CANH/CANL lines through a **3.3 V CAN transceiver** (`SN65HVD230` / `TJA1051T/3`) to Header J3 `GPIO 4` (`TX`) and `GPIO 6` (`RX`).

---

## Features

> **Full CLI & Tool Syntax Manual:** See [MARAUDER_MANUAL.md](MARAUDER_MANUAL.md) for complete command definitions, flags, CAN Bus syntax, and `fh` control commands.

- **Custom 5-Phase OLED Boot Animation & 3 s Auto-Return Status Screen (`fh_oled_carousel.cpp` + `oled_icons.h`)**:
  - Plays the `2FA -> Automation -> AUTOMATION` (`u8g2_font_profont22_tr`) animation on boot, then renders the 9-category 24×24 XBM icon carousel (**`WarDriver`**, **`WiFi`**, **`Bluetooth`**, **`Portals`**, **`LoRa RNS`**, **`MAC Lookup`**, **`Macros`**, **`CAN Bus`**, **`System`**) with smooth 180 ms right-to-left transitions.
  - Automatically returns to the **Live Status Display** 3 seconds after menu activity, rendering dynamic counters per active scanner (Wi-Fi AP/STA/Beacon/Probe/Auth/Mgmt/Data, BT/Flock/AirTag/RemoteID/Countdown/WiFi Bridge, LAN IPs, CAN unique IDs/FPS, Foxhunt bar, or Idle summary).
  - **MAJOR `4/4` Auth Packet Alert**: Full-screen pulsing/inverting `4/4 AUTH CAPTURED!` alert + white LED strobe + Android high-priority dialog & haptic vibration, then auto-returns to Status.
  - **Stealth OLED Mode (`fh stealth <0|1>`) & Low-Battery Safe Flush**: Blanks SSD1306 after 3 s idle when Stealth is ON; automatically flushes buffers and stops active scans if battery stays below 15% (`3.45 V`) for 10 s.
- **Bluetooth Timing & Temporary Heltec SoftAP Wi-Fi Bridge (`fh_wifi_bridge.cpp`, `cli_io.h`, `WifiBridgeTransport.java`)**:
  - Timed BT scans `≤ 60 s` (default `60 s`) pause phone BLE and display a live countdown timer on both OLED and Android (`BT <N>s`), auto-resuming BLE at `0 s`.
  - Timed BT scans `> 60 s` or untimed (`0` / `--dur 0`) automatically bring up a temporary WPA2 SoftAP (`FIELDHUB-BT-XXXX`, `192.168.4.1`, TCP port `7337`), hand off the Android app via `WifiNetworkSpecifier` (`WiFi BT` badge), stream live console/CTRL lines until `STOP`, then tear down the SoftAP and restore BLE.
- **Dedicated `CAN Bus` Category (`fh_canbus.cpp`, ESP32-S3 TWAI on `GPIO 4` & `GPIO 6`)**:
  - Header J3 **`GPIO 4` (`TX`)** and **`GPIO 6` (`RX`)** — GNSS `GPIO 38`/`39` untouched.
  - Dedicated OLED pinout card (`CANH -> XCVR -> Pin 4`, `CANL -> XCVR -> Pin 6`), selectable `125/250/500/1000 kbps`, safe `TWAI_MODE_LISTEN_ONLY`, read-only SAE J1979 Mode 01 OBD-II PIDs, last-10 unique CAN IDs (5/page) with single-ID filtering, and phone-local `candump` log capture.
- **Post-Scan Last-10 Paged Results (5/Page), Target Focus & CLI `Help` Browser**:
  - Emits `@FH:SCAN_RESULTS:` with the last 10 APs, Stations, BLE devices, and LAN IPs plus a 13-channel Wi-Fi congestion histogram (`chHist`).
  - Tap **`Results`** in Android to page 5 targets at a time and apply **`Focus`** (`fh focus <ap|sta|ble|ip|clear> <id>`) for single-target console filtering and one-tap actions (`info`, `foxhunt`, `csimotion`, `portscan`, `oui`, `watch`, `protect`).
- **Haptic Geiger Foxhunt, Watchlist (`/watchlist.txt`) & Off-Grid 915 MHz LoRa Sentry (`fh_watchlist.cpp`, `net.cpp`)**:
  - Live `@FH:FOXHUNT:` 4 Hz RSSI stream drives both the OLED signal bar and Android variable-cadence haptic pulses.
  - Watchlist entries trigger instant alerts; enabling **LoRa Sentry** relays rate-limited alerts over 915 MHz Reticulum to a configured peer hash and auto-replies to inbound `@status` telemetry queries.
- **Bidirectional Heltec OLED <-> Android Sync, Local OUI DB + Protected IoT Guardrail & Conflict-Free `/portals/`**:
  - Full PRG <-> Live OLED Mirror Strip lockstep, `PROGMEM` + `/oui_db.csv` vendor/model resolution, `/protected_macs.txt` guardrail, and LittleFS `/portals/` HTML manager with chunked BLE upload and conflict-free Wi-Fi handoff.
- **Internal 16 MB Flash Storage (`HAS_FLASH_SD`)**: Custom `partitions.csv` allocates `7.875 MB` to LittleFS storing `/portals/*.html`, `/oui_db.csv`, `/protected_macs.txt`, `/watchlist.txt`, `/settings.json`, microReticulum stores, and temporary high-bandwidth PCAPs.

---

## Heltec WiFi LoRa 32 V4.3 R2 Pinout

| Subsystem | Signal | ESP32-S3 GPIO | Notes |
|---|---|---:|---|
| **SX1262 LoRa** | NSS / SCK / MOSI / MISO | `8 / 9 / 10 / 11` | Dedicated SPI bus |
| **SX1262 LoRa** | RST / BUSY / DIO1 | `12 / 13 / 14` | DIO2 configured as RF switch (`PA_CPS`) |
| **KCT8103L FEM** | `VFEM_Ctrl` / `PA_CSD` / `PA_CTX` | `7 / 2 / 5` | `PA_CTX`: HIGH = TX PA, LOW = RX LNA |
| **OLED (SSD1306)** | SDA / SCL / RST / `Vext` | `17 / 18 / 21 / 36` | `Vext` active LOW |
| **CAN Bus (TWAI)** | `CAN_TX` (XCVR -> `CANH`) / `CAN_RX` (XCVR -> `CANL`) | **`4` / `6`** | Header J3 rail; requires 3.3 V transceiver (`SN65HVD230` / `TJA1051T/3`); CANable 2.0 / OBD-II ready |
| **GNSS (SH1.25-8P)** | `GNSS_TX` -> ESP32 RX (`GPS_TX`) | `39` | `Serial2` RX (9600 8N1) — untouched by CAN |
| **GNSS (SH1.25-8P)** | `GNSS_RX` <- ESP32 TX (`GPS_RX`) | `38` | `Serial2` TX — untouched by CAN |
| **GNSS (SH1.25-8P)** | `VGNSS_Ctrl` / `WAKE` / `RST` / `PPS` | `34 / 40 / 42 / 41` | `VGNSS_Ctrl` active LOW; `WAKE`/`RST` HIGH |
| **Battery ADC** | `VBAT_ADC` / `ADC_Ctrl` | `1 / 37` | Pull `37` HIGH to read `Vbat = 4.9 * Vadc` |
| **UI / Status** | PRG Button / White LED | `0 / 35` | PRG active LOW (`INPUT_PULLUP`) |

---

## Custom 16 MB Partition Layout

Defined in `esp32_marauder_heltec/partitions.csv` (automatically picked up by `arduino-cli` / ESP32 core 2.0.9):

| Name | Type | SubType | Offset | Size | Purpose |
|---|---|---|---:|---:|---|
| `nvs` | data | nvs | `0x9000` | 20 KB | Radio config, Reticulum identity key, macros, BT timer, stealth/sentry, portal defaults |
| `otadata` | data | ota | `0xe000` | 8 KB | OTA slot metadata |
| `app0` | app | ota_0 | `0x10000` | **4 MB** | Main firmware (Marauder + microReticulum + BLE + Wi-Fi Bridge + TWAI CAN + OLED UI) |
| `app1` | app | ota_1 | `0x410000` | **4 MB** | Secondary OTA slot |
| `spiffs` | data | spiffs | `0x810000` | **7.875 MB** | LittleFS (`/portals/`, `/oui_db.csv`, `/protected_macs.txt`, `/watchlist.txt`, captures, RNS stores) |
| `coredump` | data | coredump | `0xFF0000` | 64 KB | Crash diagnostics |

---

## BLE GATT, Temporary SoftAP Bridge & `fh` Control Protocol

Advertising name: **`FIELDHUB`** (MTU 247). During `> 60 s` or untimed BT scans, the same newline-delimited CLI & `@FH:` JSON protocol fails over automatically to TCP `192.168.4.1:7337` on temporary WPA2 SoftAP `FIELDHUB-BT-XXXX`.

| Characteristic | UUID | Properties | Purpose |
|---|---|---|---|
| Service | `7f1d0001-5b7a-4c2e-9a3e-2f6c1d8a4b10` | Primary | FIELDHUB BLE service |
| `CMD` | `7f1d0002-5b7a-4c2e-9a3e-2f6c1d8a4b10` | Write / Write NR | Newline-terminated Marauder CLI or `fh` / `@fh` control commands |
| `CTRL` | `7f1d0003-5b7a-4c2e-9a3e-2f6c1d8a4b10` | Notify | Structured JSON lines (`@FH:STATUS:`, `@FH:NET:`, `@FH:UI:`, `@FH:PORTALS:`, `@FH:TARGETS:`, `@FH:SCAN_RESULTS:`, `@FH:FOXHUNT:`, `@FH:CAN:`, `@FH:WATCHLIST:`, `@FH:OUI:`, `@FH:FILES:`, `@FH:MACROS:`, `@FH:DL_META:`, `@FH:DL_DONE:`, `@FH:EVENT:`, `@FH:ACK:`, `@FH:ERR:`) |
| `CONSOLE` | `7f1d0004-5b7a-4c2e-9a3e-2f6c1d8a4b10` | Notify | Live Marauder terminal output (mirrored to USB-C CDC & SoftAP TCP bridge) |
| `DATA` | `7f1d0005-5b7a-4c2e-9a3e-2f6c1d8a4b10` | Notify | Binary file download chunks: `[uint32_t offset LE][<=200 bytes payload]` |

Supported control commands (usable over BLE `CMD`, SoftAP TCP `7337`, or USB-C Serial):

- `fh status` — emit full telemetry JSON (`fw`, battery, GPS, heap, PSRAM, LittleFS, active scan, dynamic `counts`, `chHist`, BT countdown / `wifiBridge`, `stealth`, `canActive`, `watchCount`, `sentryOn`, `focus`, RNS summary)
- `fh results` / `fh focus <ap|sta|ble|ip|clear> [id]` — emit post-scan last-10 paged JSON across AP/STA/BLE/IP and lock single-target focus
- `fh can start <125|250|500|1000> [listen|obd]` / `fh can obd [kbps]` / `fh can stop` / `fh can filter <hex|clear>` / `fh can pinout` / `fh can status` — ESP32-S3 TWAI CAN Bus control (`GPIO 4` TX / `GPIO 6` RX)
- `fh watch <mac|oui|ssid> <0|1> [label]` / `fh watchlist` / `fh sentry <0|1> [peer32hex|clear]` — LittleFS target watchlist & 915 MHz LoRa Sentry alert forwarding
- `fh stealth <0|1>` — toggle OLED Stealth Mode (blanks display after 3 s idle; wakes on PRG press or toast)
- `fh net` / `fh announce` / `fh send <32-hex> <text>` / `fh radio <0|1> <freq> <bw> <sf> <cr> <pwr> [udp:0|1]` — Reticulum 915 MHz LoRa control
- `fh ui sync` / `fh ui nav <catId> [subIdx]` / `fh ui step <-1|1>` / `fh ui select` / `fh ui back` / `fh ui toast <text>` / `fh ui wd <0|1>` — bidirectional Heltec OLED <-> Android carousel sync (`wardriver`, `wifi`, `bluetooth`, `portals`, `lora`, `macs`, `macros`, `canbus`, `system`)
- `fh portals` / `fh portal_sel <file.html>` / `fh portal_ap <ssid>` / `fh portal_start [ssid]` / `fh portal_stop` / `fh portal_rm <file.html>` — conflict-free `/portals/` HTML manager & SoftAP control
- `fh targets` / `fh oui <mac>` / `fh oui_add <macOrOui>|<vendor>|<model>|<cat>` / `fh protect <mac> <0|1> [label]` — OUI vendor/model lookup, custom model persistence (`/oui_db.csv`), and Protected IoT Sensor Guardrail (`/protected_macs.txt`)
- `fh put_begin <path>` / `fh put_data <base64>` / `fh put_end` / `fh put_abort` — chunked BLE upload restricted safely to `/portals/*.html`, `/oui_db.csv`, and `/protected_macs.txt`
- `fh files` / `fh dl <path>` / `fh dl_cancel` / `fh rm <path>` — browse, CRC32-stream, cancel, or delete LittleFS capture files
- `fh macros` / `fh macro_set <0-5> <name>|<cmds with \n>` / `fh macro_run <0-5>` — manage and execute NVS macros
- `fh bt_timer <0-3600>` — set default BT scan timer (`1–60 s` = live countdown; `0` or `> 60 s` = Temporary Heltec SoftAP Wi-Fi Bridge; default `60 s`)
- `fh wifi_join <ssid>|<pass>` / `fh wifi_off` — optional Wi-Fi STA connection for Reticulum UDP
- `fh stop` — abort macros/downloads/uploads, stop CAN/SoftAP Bridge/Recon/CSI/Portal/scans, and resume phone BLE

---

## Building the Heltec Firmware

### Prerequisites

1. `arduino-cli` with ESP32 core **`esp32:esp32@2.0.9`**.
2. Global Arduino libraries installed (e.g. `arduino-cli lib install`):
   - `U8g2` (`2.36.x`)
   - `RadioLib@7.1.2`
   - `MsgPack@0.4.2`
   - `ArxContainer`, `ArxTypeTraits`, `DebugLog`
   - `attermann/Crypto` (`https://github.com/attermann/Crypto.git`)
3. Project-bundled libraries (already in this repo):
   - `esp32_marauder_heltec/libraries/` (ArduinoJson `7.4.2`, NimBLE-Arduino `2.3.2`, AsyncTCP, ESPAsyncWebServer, MicroNMEA, LinkedList, etc.)
   - `../heltec/libraries/` (patched `microReticulum` with `CBC.cpp` `clean()` fix and `microStore`)

### Compile & Merge Binary

**Windows (PowerShell):**
```powershell
.\heltec-ble\build_firmware.ps1
```

**Linux / macOS:**
```bash
./heltec-ble/build_firmware.sh
```

Both scripts produce a single flashable 16 MB merged image at:
`heltec-ble/build/FIELDHUB_Heltec_merged_0x0.bin`

### Flash to Heltec V4.3 R2

```bash
esptool --chip esp32s3 --baud 921600 write_flash 0x0 heltec-ble/build/FIELDHUB_Heltec_merged_0x0.bin
```

---

## Building the Android Companion App (`heltec-ble/android/`)

<p align="center">
  <img src="../assets/banner-android-app.jpg" alt="FIELDHUB Marauder Android Application Banner" width="100%" />
</p>

`heltec-ble/android/` is a standard **Android Studio Gradle project** (`minSdk 31`, `targetSdk 35`, Java 17, Material Components).

- **Android Studio (Windows/macOS/Linux):** Open `heltec-ble/android/` directly, let Gradle sync, and click **Run** (or **Build > Build APK(s)**).
- **Command Line:**
  ```powershell
  cd heltec-ble\android
  .\gradlew.bat assembleRelease
  ```
  (On Linux/macOS: `./gradlew assembleRelease`.)
  The signed release APK is written to `app/build/outputs/apk/release/app-release.apk`.

### App Tabs & Live OLED Mirror

- **Live OLED Mirror Strip (top of screen)**: Always mirrors the Heltec's active icon + label with matching right-to-left slide animations and `<` / `OK` / `>` / `↩` remote controls. Navigating with the Heltec PRG button automatically switches the Android tab/category to match.
1. **Console**: Animated right-to-left icon+word Category Carousel (**`WarDriver`**, **`WiFi`**, **`Bluetooth`**, **`Portals`**, **`MACs`**, **`Macros`**, **`CAN Bus`**) — `Results (N)` last-10 paged target picker, searchable CLI **`Help`** browser, **Field Profiles**, 2.4 GHz 13-channel congestion chart, Haptic Geiger Foxhunt bar, BT `≤ 60 s` countdown vs `> 60 s`/untimed SoftAP Wi-Fi bridge launcher, CAN Bus wiring card + bitrate/OBD-II/paged CAN IDs, `/portals/` HTML uploader, OUI/Model lookup + Watch/Protect toggles, target-filtered monospace console, and raw CLI input.
2. **Map**: Interactive **Wardrive Map Overlay** — load recorded WiGLE CSVs or drop/pick phone CSVs, OUI category filter chips (`IoT`, `UAS`, `Camera`, `Router`, `Other`), OpenStreetMap/Leaflet online with automatic zero-network **Offline Canvas Radar** fallback, live Phone GPS position dot, and one-tap **Export KML / GPX** to `Downloads/FIELDHUB/`.
3. **LoRa RNS**: Reticulum node status & copyable hash, Announce (flashes toast on Heltec OLED), tap-to-select peer list, encrypted messaging with receipts, **Off-Grid LoRa Sentry** toggle & alert peer, **Watchlist** manager, and 915 MHz US band SX1262 + KCT8103L radio settings.
4. **Captures**: Phone-local storage primary — lists all locally logged WiGLE 1.4 wardrive `.csv` files (with direct **Map** button), timestamped network scan `.log` files, pulled `.pcap` captures, exported `.kml`/`.gpx`/`.zip` files, and `candump` CAN logs, plus one-tap **Share Session ZIP**.
5. **System / GPS**: Phone GPS primary (1 Hz `LocationManager` + `GnssStatus` + location foreground service), **Stealth OLED** toggle, **Field Profiles**, live v2.0.0 scanner/CAN/BT Bridge/Sentry/Low-Battery watchdog status, Heltec hardware telemetry, and optional Wi-Fi STA join/off for Reticulum UDP.

---

## Hardware Bring-Up Checklist

1. **Flash & Boot**: Flash `FIELDHUB_Heltec_merged_0x0.bin` at `0x0`. Confirm the **`2FA -> Automation -> AUTOMATION`** OLED boot animation plays, settles into the Live Status screen after 3 s, and USB-C CDC prints boot diagnostics at `115200` baud.
2. **BLE Link & Bidirectional Sync**: Install `FIELDHUB-v2.0.0-beta.1-android.apk`, grant Nearby Devices + Fine Location, and confirm `BLE OK` turns green. Tap the Heltec **PRG** button to browse all 9 categories (`WarDriver` through `CAN Bus` and `System`), confirm the Android **Live OLED Mirror Strip** slides in lockstep, and verify OLED auto-returns to Status after 3 s idle.
3. **Post-Scan Results & Target Focus**: Run `scanall`, press `STOP`, tap **`Results (N)`** to page 5 targets at a time, tap **`Focus`** on a single AP/MAC, and confirm console output filters to that target; tap **`Help`** to browse CLI syntax.
4. **BT Countdown vs. SoftAP Wi-Fi Bridge**: Run a timed BT scan `≤ 60 s` (e.g. `sniffbt -t flock --dur 30`) and verify live countdown (`BT 30s -> 0s`) and BLE auto-resume. Run an untimed (`--dur 0`) or `> 60 s` BT scan and confirm the Heltec spins up `FIELDHUB-BT-XXXX` (`192.168.4.1:7337`), Android connects (`WiFi BT`), and pressing `STOP` tears down the SoftAP and restores BLE.
5. **Wardrive Map Overlay & KML/GPX Export**: Record a Phone-GPS Wardrive `.csv` (or tap **Drop/Pick CSV** in the **Map** tab), inspect category-colored pins and live Phone GPS dot, and tap **Export KML** / **Export GPX** to verify exports in `Downloads/FIELDHUB/`.
6. **CAN Bus (`Pin 4` & `Pin 6`)**: Open **`CAN Bus`** on Heltec OLED or Android to verify **`CANH -> XCVR -> Pin 4`** and **`CANL -> XCVR -> Pin 6`**. Wire a 3.3 V transceiver (`SN65HVD230` or `TJA1051T/3`) to Header J3 Pins 4/6 and test **Sniff 500k** (`TWAI_MODE_LISTEN_ONLY`) against your bench CANable 2.0 or vehicle OBD-II port.
7. **915 MHz LoRa & Sentry**: **Attach a 915 MHz antenna first** before enabling LoRa in **LoRa RNS**, configure a Sentry peer hash, and verify `@status` remote telemetry replies.
