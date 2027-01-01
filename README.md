<p align="center">
  <img src="assets/banner-fieldhub-marauder.jpg" alt="FIELDHUB Marauder FHM v0.4.0 Banner" width="100%" />
</p>

# FIELDHUB Marauder (`FHM v3.0.1`)

A **single-board, headless ESP32 Marauder field operations, RF diagnostics, global Flock/ALPR/LPRD proximity alarm, CAN Bus listener, and 915 MHz Reticulum LoRa platform** built for the **Heltec WiFi LoRa 32 V4.3 R2** (`ESP32-S3R2`), protected by a **random 4-digit OLED Pairing PIN on every boot** and paired **continuously over BLE** (using **ESP32-S3 Concurrent NimBLE Peripheral + Observer** so Bluetooth scans stream live with **zero BLE disconnects** and **zero SoftAP switches**) to its companion Android application with **full bidirectional OLED <-> Android UI synchronization**.

No second board, no inter-board UART wiring, and no external GPS module required. Power on the Heltec, open the app on your Android phone, enter the 4-digit PIN displayed on the Heltec OLED, and you are securely linked.

> **Authorized Use Only:** Use RF monitoring, network discovery, CAN Bus listening, and lab assessment tools strictly on networks, vehicles, spectrum, and devices you own or have explicit permission to assess.
>
> **RF Hardware Safety:** Always attach a **915 MHz LoRa antenna** before enabling LoRa TX. The LoRa radio ships **OFF by default** in NVS, and SX1262 drive power is capped at `+10 dBm` because the onboard KCT8103L PA adds gain on top.
>
> **CAN Bus Electrical Safety:** Always wire automotive or bench CANH/CANL lines through a **3.3 V CAN transceiver** (`SN65HVD230` or `TJA1051T/3`) to Header J3 **`GPIO 4` (`TX`)** and **`GPIO 6` (`RX`)** — never connect raw differential CANH/CANL directly to ESP32-S3 GPIO pins. The TWAI CAN driver stays **completely dormant/uninstalled at boot** until manually started.

---

## What's New in `v3.0.1`

- **Worldwide Stationary & Vehicle-Mounted FLOCK / ALPR / LPRD Proximity Alarm (`fh_flock_alarm.cpp` + `FlockAlarmController.java`)**:
  - Always-on passive detection across **ALL** active BLE and Wi-Fi scan modes (`sniffbt -t flock`, `sniffbt`, `recon ble`, `wardrive`, `scanall`, `scanap`, `sniffprobe`, `sniffbeacon`, `remoteid`) covering stationary pole units **and** mobile patrol-car systems worldwide: **Flock Safety** (Falcon, Sparrow, Condor, Raven, Wing/Mobile, Penguin Battery), **Axon** (Fleet, Signal, BodyWorn), **Motorola / Vigilant / WatchGuard** (M500, L5M, L5F, CarDetector, 4RE), **Genetec AutoVu** (SharpZ3, SharpV), **Leonardo / ELSAG** (MPH-900, VPH-900), **Rekor / Neology / PIPS**, **Jenoptik / Vector / Kapsch / Vitronic / PoliScan / Gatso / Tattile / Survision / AeroRanger / Redflex / Acusensus**, and generic ALPR/ANPR/LPRD signatures.
  - **Unmistakable Hardware + Phone Alerting**: Triggers a ~9 Hz **strobing white LED (`GPIO 35`)** + full-screen **flashing/inverting `!! FLOCK !!` / `!! CAR LPR !!` OLED takeover** (waking even from Stealth Mode) + persistent flashing Android top banner across all 5 tabs with **repeating radar audio ping + intense phone haptics**.
  - **10-Second Repeating Auto-Clear + Non-Freezing Mute**: Keeps repeating continuously for as long as a unit stays nearby (e.g., following patrol car) and auto-clears automatically 10 s after it falls out of range (`fh flock_hold <5-60>`). Tap **`MUTE LED+SFX`** on Android (or tap Heltec **PRG** / run `fh flock_mute 1`) to silence the strobing LED and phone radar/haptics **while keeping the OLED alert flashing**. Includes **`fh flock_test`** (and **`Test Flock Alarm`** button) for instant desk testing.
- **Full Offline 46,500+ IEEE OUI MAC Lookup (`LocalOuiDatabase.java` + Expanded Heltec `oui_db.cpp`)**:
  - Bundles **46,521 official IEEE MA-L / MA-M / MA-S / IAB vendor assignments** (`assets/oui_ieee.tsv.gz`) inside the Android APK plus worldwide ALPR/Drone/IoT model profiles — resolves any MAC/OUI instantly offline, merges Heltec `/oui_db.csv` custom overrides + Protected IoT status, echoes `[OUI]` results in the Console, and enriches scanned target lists automatically.
- **BLE Stability & Console Polish**:
  - Fixed **`sniffbt -t airtag`** reboot/crash (doubled NimBLE host task stack `4 KB -> 8 KB`, zero-initialized `AirTag` fields, capped list growth) and fixed latent `sniffbt -t flipper` short-packet underflow crash (`len >= 4` guard).
  - Eliminated 1-second NimBLE stop/clear thrashing on Heltec (continuous zero-blind-gap scanning), fixed missing headless BLE console newlines (`recon ble`, `sniffbt`, `airtag`), and silenced ±1% ADC battery jitter console spam.
- **Built on `v3.0.0` Concurrent NimBLE + 4-Digit OLED PIN + Zero-Drop JSON**:
  - Simultaneous NimBLE Peripheral (Android GATT) + Observer (`NimBLEScan`) with zero BLE disconnects, hardware-TRNG 4-digit boot Pairing Lock PIN, atomic `16 KB` BLE JSON framing + auto-saved `scan_results_*.json` (**Inspect** 5/page), `[RNS]` serial diagnostics, custom `2FA -> AUTOMATION` OLED boot animation, 3 s auto-return Status screen, `4/4` Auth alert, dormant-until-started **CAN Bus (`Pin 4`/`Pin 6`)**, **Wardrive Map Overlay (KML/GPX)**, Haptic Foxhunt, Watchlist + 915 MHz LoRa Sentry, and conflict-free `/portals/`.

---

## Core Platform Capabilities

- **Animated Icon OLED Carousel (9 Categories)**: Smooth right-to-left 24×24 monochrome icon + label transitions across **`WarDriver`**, **`WiFi`**, **`Bluetooth`**, **`Portals`**, **`LoRa RNS`**, **`MAC Lookup`**, **`Macros`**, **`CAN Bus`**, and **`System`**, mirrored bidirectionally with the Android **Live OLED Mirror Strip**.
- **Offline 46.5k IEEE + Local Heltec OUI Database & Protected IoT Guardrail**: Instant 46,521-entry offline IEEE OUI lookup in Android + expanded Heltec `PROGMEM` OUI table + LittleFS `/oui_db.csv` + `/protected_macs.txt` guardrail marking owned IoT sensors `[PROTECTED]` across both OLED and Android.
- **Conflict-Free Captive Portal & `/portals/` Directory**: Dedicated LittleFS `/portals/` folder seeded with a benign `/portals/lab_status.html` connectivity check, phone-to-Heltec `.html` BLE uploader, and automatic Wi-Fi/CSI/Recon/Reticulum-UDP handoff on start/stop.
- **Phone-GPS WiGLE 1.4 Wardriving & Phone-Local Logging**: Automatic BLE auto-linking, 1 Hz Android GPS foreground service paired with Heltec `sniffbeacon`, phone-local `.csv`/`.json`/`.log`/`.pcap` storage (`Downloads/FIELDHUB/`), and RAM double-buffered auto-pulled PCAP captures.
- **915 MHz US Band Reticulum LoRa**: `microReticulum` + `RadioLib` on SX1262 + KCT8103L FEM (`902–928 MHz`, default `915.0 MHz`, BW `125 kHz`, SF `8`, CR `5`, `2 dBm`), plus optional Wi-Fi STA UDP bridging.

---

## Quick Start (Prebuilt Release)

Download the latest release assets from **[GitHub Releases](https://github.com/afairman1927/fieldhub/releases)**:

1. **Flash the Heltec WiFi LoRa 32 V4.3 R2** at offset `0x0` (put board into flash/bootloader mode via USB-C):
   ```powershell
   esptool --chip esp32s3 --baud 921600 write_flash 0x0 FIELDHUB_Heltec_merged_0x0.bin
   ```
   *(Or flash directly from Chrome/Edge using [esptool-js](https://espressif.github.io/esptool-js/) at address `0x0`.)*
2. **Install the Android Companion App**: Install `FIELDHUB-v3.0.1-android.apk` on Android 12+ (API 31+) and grant **Nearby Devices** and **Fine Location** permissions.
3. **Power On & Pair with 4-Digit OLED PIN**: Watch the `2FA -> AUTOMATION` OLED boot animation finish into the **`PAIRING LOCK`** screen showing a random 4-digit PIN, open the **FIELDHUB** app, enter the 4-digit code when prompted, and confirm **`BLE OK`** turns green with the **Live OLED Mirror Strip** synced in real time.
4. **Bench-Test Flock Alarm & MAC Lookup**: Open **Bluetooth -> Test Flock Alarm** (or run `fh flock_test`) to verify the strobing LED, flashing OLED, radar SFX, phone haptics, **`MUTE LED+SFX`** (keeps OLED flashing!), and 10 s auto-clear; open **MACs** to look up any MAC against 46,521+ offline IEEE vendors.
5. **Enable LoRa (Optional)**: Attach a **915 MHz LoRa antenna first**, then open **LoRa RNS** to enable the radio and save/reboot.

---

## Android Companion Application

<p align="center">
  <img src="assets/banner-android-app.jpg" alt="FIELDHUB Marauder Android Application Banner" width="100%" />
</p>

Built as a native Android Studio Gradle project (`heltec-ble/android/`, `minSdk 31`, `targetSdk 35`, Java 17) with a persistent connection/PIN + **`STOP`** bar, **Live Heltec OLED Mirror Strip** (`<` / `OK` / `>` / `↩` controls), and **5 tabs**:

| Tab | What It Does |
|---|---|
| **Console** | Animated right-to-left icon+word Category Carousel (**`WarDriver`**, **`WiFi`**, **`Bluetooth`**, **`Portals`**, **`MACs`**, **`Macros`**, **`CAN Bus`**), `Results (N)` last-10 paged target picker, searchable CLI **`Help`** browser, **Field Profiles**, 2.4 GHz 13-channel congestion chart, Haptic Geiger Foxhunt bar, live zero-disconnect concurrent BT/Flock/RemoteID scanner launcher, CAN Bus wiring card + bitrate/OBD-II controls, target-filtered monospace console, and raw CLI input |
| **Map** | Interactive **Wardrive Map Overlay** — load any recorded CSV or drop/pick external phone CSVs, OUI category filter chips (`All`, `IoT`, `UAS`, `Camera`, `Router`, `Other`), online OpenStreetMap/Leaflet with automatic zero-network **Offline Canvas Radar** fallback, live Phone GPS marker, and one-tap **Export KML / GPX** |
| **LoRa RNS** | 915 MHz Reticulum node status & copyable 32-hex hash, Announce (mirrored to OLED), tap-to-select peers, encrypted messaging with receipts, **Off-Grid LoRa Sentry** toggle & peer hash, **Watchlist** manager, and SX1262 + KCT8103L radio configuration |
| **Captures** | Phone-local file manager for WiGLE 1.4 `.csv`, saved post-scan **`.json`** snapshots (one-tap **Inspect** 5/page viewer), `.log`, `.pcap`, `.kml`/`.gpx`, `.zip`, and CAN logs (with one-tap **Map** plot on CSVs, **Share Session ZIP**, View, Share, and Delete) plus Heltec temporary buffer status |
| **System / GPS** | Live **Phone GPS** lock/satellites/coordinates/speed, Copy Coords, Open in Maps, **Stealth OLED** toggle, **Field Profiles**, live scanner/CAN/BT/Sentry/Low-Battery watchdog status, Heltec telemetry (battery %, mV, heap, PSRAM, uptime), and optional Wi-Fi STA join/off |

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
| [`heltec-ble/README.md`](heltec-ble/README.md) | Detailed firmware architecture, 16 MB partition map, concurrent NimBLE GATT protocol, and build instructions |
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
