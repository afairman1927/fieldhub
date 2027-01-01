<p align="center">
  <img src="assets/banner-fieldhub-marauder.jpg" alt="FIELDHUB Marauder FHM v0.4.0 Banner" width="100%" />
</p>

# FIELDHUB Marauder (`FHM v2.0.0-beta.1`)

A **single-board, headless ESP32 Marauder field operations, RF diagnostics, CAN Bus listener, and 915 MHz Reticulum LoRa platform** built for the **Heltec WiFi LoRa 32 V4.3 R2** (`ESP32-S3R2`), paired **automatically over BLE** (with automatic **Temporary SoftAP Wi-Fi Bridge failover** for long Bluetooth scans) to its companion Android application with **full bidirectional OLED <-> Android UI synchronization**.

No second board, no inter-board UART wiring, and no external GPS module required. Power on the Heltec, open the app on your Android phone, and it discovers and links to **`FIELDHUB`** automatically over Bluetooth Low Energy.

> **Authorized Use Only:** Use RF monitoring, network discovery, CAN Bus listening, and lab assessment tools strictly on networks, vehicles, spectrum, and devices you own or have explicit permission to assess.
>
> **RF Hardware Safety:** Always attach a **915 MHz LoRa antenna** before enabling LoRa TX. The LoRa radio ships **OFF by default** in NVS, and SX1262 drive power is capped at `+10 dBm` because the onboard KCT8103L PA adds gain on top.
>
> **CAN Bus Electrical Safety:** Always wire automotive or bench CANH/CANL lines through a **3.3 V CAN transceiver** (`SN65HVD230` or `TJA1051T/3`) to Header J3 **`GPIO 4` (`TX`)** and **`GPIO 6` (`RX`)** — never connect raw differential CANH/CANL directly to ESP32-S3 GPIO pins.

---

## What's New in `v2.0.0-beta.1`

- **Custom 5-Phase OLED Boot Animation (`2FA` -> `Automation` -> `AUTOMATION`)**: Plays on every power-up on the Heltec SSD1306 128×64 OLED (`u8g2_font_profont22_tr`, pins SDA `17`, SCL `18`, RST `21`, Vext `36`) before handing off to the live Status Display.
- **3-Second Auto-Return Live Status Screen & Dynamic Scanner Counters**: Every OLED menu interaction automatically returns to the live Status Display after 3 seconds, dynamically rendering active counters for whichever scanner is running (Wi-Fi APs/STAs/Beacons/Probes/Auth/Mgmt/Data, BT/Flock/AirTag/RemoteID/Packets, LAN IPs, CAN unique IDs/FPS, Foxhunt RSSI bar, or idle summary).
- **MAJOR `4/4` Auth Packet Capture Alert**: Whenever all 4 EAPOL authentication packets are captured for an authorized network, the Heltec OLED takes over with a pulsing inverted **`4/4 AUTH CAPTURED!`** alert showing SSID, BSSID, and total count while strobing the white LED, pushes a high-priority dialog + haptic alert to Android, and returns to the Status screen automatically.
- **Post-Scan Last-10 Paged Results (5 per Page), Target Focus & CLI `Help` Browser**: After any scan finishes, the Heltec emits a compact `@FH:SCAN_RESULTS:` JSON snapshot of the last 10 discovered SSIDs/APs, Stations/MACs, BLE devices, and LAN IPs. Browse 5 items per page in Android (`Results`), lock onto a single target (`fh focus`) to filter console output and run target-only actions (`info`, `foxhunt`, `csimotion`, `portscan`, `oui`, `watch`, `protect`), or open the searchable **`Help`** syntax browser.
- **Bluetooth Timing & Temporary Heltec SoftAP Wi-Fi Bridge Failover**:
  - **Timed `≤ 60 s` (default `60 s`)**: Displays a live countdown timer on both the Heltec OLED and Android status badge (`BT 42s`) while NimBLE runs Bluetooth scans, then auto-resumes phone BLE at `0 s`.
  - **Timed `> 60 s` or Untimed (`0` / `--dur 0`)**: Spins up a temporary WPA2 SoftAP (`FIELDHUB-BT-XXXX`, `192.168.4.1`, TCP port `7337`). Android links seamlessly over Wi-Fi (`WiFi BT` badge) so scans stream live indefinitely until `STOP`, then tears down the SoftAP and restores BLE.
- **Dedicated `CAN Bus` Category (Header J3 `Pin 4` & `Pin 6`)**:
  - Hardware ESP32-S3 TWAI (`CAN 2.0B`) on **`GPIO 4` (`TX`)** and **`GPIO 6` (`RX`)** — leaving the SH1.25 GNSS socket (`GPIO 38`/`39` + `40`–`42`), LoRa/FEM, and OLED completely untouched.
  - Dedicated OLED pinout card (**`CANH -> XCVR -> Pin 4`**, **`CANL -> XCVR -> Pin 6`**) ready for vehicle OBD-II or **CANable 2.0** bench setups, selectable `125/250/500/1000 kbps`, safe `TWAI_MODE_LISTEN_ONLY` passive sniffer, read-only SAE J1979 Mode 01 OBD-II PIDs, last-10 unique CAN IDs (5/page) with single-ID filtering, and local `candump` logging.
- **Interactive Wardrive Map Overlay & KML / GPX Export (`Map` Tab)**: Drop or load any local or phone-stored WiGLE CSV, filter pins by OUI category (`IoT`, `UAS`, `Camera`, `Router`, `Other`) on OpenStreetMap/Leaflet with an automatic zero-network **Offline Canvas Radar Map** fallback, view your live Phone GPS position, and export directly to **`.kml`** (Google Earth / ATAK) or **`.gpx`** in `Downloads/FIELDHUB/`.
- **Field Operations Add-Ons**:
  - **Haptic "Geiger Counter" Foxhunt RSSI Gauge**: Live OLED & Android signal bar with distance-proportional Android vibration pulses.
  - **Watchlist (`/watchlist.txt`) & Off-Grid 915 MHz LoRa Sentry**: Flag specific MACs, OUIs, or SSIDs for immediate alerts; optional 915 MHz Reticulum Sentry relays rate-limited alerts (Watchlist, `4/4` Auth, Flock, RemoteID) to a remote peer and auto-replies to inbound `@status` queries.
  - **2.4 GHz Channel Congestion Chart (`Ch 1–13`)** in the Android `WiFi` deck.
  - **Stealth OLED Mode (`fh stealth 1`) & Low-Battery Safe Flush Watchdog**: Blank the OLED after 3 s of inactivity while keeping BLE/scanning live; if battery drops below 15% (`3.45 V`) for 10 s, flush buffers and stop active scans cleanly.
  - **One-Tap Field Profiles & Share Session ZIP**: Apply multi-step workflows (`Stealth Wardrive`, `Authorized Audit`, `Drone & Tracker Watch`, `OBD-II CAN Listen`, `Off-Grid Sentry`) in one tap and bundle session logs/CSVs/PCAPs into a single `.zip` archive.

---

## Core Platform Capabilities

- **Animated Icon OLED Carousel (9 Categories)**: Smooth right-to-left 24×24 monochrome icon + label transitions across **`WarDriver`**, **`WiFi`**, **`Bluetooth`**, **`Portals`**, **`LoRa RNS`**, **`MAC Lookup`**, **`Macros`**, **`CAN Bus`**, and **`System`**, mirrored bidirectionally with the Android **Live OLED Mirror Strip**.
- **Local Heltec OUI Vendor/Model Database & Protected IoT Sensor Guardrail**: Curated `PROGMEM` IEEE OUI database + extensible LittleFS `/oui_db.csv` (importable from GitHub CSVs over BLE) + `/protected_macs.txt` guardrail marking owned IoT sensors `[PROTECTED]` across both OLED and Android.
- **Conflict-Free Captive Portal & `/portals/` Directory**: Dedicated LittleFS `/portals/` folder seeded with a benign `/portals/lab_status.html` connectivity check, phone-to-Heltec `.html` BLE uploader, and automatic Wi-Fi/CSI/Recon/Reticulum-UDP handoff on start/stop.
- **Phone-GPS WiGLE 1.4 Wardriving & Phone-Local Logging**: Automatic BLE auto-linking, 1 Hz Android GPS foreground service paired with Heltec `sniffbeacon`, phone-local `.csv`/`.log`/`.pcap` storage (`Downloads/FIELDHUB/`), and RAM double-buffered auto-pulled PCAP captures.
- **915 MHz US Band Reticulum LoRa**: `microReticulum` + `RadioLib` on SX1262 + KCT8103L FEM (`902–928 MHz`, default `915.0 MHz`, BW `125 kHz`, SF `8`, CR `5`, `2 dBm`), plus optional Wi-Fi STA UDP bridging.

---

## Quick Start (Prebuilt Release)

Download the latest release assets from **[GitHub Releases](https://github.com/afairman1927/fieldhub/releases)**:

1. **Flash the Heltec WiFi LoRa 32 V4.3 R2** at offset `0x0` (put board into flash/bootloader mode via USB-C):
   ```powershell
   esptool --chip esp32s3 --baud 921600 write_flash 0x0 FIELDHUB_Heltec_merged_0x0.bin
   ```
   *(Or flash directly from Chrome/Edge using [esptool-js](https://espressif.github.io/esptool-js/) at address `0x0`.)*
2. **Install the Android Companion App**: Install `FIELDHUB-v2.0.0-beta.1-android.apk` on Android 12+ (API 31+) and grant **Nearby Devices** and **Fine Location** permissions.
3. **Power On & Auto-Link**: Watch the `2FA -> AUTOMATION` OLED boot animation finish into the Live Status screen, open the **FIELDHUB** app, and confirm **`BLE OK`** turns green with the **Live OLED Mirror Strip** synced in real time.
4. **Enable LoRa (Optional)**: Attach a **915 MHz LoRa antenna first**, then open **LoRa RNS** to enable the radio and save/reboot.

---

## Android Companion Application

<p align="center">
  <img src="assets/banner-android-app.jpg" alt="FIELDHUB Marauder Android Application Banner" width="100%" />
</p>

Built as a native Android Studio Gradle project (`heltec-ble/android/`, `minSdk 31`, `targetSdk 35`, Java 17) with a persistent connection/countdown + **`STOP`** bar, **Live Heltec OLED Mirror Strip** (`<` / `OK` / `>` / `↩` controls), and **5 tabs**:

| Tab | What It Does |
|---|---|
| **Console** | Animated right-to-left icon+word Category Carousel (**`WarDriver`**, **`WiFi`**, **`Bluetooth`**, **`Portals`**, **`MACs`**, **`Macros`**, **`CAN Bus`**), `Results (N)` last-10 paged target picker, searchable CLI **`Help`** browser, **Field Profiles**, 2.4 GHz 13-channel congestion chart, Haptic Geiger Foxhunt bar, BT `≤ 60 s` countdown / `> 60 s` SoftAP Wi-Fi bridge launcher, CAN Bus wiring card + bitrate/OBD-II controls, target-filtered monospace console, and raw CLI input |
| **Map** | Interactive **Wardrive Map Overlay** — load any recorded CSV or drop/pick external phone CSVs, OUI category filter chips (`All`, `IoT`, `UAS`, `Camera`, `Router`, `Other`), online OpenStreetMap/Leaflet with automatic zero-network **Offline Canvas Radar** fallback, live Phone GPS marker, and one-tap **Export KML / GPX** |
| **LoRa RNS** | 915 MHz Reticulum node status & copyable 32-hex hash, Announce (mirrored to OLED), tap-to-select peers, encrypted messaging with receipts, **Off-Grid LoRa Sentry** toggle & peer hash, **Watchlist** manager, and SX1262 + KCT8103L radio configuration |
| **Captures** | Phone-local file manager for WiGLE 1.4 `.csv`, `.log`, `.pcap`, `.kml`/`.gpx`, `.zip`, and CAN logs (with one-tap **Map** plot on CSVs, **Share Session ZIP**, View, Share, and Delete) plus Heltec temporary buffer status |
| **System / GPS** | Live **Phone GPS** lock/satellites/coordinates/speed, Copy Coords, Open in Maps, **Stealth OLED** toggle, **Field Profiles**, live v2.0.0 scanner/CAN/BT Bridge/Sentry/Low-Battery watchdog status, Heltec telemetry (battery %, mV, heap, PSRAM, uptime), and optional Wi-Fi STA join/off |

---

## Hardware & On-Board Controls

### Required Hardware
- **Heltec WiFi LoRa 32 V4.3 R2** (`ESP32-S3R2`, 16 MB flash, 2 MB QSPI PSRAM, SX1262 + KCT8103L FEM)
- **915 MHz LoRa antenna** (required before enabling LoRa TX)
- **Android 12+ phone** (API 31+) with Bluetooth LE
- *(Optional for CAN Bus)* 3.3 V CAN transceiver (`SN65HVD230` or `TJA1051T/3`) wired to Header J3 `GPIO 4` / `GPIO 6` for vehicle OBD-II or **CANable 2.0**

### Heltec V4.3 R2 Pin Map

| Subsystem | Signal | ESP32-S3 GPIO | Notes |
|---|---|---:|---|
| **SX1262 LoRa** | NSS / SCK / MOSI / MISO | `8 / 9 / 10 / 11` | Dedicated SPI bus |
| **SX1262 LoRa** | RST / BUSY / DIO1 | `12 / 13 / 14` | DIO2 auto RF switch (`PA_CPS`) |
| **KCT8103L FEM** | `VFEM_Ctrl` / `PA_CSD` / `PA_CTX` | `7 / 2 / 5` | `PA_CTX`: HIGH = TX PA, LOW = RX LNA |
| **SSD1306 OLED** | SDA / SCL / RST / `Vext` | `17 / 18 / 21 / 36` | `Vext` active LOW |
| **CAN Bus (TWAI)** | `CAN_TX` (via XCVR to `CANH`) / `CAN_RX` (via XCVR to `CANL`) | **`4` / `6`** | Header J3 rail; requires 3.3 V transceiver (`SN65HVD230`/`TJA1051T/3`); GNSS pins untouched |
| **Battery ADC** | `VBAT_ADC` / `ADC_Ctrl` | `1 / 37` | Switched 4.9x voltage divider |
| **UI / Status** | PRG Button / White LED | `0 / 35` | PRG active LOW; LED toggled by `EnableLED` |
| **Optional GNSS** | `RX / TX / EN / WAKE / RST / PPS` | `39 / 38 / 34 / 40 / 42 / 41` | Optional SH1.25-8P socket (not needed when using Phone GPS) |

### Heltec PRG Button Controls

| Action | Behavior |
|---|---|
| **Short press (< 0.6 s)** | Wake Status screen into menu (or wake Stealth OLED), or slide right-to-left to next category / submenu item (mirrored live to Android APK) |
| **Hold 0.6 s – 2.4 s, release** | Open highlighted category submenu, execute highlighted tool/macro, view CAN pinout, select portal HTML, or toggle Protected IoT MAC |
| **Hold 2.4 s – 5 s** | Back out of current submenu to top-level categories |
| **Hold 5 s** | Emergency stop all active scans, CAN driver, SoftAP bridge, portals, macros, and downloads & immediately resume phone BLE |
| **Idle 3 s** | Automatically returns OLED to the Live Status Display (or blanks OLED when **Stealth OLED** is ON) |

---

## Reticulum 915 MHz LoRa

The Heltec runs `microReticulum` with an RNode-compatible LoRa framing layer on the SX1262 + KCT8103L front-end (plus optional Wi-Fi UDP when Marauder Wi-Fi scanning is idle):

| Parameter | Default | Allowed Range |
|---|---|---|
| Radio Enabled | **OFF** | Toggle ON only with 915 MHz antenna attached |
| Frequency | `915.0 MHz` | `902.0` – `928.0 MHz` (US ISM band) |
| Bandwidth | `125 kHz` | `125`, `250`, `500 kHz` |
| Spreading Factor | `8` | `7` – `12` |
| Coding Rate | `5` (`4/5`) | `5` – `8` |
| SX1262 Drive Power | `2 dBm` | `-9` to `+10 dBm` (KCT8103L PA adds gain on top) |

Send `@status` (or `status?`) over Reticulum from a remote node and FIELDHUB automatically replies with compact live battery, active scan, AP/BT/4-of-4 Auth, CAN, and LoRa telemetry. A Python test peer (`tools/rns_peer.py`) is included for testing against a PC over Wi-Fi UDP or an RNode (`python tools/rns_peer.py --lora COMx`).

---

## Manuals & Repository Structure

| Path | Description |
|---|---|
| [`heltec-ble/MARAUDER_MANUAL.md`](heltec-ble/MARAUDER_MANUAL.md) | **Complete CLI & Tool Reference Manual** — every Marauder command, flag, setting key, `fh` control command, CAN Bus pinout/syntax, and Sentry/Watchlist reference |
| [`heltec-ble/README.md`](heltec-ble/README.md) | Detailed firmware architecture, 16 MB partition map, BLE GATT + SoftAP Wi-Fi bridge protocol, and build instructions |
| `heltec-ble/esp32_marauder_heltec/` | Standalone Heltec V4.3 R2 ESP32-S3 firmware sketch & bundled libraries |
| `heltec-ble/android/` | Android Studio Gradle project (`com.fieldhub.ble`) |
| `heltec-ble/build_firmware.ps1` / `.sh` | One-command Windows & Linux/macOS firmware compile + `0x0` merge scripts |
| `heltec/libraries/` | Patched `microReticulum` and `microStore` libraries used by the Heltec build |
| `.github/workflows/release.yml` | Automated GitHub Actions workflow that builds firmware + release APK on `v*` tags |
| `tools/rns_peer.py` | Python Reticulum test peer (Wi-Fi UDP / RNode LoRa) |
| `cyd/` & `heltec/` | *Archived* original two-board CYD + Heltec FieldLink prototype (retained for reference) |

---

## Building from Source

- **Heltec Firmware** (`arduino-cli`, `esp32:esp32@2.0.9`, custom 16 MB partition table):
  - Windows: `.\heltec-ble\build_firmware.ps1`
  - Linux / macOS: `./heltec-ble/build_firmware.sh`
  - Output: `heltec-ble/build/FIELDHUB_Heltec_merged_0x0.bin`
- **Android Companion App**:
  - Open `heltec-ble/android/` directly in **Android Studio**, or build from CLI:
    ```powershell
    cd heltec-ble\android
    .\gradlew.bat assembleRelease
    ```
  - See [heltec-ble/README.md](heltec-ble/README.md) for prerequisite library list and signing keystore instructions.

---

## Credits

- [ESP32 Marauder](https://github.com/justcallmekoko/ESP32Marauder) by justcallmekoko (see `cyd/LICENSE`)
- [microReticulum](https://github.com/attermann/microReticulum) and [microStore](https://github.com/attermann/microStore) by attermann
- [Reticulum](https://github.com/markqvist/Reticulum) by Mark Qvist
- [RadioLib](https://github.com/jgromes/RadioLib), [U8g2](https://github.com/olikraus/u8g2), [NimBLE-Arduino](https://github.com/h2zero/NimBLE-Arduino), and [ArduinoJson](https://arduinojson.org/)
