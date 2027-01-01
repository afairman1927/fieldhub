<p align="center">
  <img src="assets/banner-fieldhub-marauder.jpg" alt="FIELDHUB Marauder FHM v0.4.0 Banner" width="100%" />
</p>

# FIELDHUB Marauder (`FHM v0.5.0`)

A **single-board, headless ESP32 Marauder field operations, RF auditing, and 915 MHz Reticulum LoRa platform** built for the **Heltec WiFi LoRa 32 V4.3 R2** (`ESP32-S3R2`), paired **automatically over BLE** to its companion Android application with **full bidirectional OLED <-> Android UI synchronization**.

No second board, no inter-board UART wiring, and no external GPS module required. Power on the Heltec, open the app on your Android phone, and it discovers and links to **`FIELDHUB`** automatically over Bluetooth Low Energy.

> **Authorized Use Only:** Use RF monitoring, network discovery, and lab assessment tools strictly on networks, spectrum, and devices you own or have explicit permission to assess.
>
> **RF Hardware Safety:** Always attach a **915 MHz LoRa antenna** before enabling LoRa TX. The LoRa radio ships **OFF by default** in NVS, and SX1262 drive power is capped at `+10 dBm` because the onboard KCT8103L PA adds gain on top.

---

## What It Is

FIELDHUB Marauder (`FHM`) combines a custom **ESP32 Marauder** firmware tailored for the Heltec V4.3 R2 with expanded field-operations capabilities inspired by modern portable RF/security suites (Flock/tracker detection, Bruce/field-tool workflows, CSI motion sensing, drone RemoteID, and off-grid LoRa comms):

- **Animated Icon OLED Carousel & Categorized Directories**: The 128×64 SSD1306 OLED renders crisp 24×24 monochrome bitmap icons with centered labels directly underneath and smooth **right-to-left slide transitions**, organized into 8 navigable categories: **`WarDriver`**, **`WiFi`**, **`Bluetooth`**, **`Portals`**, **`LoRa RNS`**, **`MAC Lookup`**, **`Macros`**, and **`System`**.
- **Full Bidirectional Heltec OLED <-> Android Sync**:
  - **APK -> Heltec**: Switching tabs/categories, pressing **RNS Announce**, toggling **Phone-GPS Wardrive**, **Phone-Only Logging**, **Portal selection/start/stop**, or **Protected IoT MACs** immediately animates and displays live toast feedback on the Heltec OLED.
  - **Heltec -> APK**: Navigating or selecting with the Heltec **PRG** button immediately animates the app's **Live OLED Mirror Strip**, switches the Android app to the matching tab/category, and can start/stop Phone-GPS Wardriving directly from the board.
- **Local Heltec OUI Vendor/Model Database & Protected IoT Sensor Guardrail**:
  - Ships with a curated `PROGMEM` IEEE OUI database (~140 entries covering drones, Flock/cameras/trackers, IoT sensors, and networking gear) plus an extensible LittleFS `/oui_db.csv` where exact 6-byte MACs or 3-byte OUIs can be defined or bulk-imported from GitHub CSVs over BLE — resolving Vendor, Model, and Category on **both** Heltec OLED and Android.
  - Includes a persistent **Protected IoT Sensor Guardrail** (`/protected_macs.txt`): mark your own IoT sensors **`[PROTECTED]`** from either OLED or Android so active disruption frames are automatically blocked for those MACs and any AP hosting them.
- **Conflict-Free Captive Portal & `/portals/` Directory**:
  - Dedicated LittleFS `/portals/` directory (seeded with a benign `/portals/lab_status.html` connectivity check — zero login/credential fields). Upload your own `.html` files straight from Android over chunked BLE, and select/start/stop any portal from **either** Heltec OLED or Android.
  - Automatic Wi-Fi state-machine handoff stops competing Wi-Fi scans, CSI Motion, Recon, and Reticulum Wi-Fi UDP before SoftAP startup and resets `WiFi.mode(WIFI_OFF)` on stop so subsequent scans never conflict.
- **Automatic Phone BLE Pairing & Phone-GPS WiGLE 1.4 Wardriving**: Auto-connects over BLE without Android Settings pairing, uses your phone's 1 Hz GPS (with a foreground service for screen-off logging) paired with Heltec `sniffbeacon`, and writes deduplicated WiGLE 1.4 `.csv` files directly to phone storage and `Downloads/FIELDHUB/`.
- **Phone-Local Scan Logging + RAM-Buffered Packet Captures**: Routine scans stay 100% on your phone (`SavePCAP disable` on Heltec). High-bandwidth packet captures (`sniffraw`, `sniffpmkid`, `sniffdeauth`, `sniffpwn`, `sniffsae`) temporarily use Heltec's RAM double-buffer, then auto-pull with CRC32 verification and clear the temporary file on `STOP`.
- **Surveillance, Tracker, Drone & RF Sensing Tools**: Passive detectors for **Flock Safety / ALPR cameras**, **AirTag / FindMy**, **Flipper Zero**, **Meta glasses**, **iBeacons**, **BLE skimmers**, **FAA Drone RemoteID** (`remoteid`), **Wi-Fi Pineapples**, **Multi-SSID beacons**, **MAC followers**, **Wi-Fi CSI Motion Monitor** (`csimotion`), **Foxhunt RSSI**, **Recon Mission**, 6 NVS macros, and BLE auto-pause/auto-resume (`--dur <sec>`).
- **915 MHz US Band Reticulum LoRa**: `microReticulum` + `RadioLib` on SX1262 + KCT8103L FEM (`902–928 MHz`, default `915.0 MHz`, BW `125 kHz`, SF `8`, CR `5`, `2 dBm`), plus optional Wi-Fi STA UDP bridging that automatically yields whenever Marauder or Portals use Wi-Fi.

---

## Quick Start (Prebuilt Release)

Download the latest release assets from **[GitHub Releases](https://github.com/afairman1927/fieldhub/releases)**:

1. **Flash the Heltec WiFi LoRa 32 V4.3 R2** at offset `0x0` (put board into flash/bootloader mode via USB-C):
   ```powershell
   esptool --chip esp32s3 --baud 921600 write_flash 0x0 FIELDHUB_Heltec_merged_0x0.bin
   ```
   *(Or flash directly from Chrome/Edge using [esptool-js](https://espressif.github.io/esptool-js/) at address `0x0`.)*
2. **Install the Android Companion App**: Install the release APK (Android 12+ / API 31+) directly on your phone and allow **Nearby Devices** (and **Fine Location** when using Phone-GPS Wardrive).
3. **Power On & Auto-Link**: Reset the Heltec; confirm the animated icon OLED carousel appears, open the **FIELDHUB** app, and watch the status badge turn **`BLE OK`** automatically with the **Live OLED Mirror Strip** synced in real time.
4. **Enable LoRa (Optional)**: Screw on a **915 MHz LoRa antenna first**, then open the **LoRa RNS** tab to enable the radio and save/reboot.

---

## Android Companion Application

<p align="center">
  <img src="assets/banner-android-app.jpg" alt="FIELDHUB Marauder Android Application Banner" width="100%" />
</p>

Built as a native Android Studio Gradle project (`heltec-ble/android/`, `minSdk 31`, `targetSdk 35`, Java 17) with a persistent connection + **`STOP`** bar, a **Live Heltec OLED Mirror Strip** (with right-to-left slide animation and `<` / `OK` / `>` / `↩` remote controls), and 4 tabs:

| Tab | What It Does |
|---|---|
| **Console** | Animated right-to-left icon+word Category Carousel mirroring the Heltec OLED (**`WarDriver`**, **`WiFi`**, **`Bluetooth`**, **`Portals`**, **`MACs`**, **`Macros`**): Phone-GPS Wardrive controls, passive Wi-Fi/BT/Flock/RemoteID tools, `/portals/` HTML selector & BLE file uploader, local OUI/Model lookup + GitHub CSV importer + **Protected IoT MAC** toggles, 6 editable NVS macros, live monospace console, and raw CLI input |
| **LoRa RNS** | 915 MHz Reticulum node status & tap-to-copy 32-hex node hash, Announce (mirrored to OLED), tap-to-select peers, encrypted messaging with delivery receipts, and SX1262 + KCT8103L radio configuration |
| **Captures** | **Phone-local file manager** for WiGLE 1.4 wardrive `.csv` files, timestamped network scan `.log` files, and auto-pulled `.pcap` files (View, Share, copy to `Downloads/FIELDHUB/`, Delete) plus Heltec temporary buffer status |
| **GPS / System** | Live **Phone GPS** lock/satellites/coordinates/speed, Copy Coords, Open in Maps, Heltec hardware telemetry (battery % & mV, heap, PSRAM, uptime, RNS state), and optional Wi-Fi STA join/off for Reticulum UDP |

---

## Hardware & On-Board Controls

### Required Hardware
- **Heltec WiFi LoRa 32 V4.3 R2** (`ESP32-S3R2`, 16 MB flash, 2 MB QSPI PSRAM, SX1262 + KCT8103L FEM)
- **915 MHz LoRa antenna** (required before enabling LoRa TX)
- **Android 12+ phone** (API 31+) with Bluetooth LE

### Heltec V4.3 R2 Pin Map

| Subsystem | Signal | ESP32-S3 GPIO | Notes |
|---|---|---:|---|
| **SX1262 LoRa** | NSS / SCK / MOSI / MISO | `8 / 9 / 10 / 11` | Dedicated SPI bus |
| **SX1262 LoRa** | RST / BUSY / DIO1 | `12 / 13 / 14` | DIO2 auto RF switch (`PA_CPS`) |
| **KCT8103L FEM** | `VFEM_Ctrl` / `PA_CSD` / `PA_CTX` | `7 / 2 / 5` | `PA_CTX`: HIGH = TX PA, LOW = RX LNA |
| **SSD1306 OLED** | SDA / SCL / RST / `Vext` | `17 / 18 / 21 / 36` | `Vext` active LOW |
| **Battery ADC** | `VBAT_ADC` / `ADC_Ctrl` | `1 / 37` | Switched 4.9x voltage divider |
| **UI / Status** | PRG Button / White LED | `0 / 35` | PRG active LOW; LED toggled by `EnableLED` |
| **Optional GNSS** | `RX / TX / EN / WAKE / RST / PPS` | `39 / 38 / 34 / 40 / 42 / 41` | Optional SH1.25-8P socket (not needed when using Phone GPS) |

### Heltec PRG Button Controls

| Action | Behavior |
|---|---|
| **Short press (< 0.6 s)** | Slide right-to-left to the next category or submenu item (mirrored live to Android APK) |
| **Hold 0.6 s – 2.4 s, release** | Open highlighted category submenu, execute highlighted tool/macro, select portal HTML, or toggle Protected IoT MAC |
| **Hold 2.4 s – 5 s** | Back out of current submenu to top-level categories |
| **Hold 5 s** | Emergency stop all active scans, portals, macros, and downloads & immediately resume phone BLE |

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

A Python test peer (`tools/rns_peer.py`) is included for testing against a PC over Wi-Fi UDP or an RNode (`python tools/rns_peer.py --lora COMx`). Both nodes must share identical LoRa parameters.

---

## Manuals & Repository Structure

| Path | Description |
|---|---|
| [`heltec-ble/MARAUDER_MANUAL.md`](heltec-ble/MARAUDER_MANUAL.md) | **Complete CLI & Tool Reference Manual** — every Marauder command, flag, setting key, and `fh` BLE control command |
| [`heltec-ble/README.md`](heltec-ble/README.md) | Detailed firmware architecture, 16 MB partition map, BLE GATT UUIDs, and build instructions |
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
