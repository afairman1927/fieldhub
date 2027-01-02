<p align="center">
  <img src="../assets/banner-fieldhub-marauder.jpg" alt="FIELDHUB Marauder FHM v0.4.0 Banner" width="100%" />
</p>

# FIELDHUB Marauder (FHM v3.1.2) — Heltec WiFi LoRa 32 V4.3 R2 + Android BLE Companion

A **single-board, headless custom ESP32 Marauder build** for the **Heltec WiFi LoRa 32 V4.3 R2** (`ESP32-S3R2`, 16 MB flash, 2 MB QSPI PSRAM, SX1262 + KCT8103L FEM) with an **OLED turquoise-cyan Matrix `ProFont` Android companion app**, **Non-Root Android Cell Guard (background IMSI-catcher anomaly monitor with notifications)**, **Flipper-Zero-style interactive Heltec V4.3 R2 board + live OLED widget**, **fixed `2FA -> AUTOMATION` simultaneous-wipe OLED boot animation**, **Multi-Session Regional Wardrive Atlas**, **built-in `.pcap` Packet Viewer & Hex Inspector**, **Full Live `CANBus` Monitor & OBD-II Analyzer**, **worldwide stationary + patrol-car Flock/ALPR/LPRD proximity alarm**, **46,521-entry offline IEEE OUI MAC lookup**, **random 4-digit boot Pairing Lock PIN**, **zero-disconnect concurrent NimBLE Peripheral + Observer BLE scanning**, **3-second auto-return Live Status Display**, **9-category animated OLED carousel**, **Watchlist + 915 MHz LoRa Sentry**, and **conflict-free `/portals/` manager**.

> **Use only on networks, vehicles, spectrum, and devices you own or have explicit permission to assess.**
>
> **RF Hardware Safety:** Always attach a 915 MHz LoRa antenna before enabling the LoRa radio. The radio ships **OFF by default** in NVS, and SX1262 drive power is capped at `+10 dBm` because the KCT8103L front-end PA adds gain on top.
>
> **CANBus Electrical Safety:** Always wire automotive or bench CANH/CANL lines through a **3.3 V CAN transceiver** (`SN65HVD230` / `TJA1051T/3`) to Header J3 `GPIO 4` (`TX`) and `GPIO 6` (`RX`). The TWAI driver remains completely dormant/uninstalled at boot until manually started.

---

## Features

> **Full CLI & Tool Syntax Manual:** See [MARAUDER_MANUAL.md](MARAUDER_MANUAL.md) for complete command definitions, flags, Flock/LPRD alarm commands, `CANBus` syntax, and `fh` control commands.

- **Non-Root Android Cell Guard (`CellSentinelEngine.java` + `CellSentinelDialog.java` + `WardriveForegroundService.java`)**:
  - Runs passively on Android 12–15 (`TelephonyManager`) with **zero extra hardware and zero root**, staying alive in the background / screen-off via a foreground service with ongoing status and `IMPORTANCE_HIGH` heads-up alert notifications (`Inspect` / `Mute` / `Stop`).
  - Evaluates 7 transparent heuristic checks (`2G Downgrade`, `3G Downgrade`, `Zero-Neighbor Strong Tower`, `Stationary TAC/LAC Jump`, `MCC/MNC Mismatch / Test MCC`, `Unseen Close-Range / TA=0 Tower`, and `Rapid Cell Flip-Flop`) against a persistent local baseline + **Trust Tower** whitelist + optional offline **OpenCelliD / BeaconDB CSV** import.
  - Logs GPS-tagged `cell_sentinel_*.csv` files to `Downloads/FIELDHUB/`, plots `Cell` & `CellAlert` pins on the **Map** tab (KML/GPX/CSV exportable), provides 1-tap **Android 2G Settings** & **Battery Unrestricted** shortcuts, and optionally relays critical toast warnings to the Heltec OLED when BLE is linked.
- **OLED Turquoise-Cyan Matrix UI + Authentic Heltec `ProFont` + Flipper-Style Heltec Board Widget (`HeltecBoardView.java` + `OledFonts.java`)**:
  - Uses glowing SSD1306 **turquoise-cyan (`#00E5FF` / `#18FFFF`) on pure black (`#000000`)** paired with the exact MIT-licensed **`ProFont`** typeface (`res/font/profont.ttf`) and a custom OLED cyan logo/launcher icon.
  - Interactive dark-PCB Heltec V4.3 R2 widget renders the 915 MHz SMA stub, USB-C bezel, gold GPIO header rails (highlighting J3 `Pin 4`/`Pin 6` when `CANBus` is active), live/strobing LED, swipeable turquoise-cyan 128×64 OLED screen with icon-above-word carousel, tactile `PRG` & `↩` controls, and a **`SLIM` / `BOARD`** toggle synced bidirectionally with the physical board and expanded APK decks.
- **Fixed `2FA -> AUTOMATION` Simultaneous-Wipe OLED Boot Animation & 3 s Auto-Return Status Screen (`fh_oled_carousel.cpp` + `oled_icons.h`)**:
  - Rewrote collision physics in `playBootAnimation()` so `'2'` and `'F'` knock cleanly off the left edge with zero character overlap or glitches, followed by a crisp **12-frame simultaneous all-at-once alternating vertical wipe** from `Automation` to `AUTOMATION`.
  - Renders the 9-category 24×24 XBM icon carousel (**`WarDriver`**, **`WiFi`**, **`Bluetooth`**, **`Portals`**, **`LoRa RNS`**, **`MAC Lookup`**, **`Macros`**, **`CANBus`**, **`System`**) with smooth 180 ms right-to-left transitions, 3 s auto-return **Live Status Display**, **MAJOR `4/4` Auth Packet Alert**, **Stealth OLED Mode (`fh stealth <0|1>`)**, and Low-Battery Safe Flush (<15% / `3.45 V`).
- **Power-User APK Suites (`AtlasManager.java`, `PacketViewerDialog.java`, `CanBusMonitorDialog.java`)**:
  - **Multi-Session Regional Wardrive Atlas**: Merge unlimited local/external WiGLE CSVs into named persistent town/city/state Atlases (`files/atlases/*.json`) with MAC deduplication, strongest-RSSI coordinates, offline 46.5k IEEE vendor + `FLOCK` flagging, 4 free Leaflet layers (`OLED Cyan`, `Street OSM`, `Satellite`, `Offline Radar`), `L.canvas()` rendering, live search, and **KML / GPX / Merged WiGLE CSV** export.
  - **Built-In `.pcap` Packet Viewer & Hex Inspector**: Pure-Java `libpcap` + 802.11/RadioTap frame decoder (Beacons/SSID, Probes, Deauth reason codes, **EAPOL M1–M4 + PMKID**, Data), IEEE OUI vendor lookup, category filter chips, and tap-to-inspect **Hex + ASCII** dump.
  - **Full Live `CANBus` Monitor & OBD-II Analyzer**: Live scrolling arbitration-ID table with **SavvyCAN-style per-byte diff highlighting**, per-ID cycle period (`dtMs` / Hz), 5-gauge OBD-II dashboard (RPM, mph/km/h, Coolant °F/°C, Throttle %, Load %), bitrate selectors (`125k`/`250k`/`500k`/`1M`), single-ID filter, and one-tap **SocketCAN `candump` (.log) & SavvyCAN (.csv)** export.
- **Worldwide Stationary & Vehicle-Mounted FLOCK / ALPR / LPRD Proximity Alarm (`fh_flock_alarm.cpp` + `FlockAlarmController.java`)**:
  - Passive always-on BLE + Wi-Fi detection across **all** scan modes covering Flock Safety, Axon Fleet/Signal/BodyWorn, Motorola/Vigilant/WatchGuard, Genetec AutoVu, Leonardo/ELSAG, Rekor/Neology/PIPS, Jenoptik/Kapsch/Vitronic/PoliScan/Gatso/Tattile/Survision/AeroRanger/Redflex/Acusensus, and global ALPR/ANPR/LPRD signatures.
  - Strobes Heltec white LED (`GPIO 35`, ~9 Hz), takes over both the physical and virtual OLED with a flashing/inverting **`!! FLOCK !!` / `!! CAR LPR !!`** display, and triggers Android's persistent flashing banner + **repeating radar audio ping + intense haptics** — auto-clearing 10 s after the target leaves range (`fh flock_hold <5-60>`), with **`MUTE LED+SFX`** keeping the OLED active and **`fh flock_test`** for desk verification.
- **Full Offline 46,521-Entry IEEE OUI Database (`LocalOuiDatabase.java` + `oui_db.cpp`)**:
  - Instant offline MAC/OUI lookup merged with Heltec `/oui_db.csv` and `/protected_macs.txt` Protected IoT guardrail.
- **Concurrent NimBLE Peripheral + Observer BLE Scanning & Random 4-Digit OLED Pairing Lock (`WiFiScan.cpp` + `fieldhub_heltec_ui.cpp`)**:
  - Runs the `FIELDHUB` Android GATT server (`PERIPHERAL`) and Marauder's `NimBLEScan` (`OBSERVER`) **simultaneously** (`8 KB` NimBLE host stack, zero BLE disconnects, zero SoftAP overhead, dual-radio BLE + Wi-Fi Flock & RemoteID) protected by a random hardware-TRNG 4-digit OLED Pairing Lock PIN on every boot.
- **Dedicated `CANBus` Category (`fh_canbus.cpp`, ESP32-S3 TWAI on `GPIO 4` & `GPIO 6`)**:
  - Header J3 **`GPIO 4` (`TX`)** and **`GPIO 6` (`RX`)** — GNSS `GPIO 38`/`39` untouched; completely dormant/uninstalled at boot until manually started. Streams per-ID cycle timing `dt` and up to 16 recent arbitration IDs at `700 ms` cadence.
- **Zero-Drop BLE JSON Framing, Haptic Foxhunt, Watchlist + 915 MHz LoRa Sentry & Conflict-Free `/portals/`**:
  - Atomic `16 KB` `ctrlBuf`, auto-saved `scan_results_*.json` (**Inspect** 5/page), 4 Hz Foxhunt RSSI stream, `/watchlist.txt` + LoRa Sentry `@status` auto-replies, LittleFS `/portals/` HTML uploader, and `7.875 MB` internal flash storage.

---

## Heltec WiFi LoRa 32 V4.3 R2 Pinout

| Subsystem | Signal | ESP32-S3 GPIO | Notes |
|---|---|---:|---|
| **SX1262 LoRa** | NSS / SCK / MOSI / MISO | `8 / 9 / 10 / 11` | Dedicated SPI bus |
| **SX1262 LoRa** | RST / BUSY / DIO1 | `12 / 13 / 14` | DIO2 configured as RF switch (`PA_CPS`) |
| **KCT8103L FEM** | `VFEM_Ctrl` / `PA_CSD` / `PA_CTX` | `7 / 2 / 5` | `PA_CTX`: HIGH = TX PA, LOW = RX LNA |
| **OLED (SSD1306)** | SDA / SCL / RST / `Vext` | `17 / 18 / 21 / 36` | `Vext` active LOW |
| **CANBus (TWAI)** | `CAN_TX` (XCVR -> `CANH`) / `CAN_RX` (XCVR -> `CANL`) | **`4` / `6`** | Header J3 rail; requires 3.3 V transceiver (`SN65HVD230` / `TJA1051T/3`); CANable 2.0 / OBD-II ready |
| **GNSS (SH1.25-8P)** | `GNSS_TX` -> ESP32 RX (`GPS_TX`) | `39` | `Serial2` RX (9600 8N1) — untouched by CANBus |
| **GNSS (SH1.25-8P)** | `GNSS_RX` <- ESP32 TX (`GPS_RX`) | `38` | `Serial2` TX — untouched by CANBus |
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
| `app0` | app | ota_0 | `0x10000` | **4 MB** | Main firmware (Marauder + microReticulum + Concurrent NimBLE + TWAI CANBus + OLED UI) |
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
- `fh can start <125|250|500|1000> [listen|obd]` / `fh can obd [kbps]` / `fh can stop` / `fh can filter <hex|clear>` / `fh can pinout` / `fh can status` — ESP32-S3 TWAI `CANBus` control (`GPIO 4` TX / `GPIO 6` RX; dormant until started; emits per-ID `dt` timing)
- `fh flock_test` / `fh flock_mute <0|1>` / `fh flock_hold <5-60>` — Flock/ALPR/LPRD proximity alarm bench test, LED+SFX mute (keeping OLED flashing), and auto-clear hold duration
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
- `fh stop` — abort macros/downloads/uploads, stop `CANBus`/Recon/CSI/Portal/scans, and stop BLE scanner while keeping Android GATT link live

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

### App Tabs & Interactive Heltec V4.3 R2 Board Widget

- **Flipper-Style Heltec Board Widget (top of screen)**: Renders the Heltec V4.3 R2 PCB, glowing turquoise-cyan `ProFont` OLED with icon-above-word carousel, live/strobing LED, swipeable OLED glass, tactile `PRG` & `↩` buttons, `<` / `OK` / `>` / `↩` remote controls, and **`SLIM`/`BOARD`** toggle. Navigating on the virtual board or the physical Heltec PRG button keeps both displays and the active APK deck in lockstep.
1. **Console**: Animated right-to-left icon+word Category Carousel (**`WarDriver`**, **`WiFi`**, **`Bluetooth`**, **`Portals`**, **`MACs`**, **`Macros`**, **`CANBus`**) — **`PCAP Viewer`** (pure-Java 802.11/EAPOL/Hex inspector), **`Live CANBus Monitor`** (byte-diff arbitration-ID table + 5 OBD-II gauges + `candump`/SavvyCAN export), `Results (N)` last-10 paged target picker, searchable CLI **`Help`** browser, **Field Profiles**, 2.4 GHz 13-channel congestion chart, Haptic Geiger Foxhunt bar, concurrent live NimBLE Bluetooth deck, `/portals/` HTML uploader, 46.5k IEEE OUI/Model lookup + Watch/Protect toggles, target-filtered `ProFont` OLED console, and raw CLI input.
2. **Map**: **Multi-Session Regional Wardrive Atlas** — tap **`+ Merge Atlas`** to merge multiple CSV sessions into persistent town/city/state Atlases with MAC deduplication and `FLOCK` highlight pins, switch between 4 free Leaflet layers (**`OLED Cyan`**, **`Street OSM`**, **`Satellite`**, **`Offline Radar`**), filter by search or category, track live Phone GPS, and export **KML / GPX / Merged WiGLE CSV** to `Downloads/FIELDHUB/`.
3. **LoRa RNS**: Reticulum node status & copyable hash, Announce (flashes toast on Heltec OLED), tap-to-select peer list, encrypted messaging with receipts, **Off-Grid LoRa Sentry** toggle & alert peer, **Watchlist** manager, and 915 MHz US band SX1262 + KCT8103L radio settings.
4. **Captures**: Phone-local storage primary — lists WiGLE 1.4 wardrive `.csv` files (with **Map** plot), `scan_results_*.json` snapshots (**Inspect** 5/page viewer), pulled `.pcap` captures (**`Inspect PCAP`** packet & hex viewer), scan `.log`, exported `.kml`/`.gpx`/`.zip` files, and `CANBus` `candump`/SavvyCAN logs, plus one-tap **Share Session ZIP**.
5. **System / GPS**: Phone GPS primary (1 Hz `LocationManager` + `GnssStatus` + location foreground service), **Stealth OLED** toggle, **Field Profiles**, live `v3.1.1` scanner/`CANBus`/Concurrent BLE/Flock Alarm/Sentry/Low-Battery watchdog status, Heltec hardware telemetry, and optional Wi-Fi STA join/off for Reticulum UDP.

---

## Hardware Bring-Up Checklist

1. **Flash & Boot Animation**: Flash `FIELDHUB_Heltec_merged_0x0.bin` at `0x0`. Confirm the crisp **`2FA -> Automation -> AUTOMATION`** OLED boot animation plays with zero collision glitches and an all-at-once uppercase wipe, locks on the random **4-digit OLED Pairing PIN** screen (`PAIRING LOCK / PIN: XXXX`), and USB-C CDC prints boot diagnostics at `115200` baud.
2. **OLED Cyan UI, PIN Unlock & Flipper-Style Board Sync**: Install `FIELDHUB-v3.1.1-android.apk`, confirm the turquoise-cyan on black `ProFont` UI + custom OLED logo, enter the 4-digit OLED PIN when prompted, swipe the virtual Heltec OLED across categories, toggle **`SLIM`/`BOARD`**, and verify physical PRG presses mirror live to the phone.
3. **Flock / ALPR / LPRD Alarm Bench Test & Mute**: Tap **`Test Flock Alarm`** in **Bluetooth** (or run `fh flock_test`). Confirm Heltec's white LED strobes (~9 Hz), both physical & virtual OLED flash **`!! FLOCK !!` / `!! CAR LPR !!`**, and Android triggers radar SFX + haptics. Tap **`MUTE LED+SFX`** and verify sound/LED stop **while the OLED keeps flashing** until the 10 s auto-clear.
4. **Multi-Session Regional Atlas & Map Layers**: Open **Map**, tap **`+ Merge Atlas`** to combine wardrive CSVs into a named regional Atlas, test **`OLED Cyan` / `Street OSM` / `Satellite` / `Offline Radar`**, search by SSID/MAC/Vendor, and export **KML / GPX / Merged CSV**.
5. **PCAP Packet Viewer & `CANBus` Monitor**: Tap **`PCAP Viewer`** (WiFi deck or **Captures -> Inspect PCAP**) to decode 802.11/EAPOL frames & inspect Hex+ASCII dumps. Open **`CANBus -> Live CANBus Monitor`** (`Pin 4`/`Pin 6` wiring card, dormant at boot), verify byte-diff table + 5 OBD-II gauges + `candump` / SavvyCAN CSV export against your bench CANable 2.0 or vehicle OBD-II port.
6. **915 MHz LoRa & Sentry**: **Attach a 915 MHz antenna first** before enabling LoRa in **LoRa RNS**, check `[RNS]` serial diagnostics if needed, configure a Sentry peer hash, and verify `@status` remote telemetry replies.
