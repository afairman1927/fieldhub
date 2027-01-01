<p align="center">
  <img src="../assets/banner-fieldhub-marauder.jpg" alt="FIELDHUB Marauder FHM v0.4.0 Banner" width="100%" />
</p>

# FIELDHUB Marauder (FHM v3.0.1) — Heltec WiFi LoRa 32 V4.3 R2 + Android BLE Companion

A **single-board, headless custom ESP32 Marauder build** for the **Heltec WiFi LoRa 32 V4.3 R2** (`ESP32-S3R2`, 16 MB flash, 2 MB QSPI PSRAM, SX1262 + KCT8103L FEM) with a **worldwide stationary + patrol-car Flock/ALPR/LPRD proximity alarm**, **46,500+ offline IEEE OUI MAC lookup**, **custom `2FA -> AUTOMATION` OLED boot animation**, **random 4-digit boot Pairing Lock PIN**, **zero-disconnect concurrent NimBLE Peripheral + Observer BLE scanning**, **3-second auto-return Live Status Display**, **9-category animated OLED carousel** (including dormant-until-started **CAN Bus**), **bidirectional OLED <-> Android sync**, **Watchlist + 915 MHz LoRa Sentry**, **conflict-free `/portals/` manager**, **Interactive Wardrive Map Overlay (KML/GPX export)**, and an **Android Studio (Gradle)** companion app.

> **Use only on networks, vehicles, spectrum, and devices you own or have explicit permission to assess.**
>
> **RF Hardware Safety:** Always attach a 915 MHz LoRa antenna before enabling the LoRa radio. The radio ships **OFF by default** in NVS, and SX1262 drive power is capped at `+10 dBm` because the KCT8103L front-end PA adds gain on top.
>
> **CAN Bus Electrical Safety:** Always wire automotive or bench CANH/CANL lines through a **3.3 V CAN transceiver** (`SN65HVD230` / `TJA1051T/3`) to Header J3 `GPIO 4` (`TX`) and `GPIO 6` (`RX`). The TWAI driver remains completely dormant/uninstalled at boot until manually started.

---

## Features

> **Full CLI & Tool Syntax Manual:** See [MARAUDER_MANUAL.md](MARAUDER_MANUAL.md) for complete command definitions, flags, Flock/LPRD alarm commands, CAN Bus syntax, and `fh` control commands.

- **Worldwide Stationary & Vehicle-Mounted FLOCK / ALPR / LPRD Proximity Alarm (`fh_flock_alarm.cpp` + `FlockAlarmController.java`)**:
  - Passive always-on BLE + Wi-Fi detection across **all** scan modes covering Flock Safety (Falcon, Sparrow, Condor, Raven, Wing/Mobile, Penguin Battery), Axon Fleet/Signal/BodyWorn, Motorola/Vigilant/WatchGuard, Genetec AutoVu, Leonardo/ELSAG, Rekor/Neology/PIPS, Jenoptik/Kapsch/Vitronic/PoliScan/Gatso/Tattile/Survision/AeroRanger/Redflex/Acusensus, and global ALPR/ANPR/LPRD signatures.
  - Strobes Heltec white LED (`GPIO 35`, ~9 Hz), takes over the OLED with a flashing/inverting **`!! FLOCK !!` / `!! CAR LPR !!`** display (wakes even from Stealth Mode), and triggers Android's persistent flashing banner + **repeating radar audio ping + intense haptics** — auto-clearing 10 s after the target leaves range (`fh flock_hold <5-60>`).
  - One-tap **`MUTE LED+SFX`** (or Heltec **PRG** tap / `fh flock_mute 1`) silences the flashing LED and phone radar/haptics **without stopping the OLED alert**. Includes **`fh flock_test`** for 10 s desk verification.
- **Full Offline 46,500+ IEEE OUI Database (`LocalOuiDatabase.java` + `oui_db.cpp`)**:
  - Android bundles **46,521 official IEEE MA-L/MA-M/MA-S/IAB entries** (`assets/oui_ieee.tsv.gz`) for instant offline MAC lookups merged with Heltec `/oui_db.csv` and Protected IoT status, plus an expanded Heltec flash OUI table.
- **Concurrent NimBLE Peripheral + Observer BLE Scanning (`WiFiScan.cpp` + `fieldhub_heltec_ui.cpp`)**:
  - Runs the `FIELDHUB` Android GATT server (`PERIPHERAL`) and Marauder's `NimBLEScan` (`OBSERVER`) **simultaneously** (`8 KB` NimBLE host stack, `interval 80 ms / window 35 ms`, continuous zero-blind-gap scanning, fixed AirTag/Flipper stability, clean headless newlines, and quiet battery telemetry) — zero BLE disconnects, zero SoftAP Wi-Fi overhead, and dual-radio BLE + Wi-Fi Flock & RemoteID.
- **Random 4-Digit OLED Pairing Lock PIN (`fieldhub_heltec_ui.cpp` + `fh_oled_carousel.cpp`)**:
  - Generates a fresh hardware-TRNG 4-digit PIN (`0000`–`9999`) + boot ID on every power-up and sits idle on a framed **`PAIRING LOCK`** OLED screen until the Android app authenticates via `fh auth <PIN>` (4-try brute-force lockout for 10 s; wireless commands & PRG navigation locked until verified; wired USB-C CDC remains unlocked for local recovery).
- **Custom 5-Phase OLED Boot Animation & 3 s Auto-Return Status Screen (`fh_oled_carousel.cpp` + `oled_icons.h`)**:
  - Plays the `2FA -> Automation -> AUTOMATION` (`u8g2_font_profont22_tr`) animation on boot, then renders the 9-category 24×24 XBM icon carousel (**`WarDriver`**, **`WiFi`**, **`Bluetooth`**, **`Portals`**, **`LoRa RNS`**, **`MAC Lookup`**, **`Macros`**, **`CAN Bus`**, **`System`**) with smooth 180 ms right-to-left transitions.
  - Automatically returns to the **Live Status Display** 3 seconds after menu activity, rendering dynamic counters per active scanner (Wi-Fi AP/STA/Beacon/Probe/Auth/Mgmt/Data, BT/Flock/AirTag/RemoteID/Live BLE, LAN IPs, CAN unique IDs/FPS, Foxhunt bar, or Idle summary).
  - **MAJOR `4/4` Auth Packet Alert**: Full-screen pulsing/inverting `4/4 AUTH CAPTURED!` alert + white LED strobe + Android high-priority dialog & haptic vibration, then auto-returns to Status.
  - **Stealth OLED Mode (`fh stealth <0|1>`) & Low-Battery Safe Flush**: Blanks SSD1306 after 3 s idle when Stealth is ON (never while Pairing Lock PIN is shown); automatically flushes buffers and stops active scans if battery stays below 15% (`3.45 V`) for 10 s.
- **Zero-Drop BLE JSON Framing & Persistent `.json` Scan Snapshots (`cli_io.h`, `LocalCaptureLogger.java`)**:
  - Atomic `16 KB` `ctrlBuf` with NimBLE `notify()` return-value retry flow control and staggered post-unlock Android sync.
  - Post-scan `@FH:SCAN_RESULTS:` snapshots automatically save as pretty-printed `scan_results_YYYYMMDD_HHmmss.json` files on phone storage + `Downloads/FIELDHUB/` with a one-tap **`Inspect`** button in **Captures** to page 5 targets at a time anytime.
- **Dedicated `CAN Bus` Category (`fh_canbus.cpp`, ESP32-S3 TWAI on `GPIO 4` & `GPIO 6`)**:
  - Header J3 **`GPIO 4` (`TX`)** and **`GPIO 6` (`RX`)** — GNSS `GPIO 38`/`39` untouched; completely dormant/uninstalled at boot until manually started.
  - Dedicated OLED pinout card (`CANH -> XCVR -> Pin 4`, `CANL -> XCVR -> Pin 6`), selectable `125/250/500/1000 kbps`, safe `TWAI_MODE_LISTEN_ONLY`, read-only SAE J1979 Mode 01 OBD-II PIDs, last-10 unique CAN IDs (5/page) with single-ID filtering, and phone-local `candump` log capture.
- **Haptic Geiger Foxhunt, Watchlist (`/watchlist.txt`), Off-Grid 915 MHz LoRa Sentry & `[RNS]` Serial Diagnostics (`fh_watchlist.cpp`, `net.cpp`)**:
  - Live `@FH:FOXHUNT:` 4 Hz RSSI stream drives both the OLED signal bar and Android variable-cadence haptic pulses.
  - Watchlist entries trigger instant alerts; enabling **LoRa Sentry** relays rate-limited alerts over 915 MHz Reticulum to a configured peer hash and auto-replies to inbound `@status` telemetry queries; `[RNS]` boot logs print SX1262 status and 32-hex node hash directly on USB-C Serial.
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
| `app0` | app | ota_0 | `0x10000` | **4 MB** | Main firmware (Marauder + microReticulum + Concurrent NimBLE + TWAI CAN + OLED UI) |
| `app1` | app | ota_1 | `0x410000` | **4 MB** | Secondary OTA slot |
| `spiffs` | data | spiffs | `0x810000` | **7.875 MB** | LittleFS (`/portals/`, `/oui_db.csv`, `/protected_macs.txt`, `/watchlist.txt`, captures, RNS stores) |
| `coredump` | data | coredump | `0xFF0000` | 64 KB | Crash diagnostics |

---

## BLE GATT & `fh` Control Protocol

Advertising name: **`FIELDHUB`** (MTU 247). Every new wireless BLE connection must authenticate with the random 4-digit OLED PIN (`fh auth <PIN>` -> `@FH:AUTH_OK:`). Because NimBLE runs `PERIPHERAL` and `OBSERVER` concurrently, BLE stays connected live throughout all Bluetooth scans.

| Characteristic | UUID | Properties | Purpose |
|---|---|---|---|
| Service | `7f1d0001-5b7a-4c2e-9a3e-2f6c1d8a4b10` | Primary | FIELDHUB BLE service |
| `CMD` | `7f1d0002-5b7a-4c2e-9a3e-2f6c1d8a4b10` | Write / Write NR | Newline-terminated Marauder CLI or `fh` / `@fh` control commands |
| `CTRL` | `7f1d0003-5b7a-4c2e-9a3e-2f6c1d8a4b10` | Notify | Structured JSON lines (`@FH:AUTH_REQ:`, `@FH:AUTH_OK:`, `@FH:AUTH_ERR:`, `@FH:STATUS:`, `@FH:NET:`, `@FH:UI:`, `@FH:PORTALS:`, `@FH:TARGETS:`, `@FH:SCAN_RESULTS:`, `@FH:FOXHUNT:`, `@FH:CAN:`, `@FH:WATCHLIST:`, `@FH:OUI:`, `@FH:FILES:`, `@FH:MACROS:`, `@FH:DL_META:`, `@FH:DL_DONE:`, `@FH:EVENT:`, `@FH:ACK:`, `@FH:ERR:`) |
| `CONSOLE` | `7f1d0004-5b7a-4c2e-9a3e-2f6c1d8a4b10` | Notify | Live Marauder terminal output (mirrored to USB-C CDC) |
| `DATA` | `7f1d0005-5b7a-4c2e-9a3e-2f6c1d8a4b10` | Notify | Binary file download chunks: `[uint32_t offset LE][<=200 bytes payload]` |

Supported control commands (usable over BLE `CMD` or USB-C Serial):

- `fh auth <4-digit-PIN>` — authenticate wireless BLE session against the random 4-digit PIN displayed on the Heltec OLED (`@FH:AUTH_OK:` / `@FH:AUTH_ERR:`; 4-try lockout for 10 s)
- `fh status` — emit full telemetry JSON (`fw`, battery, GPS, heap, PSRAM, LittleFS, active scan, dynamic `counts`, `chHist`, BT auto-stop timer, `stealth`, `canActive`, `watchCount`, `sentryOn`, `focus`, RNS summary)
- `fh results` / `fh focus <ap|sta|ble|ip|clear> [id]` — emit post-scan last-10 paged JSON across AP/STA/BLE/IP (auto-saved to `.json` on Android) and lock single-target focus
- `fh can start <125|250|500|1000> [listen|obd]` / `fh can obd [kbps]` / `fh can stop` / `fh can filter <hex|clear>` / `fh can pinout` / `fh can status` — ESP32-S3 TWAI CAN Bus control (`GPIO 4` TX / `GPIO 6` RX; dormant until started)
- `fh watch <mac|oui|ssid> <0|1> [label]` / `fh watchlist` / `fh sentry <0|1> [peer32hex|clear]` — LittleFS target watchlist & 915 MHz LoRa Sentry alert forwarding
- `fh stealth <0|1>` — toggle OLED Stealth Mode (blanks display after 3 s idle once unlocked; wakes on PRG press or toast)
- `fh net` / `fh announce` / `fh send <32-hex> <text>` / `fh radio <0|1> <freq> <bw> <sf> <cr> <pwr> [udp:0|1]` — Reticulum 915 MHz LoRa control
- `fh ui sync` / `fh ui nav <catId> [subIdx]` / `fh ui step <-1|1>` / `fh ui select` / `fh ui back` / `fh ui toast <text>` / `fh ui wd <0|1>` — bidirectional Heltec OLED <-> Android carousel sync (`wardriver`, `wifi`, `bluetooth`, `portals`, `lora`, `macs`, `macros`, `canbus`, `system`)
- `fh portals` / `fh portal_sel <file.html>` / `fh portal_ap <ssid>` / `fh portal_start [ssid]` / `fh portal_stop` / `fh portal_rm <file.html>` — conflict-free `/portals/` HTML manager & SoftAP control
- `fh targets` / `fh oui <mac>` / `fh oui_add <macOrOui>|<vendor>|<model>|<cat>` / `fh protect <mac> <0|1> [label]` — OUI vendor/model lookup, custom model persistence (`/oui_db.csv`), and Protected IoT Sensor Guardrail (`/protected_macs.txt`)
- `fh put_begin <path>` / `fh put_data <base64>` / `fh put_end` / `fh put_abort` — chunked BLE upload restricted safely to `/portals/*.html`, `/oui_db.csv`, and `/protected_macs.txt`
- `fh files` / `fh dl <path>` / `fh dl_cancel` / `fh rm <path>` — browse, CRC32-stream, cancel, or delete LittleFS capture files
- `fh macros` / `fh macro_set <0-5> <name>|<cmds with \n>` / `fh macro_run <0-5>` — manage and execute NVS macros
- `fh bt_timer <0-3600>` — set default BT scan auto-stop timer (`0` [default] = untimed live BLE until `STOP`; `> 0` = auto-stop after N seconds while staying live over BLE)
- `fh wifi_join <ssid>|<pass>` / `fh wifi_off` — optional Wi-Fi STA connection for Reticulum UDP
- `fh stop` — abort macros/downloads/uploads, stop CAN/Recon/CSI/Portal/scans, and stop BLE scanner while keeping Android GATT link live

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
1. **Console**: Animated right-to-left icon+word Category Carousel (**`WarDriver`**, **`WiFi`**, **`Bluetooth`**, **`Portals`**, **`MACs`**, **`Macros`**, **`CAN Bus`**) — `Results (N)` last-10 paged target picker, searchable CLI **`Help`** browser, **Field Profiles**, 2.4 GHz 13-channel congestion chart, Haptic Geiger Foxhunt bar, concurrent live NimBLE Bluetooth deck with optional auto-stop timer, CAN Bus wiring card + bitrate/OBD-II/paged CAN IDs, `/portals/` HTML uploader, OUI/Model lookup + Watch/Protect toggles, target-filtered monospace console, and raw CLI input.
2. **Map**: Interactive **Wardrive Map Overlay** — load recorded WiGLE CSVs or drop/pick phone CSVs, OUI category filter chips (`IoT`, `UAS`, `Camera`, `Router`, `Other`), OpenStreetMap/Leaflet online with automatic zero-network **Offline Canvas Radar** fallback, live Phone GPS position dot, and one-tap **Export KML / GPX** to `Downloads/FIELDHUB/`.
3. **LoRa RNS**: Reticulum node status & copyable hash, Announce (flashes toast on Heltec OLED), tap-to-select peer list, encrypted messaging with receipts, **Off-Grid LoRa Sentry** toggle & alert peer, **Watchlist** manager, and 915 MHz US band SX1262 + KCT8103L radio settings.
4. **Captures**: Phone-local storage primary — lists all locally logged WiGLE 1.4 wardrive `.csv` files (with direct **Map** button), timestamped network scan `.log` & `scan_results_*.json` files (with 5-per-page **Inspect** viewer), pulled `.pcap` captures, exported `.kml`/`.gpx`/`.zip` files, and `candump` CAN logs, plus one-tap **Share Session ZIP**.
5. **System / GPS**: Phone GPS primary (1 Hz `LocationManager` + `GnssStatus` + location foreground service), **Stealth OLED** toggle, **Field Profiles**, live `v3.0.1` scanner/CAN/Concurrent BLE/Flock Alarm/Sentry/Low-Battery watchdog status, Heltec hardware telemetry, and optional Wi-Fi STA join/off for Reticulum UDP.

---

## Hardware Bring-Up Checklist

1. **Flash & Boot**: Flash `FIELDHUB_Heltec_merged_0x0.bin` at `0x0`. Confirm the **`2FA -> Automation -> AUTOMATION`** OLED boot animation plays, locks on the random **4-digit OLED Pairing PIN** screen (`PAIRING LOCK / PIN: XXXX`), and USB-C CDC prints boot diagnostics at `115200` baud.
2. **PIN Unlock, BLE Link & Bidirectional Sync**: Install `FIELDHUB-v3.0.1-android.apk`, grant Nearby Devices + Fine Location, enter the 4-digit OLED PIN when prompted, and confirm `BLE OK` turns green with zero JSON parse errors.
3. **Flock / ALPR / LPRD Alarm Bench Test & Mute**: Tap **`Test Flock Alarm`** in **Bluetooth** (or run `fh flock_test`). Confirm Heltec's white LED strobes (~9 Hz), OLED flashes **`!! FLOCK !!` / `!! CAR LPR !!`**, and Android flashes the red proximity banner with repeating radar SFX + haptics. Tap **`MUTE LED+SFX`** (or short-tap Heltec **PRG**) and verify the strobing LED and phone sound/haptics stop **while the OLED keeps flashing** until the 10 s auto-clear restores normal display.
4. **Offline 46.5k IEEE MAC Lookup & AirTag/BLE Scans**: Open **MACs** and look up any MAC/OUI (confirm instant vendor resolution from 46,521+ IEEE entries + `[OUI]` console line). Run `sniffbt -t airtag`, `sniffbt -t flock`, and `recon ble` — confirm clean one-line-per-device output, zero disconnects, and saved `scan_results_*.json`.
5. **Wardrive Map Overlay & KML/GPX Export**: Record a Phone-GPS Wardrive `.csv` (or tap **Drop/Pick CSV** in the **Map** tab), inspect category-colored pins and live Phone GPS dot, and tap **Export KML** / **Export GPX** to verify exports in `Downloads/FIELDHUB/`.
6. **CAN Bus (`Pin 4` & `Pin 6`)**: Open **`CAN Bus`** on Heltec OLED or Android to verify **`CANH -> XCVR -> Pin 4`** and **`CANL -> XCVR -> Pin 6`** (remains dormant at boot until manually started). Wire a 3.3 V transceiver (`SN65HVD230` or `TJA1051T/3`) to Header J3 Pins 4/6 and test **Sniff 500k** (`TWAI_MODE_LISTEN_ONLY`) against your bench CANable 2.0 or vehicle OBD-II port.
7. **915 MHz LoRa & Sentry**: **Attach a 915 MHz antenna first** before enabling LoRa in **LoRa RNS**, check `[RNS]` serial diagnostics if needed, configure a Sentry peer hash, and verify `@status` remote telemetry replies.
