<p align="center">
  <img src="../assets/banner-fieldhub-marauder.jpg" alt="FIELDHUB Marauder FHM v0.4.0 Banner" width="100%" />
</p>

# FIELDHUB Marauder (FHM v0.5.0) — Heltec WiFi LoRa 32 V4.3 R2 + Android BLE Companion

A **single-board, headless custom ESP32 Marauder build** for the **Heltec WiFi LoRa 32 V4.3 R2** (`ESP32-S3R2`, 16 MB flash, 2 MB QSPI PSRAM, SX1262 + KCT8103L FEM) with an **animated icon OLED carousel**, **bidirectional OLED <-> Android sync**, **local OUI Vendor/Model DB + Protected IoT guardrail**, **conflict-free `/portals/` manager**, **915 MHz US band Reticulum LoRa**, **Phone-GPS WiGLE 1.4 wardriving**, and an **auto-pairing Android Studio (Gradle)** BLE companion app.

> **Use only on networks, spectrum, and devices you own or have explicit permission to assess.**
>
> **RF Hardware Safety:** Always attach a 915 MHz LoRa antenna before enabling the LoRa radio. The radio ships **OFF by default** in NVS, and SX1262 drive power is capped at `+10 dBm` because the KCT8103L front-end PA adds gain on top.

---

## Features

> **Full CLI & Tool Syntax Manual:** See [MARAUDER_MANUAL.md](MARAUDER_MANUAL.md) for complete command definitions, flags, and syntax for every Marauder and `fh` control function.

- **Animated Icon SSD1306 OLED Carousel (`fh_oled_carousel.cpp` + `oled_icons.h`)**: 24×24 XBM bitmap icons with centered labels directly underneath and smooth 180 ms right-to-left cubic ease-out slide transitions across 8 categories: **`WarDriver`**, **`WiFi`**, **`Bluetooth`**, **`Portals`**, **`LoRa RNS`**, **`MAC Lookup`**, **`Macros`**, and **`System`**, plus an inverted toast overlay banner and live telemetry overview screen.
- **Bidirectional Heltec OLED <-> Android Sync (`@FH:UI:` / `fh ui ...`)**:
  - PRG button navigation on Heltec immediately animates the Android app's **Live OLED Mirror Strip** and switches the Android app to the matching tab/category (including starting/stopping Phone-GPS Wardrive from Heltec).
  - Changes made in Android (tab/category switches, Announce, Radio save, Phone-Only/Auto-Pull/GPS toggles, Portal selection/start/stop, Protected IoT MAC toggles) immediately slide or flash a live toast on the Heltec OLED.
- **Local OUI Vendor/Model Database & Protected IoT Sensor Guardrail (`oui_db.h` / `oui_db.cpp`)**:
  - ~140 curated IEEE OUI entries in `PROGMEM` (drones, Flock/surveillance/trackers, IoT sensors, networking gear) plus LittleFS `/oui_db.csv` for exact 6-byte MAC or 3-byte OUI overrides (editable inline or bulk-uploaded from Android over BLE).
  - Persistent `/protected_macs.txt` guardrail marks owned IoT sensors `[PROTECTED]` across both OLED and Android and blocks active disruption frames targeting protected MACs or APs hosting them.
- **Conflict-Free Captive Portal & `/portals/` Directory (`fh_portal_sync.cpp`, `EvilPortal.cpp`, `SDInterface.cpp`)**:
  - Dedicated LittleFS `/portals/` directory (seeded with a benign `/portals/lab_status.html` connectivity check — zero login fields). Upload custom `.html` pages from Android via chunked base64 BLE upload (`fh put_begin`/`put_data`/`put_end`), and select or start/stop from either OLED or Android.
  - Automatic Wi-Fi mode handoff stops active Wi-Fi scans, CSI Motion, Recon, and Reticulum Wi-Fi UDP before starting SoftAP, and calls `WiFi.mode(WIFI_OFF)` on teardown so subsequent scans never collide.
- **Full Marauder Engine (`MARAUDER_HELTEC_BLE`)**: Wi-Fi AP/station scanning, passive beacon/probe/raw/deauth/PMKID/SAE/Pwnagotchi/PineScan/MultiSSID sniffing, MAC tracking, FAA RemoteID drone receiver, Wi-Fi CSI Motion Monitor (`csimotion`), Foxhunt RSSI tracking (`foxhunt`), Recon Mission (`recon`), target lists, geofences, and full CLI.
- **Bluetooth & Surveillance Detection with Auto-Resume (`HAS_BT` + `HAS_NIMBLE_2`)**: `sniffbt -t flock`, `airtag`, `flipper`, `meta`, `ibeacon`, `sniffskim`, `remoteid scan`, and `recon ble` cleanly pause phone BLE, buffer detections in an 8 KB RAM ring buffer, and auto-resume BLE after `fh bt_timer` seconds (or `--dur <sec>`, or holding PRG 5 s).
- **Reticulum 915 MHz US LoRa (`net.h` / `net.cpp`)**: `microReticulum` + `RadioLib` on SX1262 + KCT8103L FEM (902–928 MHz US ISM band, default 915.0 MHz, BW 125 kHz, SF 8, CR 5, 2 dBm) plus optional Wi-Fi STA UDP bridging that yields automatically during Wi-Fi tools.
- **Internal 16 MB Flash Storage (`HAS_FLASH_SD`)**: Custom `partitions.csv` allocates `7.875 MB` to LittleFS (`spiffs` subtype) storing `/portals/*.html`, `/oui_db.csv`, `/protected_macs.txt`, `/settings.json`, microReticulum stores, and temporary high-bandwidth PCAPs.
- **Dual Console Routing (`cli_io.h`)**: Thread-safe spinlock ring buffers (`8 KB` console, `8 KB` CTRL, `2 KB` raw CMD) mirror CLI output to BLE and USB-C CDC without Core-0 deadlocks.

---

## Heltec WiFi LoRa 32 V4.3 R2 Pinout

| Subsystem | Signal | ESP32-S3 GPIO | Notes |
|---|---|---:|---|
| **SX1262 LoRa** | NSS / SCK / MOSI / MISO | `8 / 9 / 10 / 11` | Dedicated SPI bus |
| **SX1262 LoRa** | RST / BUSY / DIO1 | `12 / 13 / 14` | DIO2 configured as RF switch (`PA_CPS`) |
| **KCT8103L FEM** | `VFEM_Ctrl` / `PA_CSD` / `PA_CTX` | `7 / 2 / 5` | `PA_CTX`: HIGH = TX PA, LOW = RX LNA |
| **OLED (SSD1306)** | SDA / SCL / RST / `Vext` | `17 / 18 / 21 / 36` | `Vext` active LOW |
| **GNSS (SH1.25-8P)** | `GNSS_TX` -> ESP32 RX (`GPS_TX`) | `39` | `Serial2` RX (9600 8N1) |
| **GNSS (SH1.25-8P)** | `GNSS_RX` <- ESP32 TX (`GPS_RX`) | `38` | `Serial2` TX |
| **GNSS (SH1.25-8P)** | `VGNSS_Ctrl` / `WAKE` / `RST` / `PPS` | `34 / 40 / 42 / 41` | `VGNSS_Ctrl` active LOW; `WAKE`/`RST` HIGH |
| **Battery ADC** | `VBAT_ADC` / `ADC_Ctrl` | `1 / 37` | Pull `37` HIGH to read `Vbat = 4.9 * Vadc` |
| **UI / Status** | PRG Button / White LED | `0 / 35` | PRG active LOW (`INPUT_PULLUP`) |

---

## Custom 16 MB Partition Layout

Defined in `esp32_marauder_heltec/partitions.csv` (automatically picked up by `arduino-cli` / ESP32 core 2.0.9):

| Name | Type | SubType | Offset | Size | Purpose |
|---|---|---|---:|---:|---|
| `nvs` | data | nvs | `0x9000` | 20 KB | Radio config, Reticulum identity key, macros, BT timer, portal defaults |
| `otadata` | data | ota | `0xe000` | 8 KB | OTA slot metadata |
| `app0` | app | ota_0 | `0x10000` | **4 MB** | Main firmware (Marauder + microReticulum + BLE + OLED UI) |
| `app1` | app | ota_1 | `0x410000` | **4 MB** | Secondary OTA slot |
| `spiffs` | data | spiffs | `0x810000` | **7.875 MB** | LittleFS (`/portals/`, `/oui_db.csv`, `/protected_macs.txt`, captures, RNS stores) |
| `coredump` | data | coredump | `0xFF0000` | 64 KB | Crash diagnostics |

---

## BLE GATT & `fh` Control Protocol

Advertising name: **`FIELDHUB`** (MTU 247)

| Characteristic | UUID | Properties | Purpose |
|---|---|---|---|
| Service | `7f1d0001-5b7a-4c2e-9a3e-2f6c1d8a4b10` | Primary | FIELDHUB BLE service |
| `CMD` | `7f1d0002-5b7a-4c2e-9a3e-2f6c1d8a4b10` | Write / Write NR | Newline-terminated Marauder CLI or `fh` / `@fh` control commands |
| `CTRL` | `7f1d0003-5b7a-4c2e-9a3e-2f6c1d8a4b10` | Notify | Structured JSON lines (`@FH:STATUS:`, `@FH:NET:`, `@FH:UI:`, `@FH:PORTALS:`, `@FH:TARGETS:`, `@FH:OUI:`, `@FH:FILES:`, `@FH:MACROS:`, `@FH:DL_META:`, `@FH:DL_DONE:`, `@FH:EVENT:`, `@FH:ACK:`, `@FH:ERR:`) |
| `CONSOLE` | `7f1d0004-5b7a-4c2e-9a3e-2f6c1d8a4b10` | Notify | Live Marauder terminal output (mirrored to USB-C CDC) |
| `DATA` | `7f1d0005-5b7a-4c2e-9a3e-2f6c1d8a4b10` | Notify | Binary file download chunks: `[uint32_t offset LE][<=200 bytes payload]` |

Supported control commands (usable over BLE `CMD` or USB-C Serial):

- `fh status` — emit full telemetry JSON (battery, GPS, heap, PSRAM, LittleFS, scan state, BT timer, Reticulum summary, Wi-Fi IP)
- `fh net` / `fh announce` / `fh send <32-hex> <text>` / `fh radio <0|1> <freq> <bw> <sf> <cr> <pwr> [udp:0|1]` — Reticulum 915 MHz LoRa control (mirrored to OLED toasts)
- `fh ui sync` / `fh ui nav <catId> [subIdx]` / `fh ui step <-1|1>` / `fh ui select` / `fh ui back` / `fh ui toast <text>` / `fh ui wd <0|1>` — bidirectional Heltec OLED <-> Android carousel sync & remote control
- `fh portals` / `fh portal_sel <file.html>` / `fh portal_ap <ssid>` / `fh portal_start [ssid]` / `fh portal_stop` / `fh portal_rm <file.html>` — conflict-free `/portals/` HTML manager & SoftAP control
- `fh targets` / `fh oui <mac>` / `fh oui_add <macOrOui>|<vendor>|<model>|<cat>` / `fh protect <mac> <0|1> [label]` — OUI vendor/model lookup, custom model persistence (`/oui_db.csv`), and Protected IoT Sensor Guardrail (`/protected_macs.txt`)
- `fh put_begin <path>` / `fh put_data <base64>` / `fh put_end` / `fh put_abort` — chunked BLE upload restricted safely to `/portals/*.html`, `/oui_db.csv`, and `/protected_macs.txt`
- `fh files` / `fh dl <path>` / `fh dl_cancel` / `fh rm <path>` — browse, CRC32-stream, cancel, or delete LittleFS capture files
- `fh macros` / `fh macro_set <0-5> <name>|<cmds with \n>` / `fh macro_run <0-5>` — manage and execute NVS macros
- `fh bt_timer <0-3600>` — set default BT scan auto-stop timeout in seconds (`0` = manual PRG 5 s hold)
- `fh wifi_join <ssid>|<pass>` / `fh wifi_off` — optional Wi-Fi STA connection for Reticulum UDP (cleanly stops any running portal first)
- `fh stop` — abort macros/downloads/uploads, stop Recon/CSI/Portal/scans, and resume phone BLE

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
  <img src="../assets/banner-android-app.jpg" alt="FIELDHUB Marauder FHM v0.4.0 Android Application Banner" width="100%" />
</p>

`heltec-ble/android/` is a standard **Android Studio Gradle project** (`minSdk 31`, `targetSdk 35`, Java 17, Material Components).

- **Android Studio (Windows/macOS/Linux):** Open `heltec-ble/android/` directly, let Gradle sync, and click **Run** (or **Build > Build APK(s)**).
- **Command Line:**
  ```powershell
  cd heltec-ble\android
  .\gradlew.bat assembleDebug
  ```
  (On Linux/macOS: `./gradlew assembleDebug`.)
  The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

### App Tabs & Live OLED Mirror

- **Live OLED Mirror Strip (top of screen)**: Always mirrors the Heltec's active icon + label with matching right-to-left slide animations and `<` / `OK` / `>` / `↩` remote controls. Navigating with the Heltec PRG button automatically switches the Android tab/category to match.
1. **Console**: Animated right-to-left icon+word Category Carousel (**`WarDriver`**, **`WiFi`**, **`Bluetooth`**, **`Portals`**, **`MACs`**, **`Macros`**) — Phone-GPS Wardriving controls, passive Wi-Fi & BT/Flock/RemoteID tools, `/portals/` HTML selector & phone-to-Heltec `.html` uploader, local Heltec OUI/Model lookup + GitHub CSV importer + **Protected IoT MAC** toggles, 6 editable NVS macros, live monospace console, and raw CLI input.
2. **LoRa RNS**: Reticulum node status & copyable hash, Announce (flashes toast on Heltec OLED), tap-to-select peer list, messaging with delivery receipts, and 915 MHz US band SX1262 + KCT8103L radio settings form.
3. **Captures**: **Phone-local storage primary** — lists all locally logged WiGLE 1.4 wardrive `.csv` files, timestamped network scan `.log` files, and pulled `.pcap` captures (also exported to `Downloads/FIELDHUB/`) with View, Share, and Delete. Routine scans keep Heltec `SavePCAP` disabled; high-bandwidth packet captures auto-pull + wipe on `STOP`.
4. **System / GPS**: **Phone GPS primary** (1 Hz `LocationManager` + `GnssStatus` + location foreground service), Copy Coords, Open in Maps, Heltec hardware telemetry (battery %, mV, heap, PSRAM, uptime, optional external GNSS), and optional Wi-Fi STA join/off for Reticulum UDP.

---

## Hardware Bring-Up Checklist

1. **Flash & Boot**: Flash `FIELDHUB_Heltec_merged_0x0.bin` at `0x0`. Confirm the animated icon OLED carousel appears (`WarDriver`, `WiFi`, `Bluetooth`, `Portals`, `LoRa RNS`, `MAC Lookup`, `Macros`, `System`) and USB-C CDC prints boot diagnostics at `115200` baud.
2. **BLE Link & Bidirectional Sync**: Install and open the Android app, grant Nearby Devices permissions, and confirm `BLE OK` turns green. Tap the Heltec **PRG** button and confirm the Android **Live OLED Mirror Strip** slides right-to-left and switches categories/tabs in lockstep; tap categories or **Announce** in Android and confirm the Heltec OLED updates immediately.
3. **Phone-GPS Wardriving**: Start **Phone GPS WD** from either Android (`WarDriver` category) or directly from the Heltec PRG button (`WarDriver -> Phone GPS WD`). Verify AP beacons stream into a local WiGLE 1.4 `.csv`, press `STOP`, and confirm the file appears in **Captures** and `Downloads/FIELDHUB/`.
4. **Local OUI Lookup & Protected IoT Guardrail**: Run `scanall` + `stopscan`, open the **MACs** category, tap **Refresh**, inspect resolved Vendor/Model entries, and toggle **Protect IoT** on your own IoT sensors (or import a GitHub OUI CSV via **Import OUI CSV**). Confirm `[PROT]` appears on both Heltec OLED (`MAC Lookup`) and Android.
5. **Conflict-Free `/portals/` Workflow**: Open **Portals**, select `/portals/lab_status.html` (or upload your own `.html` from phone), set an authorized lab AP SSID, tap **Start Portal**, verify connectivity, tap **Stop Portal**, and immediately run `scanall` to confirm zero Wi-Fi conflicts.
6. **BT Auto-Resume & 915 MHz LoRa**: Test `sniffbt -t flock --dur 30` for BLE auto-pause/auto-resume. **Attach a 915 MHz antenna first** before enabling LoRa on **LoRa RNS**.
