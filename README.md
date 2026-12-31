<p align="center">
  <img src="assets/banner-fieldhub-marauder.jpg" alt="FIELDHUB Marauder FHM v0.4.0 Banner" width="100%" />
</p>

# FIELDHUB Marauder (`FHM v0.4.0`)

A **single-board, headless ESP32 Marauder field operations, RF auditing, and 915 MHz Reticulum LoRa platform** built for the **Heltec WiFi LoRa 32 V4.3 R2** (`ESP32-S3R2`), paired **automatically over BLE** to its companion Android application.

No second board, no inter-board UART wiring, and no external GPS module required. Power on the Heltec, open the app on your Android phone, and it discovers and links to **`FIELDHUB`** automatically over Bluetooth Low Energy.

> **Authorized Use Only:** Use RF monitoring, network discovery, and lab assessment tools strictly on networks, spectrum, and devices you own or have explicit permission to assess.
>
> **RF Hardware Safety:** Always attach a **915 MHz LoRa antenna** before enabling LoRa TX. The LoRa radio ships **OFF by default** in NVS, and SX1262 drive power is capped at `+10 dBm` because the onboard KCT8103L PA adds gain on top.

---

## What It Is

FIELDHUB Marauder (`FHM`) combines a custom **ESP32 Marauder** firmware tailored for the Heltec V4.3 R2 with expanded field-operations capabilities inspired by modern portable RF/security suites (Flock/tracker detection, Bruce/field-tool workflows, CSI motion sensing, drone RemoteID, and off-grid LoRa comms):

- **Single-Board Headless Heltec V4.3 R2**: Runs the full Wi-Fi + Bluetooth Marauder engine, 5-line SSD1306 OLED status dashboard, single-button PRG menu, battery voltage telemetry, white activity LED, and 915 MHz US band Reticulum LoRa on one ESP32-S3R2 (`16 MB` flash, `2 MB` QSPI PSRAM).
- **Automatic Phone BLE Pairing**: Open the Android app and it scans for the `FIELDHUB` GATT service UUID and connects automatically — no Android Bluetooth Settings pairing dance required.
- **Phone-GPS WiGLE 1.4 Wardriving**: Uses your Android phone's built-in 1 Hz GPS (with a foreground location service so it keeps logging with the screen off) paired with Heltec `sniffbeacon` to write clean, best-RSSI deduplicated WiGLE 1.4 `.csv` files directly to your phone and `Downloads/FIELDHUB/`.
- **Phone-Local Scan Logging + RAM-Buffered Packet Captures**: Routine Wi-Fi scans and wardrives stay 100% on your phone (`SavePCAP` disabled on Heltec). High-bandwidth packet captures (`sniffraw`, `sniffpmkid`, `sniffdeauth`, `sniffpwn`, `sniffsae`) use Heltec's RAM double-buffer temporarily, then automatically pull to the phone over BLE with CRC32 verification and clear the temporary Heltec file on `STOP`.
- **Surveillance, Tracker & Drone Detection**: Built-in passive detectors for **Flock Safety / ALPR cameras** (`sniffbt -t flock` + standalone OLED menu), **AirTag / FindMy**, **Flipper Zero**, **Meta glasses**, **iBeacons**, **BLE skimmers**, **FAA Drone RemoteID** (`remoteid`), **Wi-Fi Pineapples** (`sniffpinescan`), **Multi-SSID beacons**, and **MAC followers** (`mactrack`).
- **RF Sensing & Field Tools**: **Wi-Fi CSI Motion Monitor** (`csimotion`), **Foxhunt RSSI direction-finding** (`foxhunt`), **Recon Mission** (`recon`), LAN discovery (`pingscan`, `arpscan`, `portscan`), 6 NVS-backed macros with `wait <ms>`, and Bluetooth auto-pause / auto-resume (`fh bt_timer` or `--dur <sec>`) with an 8 KB RAM console buffer so detections flush to the phone on reconnect.
- **915 MHz US Band Reticulum LoRa**: `microReticulum` + `RadioLib` driving the Heltec's SX1262 + KCT8103L PA/LNA FEM (`902–928 MHz`, default `915.0 MHz`, BW `125 kHz`, SF `8`, CR `5`, `2 dBm`), plus optional Wi-Fi STA UDP bridging that automatically yields whenever Marauder scans Wi-Fi.

---

## Quick Start (Prebuilt Beta Release)

Download the latest release assets from **[Releases (`v0.4.0-beta.1`)](https://github.com/afairman1927/fieldhub/releases/tag/v0.4.0-beta.1)**:

1. **Flash the Heltec WiFi LoRa 32 V4.3 R2** at offset `0x0` (put board into flash/bootloader mode via USB-C):
   ```powershell
   esptool --chip esp32s3 --baud 921600 write_flash 0x0 FIELDHUB_Heltec_merged_0x0.bin
   ```
   *(Or flash directly from Chrome/Edge using [esptool-js](https://espressif.github.io/esptool-js/) at address `0x0`.)*
2. **Install the Android Companion App**: Download `FIELDHUB-v0.4.0-beta.1-android.apk` (`2.2 MB`, Android 12+ / API 31+) directly on your phone and allow **Nearby Devices** (and **Fine Location** when using Phone-GPS Wardrive).
3. **Power On & Auto-Link**: Reset the Heltec; confirm the OLED shows `BLE: ready`, open the **FIELDHUB** app, and watch the status badge turn **`BLE OK`** automatically.
4. **Enable LoRa (Optional)**: Screw on a **915 MHz LoRa antenna first**, then open the **LoRa RNS** tab to enable the radio and save/reboot.

---

## Android Companion Application

<p align="center">
  <img src="assets/banner-android-app.jpg" alt="FIELDHUB Marauder FHM v0.4.0 Android Application Banner" width="100%" />
</p>

Built as a native Android Studio Gradle project (`heltec-ble/android/`, `minSdk 31`, `targetSdk 35`, Java 17) with a persistent connection + **`STOP`** bar and 4 tabs:

| Tab | What It Does |
|---|---|
| **Console** | One-tap **Start Wardrive (Phone GPS)** banner, categorized **Wi-Fi**, **Flock/BT**, and **Lists** quick chips, interactive **Tools** launcher (Flock/Trackers, Foxhunt, CSI Motion, RemoteID, Recon, Channel/Lists/Geofence, LAN Discovery), BT auto-resume timer picker, 6 editable NVS macros, live monospace console, and raw CLI input |
| **LoRa RNS** | 915 MHz Reticulum node status & tap-to-copy 32-hex node hash, Announce, tap-to-select peers, encrypted messaging with delivery receipts, and SX1262 + KCT8103L radio configuration |
| **Captures** | **Phone-local file manager** for WiGLE 1.4 wardrive `.csv` files, timestamped network scan `.log` files, and auto-pulled `.pcap` files (View, Share, copy to `Downloads/FIELDHUB/`, Delete) plus Heltec temporary capture buffer status |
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
| **Short press** | Next OLED menu item (`Status`, `scanall`, `sniffbeacon`, `sniffprobe`, `Flock Sniff`, `sniffbt`, `stopscan`, `RNS Announce`, `Macro 1`, `Macro 2`, `Restart`) |
| **Hold 0.65 s – 5 s, release** | Execute highlighted menu item |
| **Hold 5 s** | Emergency stop all scans/macros/downloads & immediately resume phone BLE |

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
