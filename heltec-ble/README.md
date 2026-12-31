<p align="center">
  <img src="../assets/banner-fieldhub-marauder.jpg" alt="FIELDHUB Marauder FHM v0.4.0 Banner" width="100%" />
</p>

# FIELDHUB Marauder (FHM v0.4.0) — Heltec WiFi LoRa 32 V4.3 R2 + Android BLE Companion

A single-board, headless FIELDHUB build that ports the full **CYD ESP32 Marauder** feature set directly onto the **Heltec WiFi LoRa 32 V4.3 R2** (`ESP32-S3R2`, 16 MB flash, 2 MB QSPI PSRAM, SX1262 + KCT8103L FEM) with **915 MHz US band Reticulum LoRa**, **onboard SH1.25-8P GNSS**, **internal 7.875 MB LittleFS capture storage**, and a full **Android Studio (Gradle)** BLE companion app.

> **Use only on networks, spectrum, and devices you own or have explicit permission to assess.**
>
> **RF Hardware Safety:** Always attach a 915 MHz LoRa antenna before enabling the LoRa radio. The radio ships **OFF by default** in NVS, and SX1262 drive power is capped at `+10 dBm` because the KCT8103L front-end PA adds gain on top.

---

## Feature Parity with CYD + Standalone Upgrades

> **Full CLI & Tool Syntax Manual:** See [MARAUDER_MANUAL.md](MARAUDER_MANUAL.md) for complete command definitions, flags, and syntax for every Marauder and `fh` control function.

- **Full Marauder Engine (`MARAUDER_HELTEC_BLE`)**: Wi-Fi AP/station scanning, beacon/probe/raw/deauth/PMKID/SAE/Pwnagotchi/PineScan/MultiSSID sniffing, MAC tracking, RemoteID drone receiver, Wi-Fi CSI Motion Monitor (`csimotion`), Foxhunt RSSI tracking (`foxhunt`), Recon Mission (`recon`), Evil Portal (`evilportal`), target lists, geofences, settings, and full CLI.
- **Bluetooth & Surveillance Detection with Auto-Resume (`HAS_BT` + `HAS_NIMBLE_2`)**: `sniffbt -t flock` (Flock Safety / ALPR camera detector, also on the standalone OLED PRG menu), `airtag`, `flipper`, `meta`, `ibeacon`, `sniffskim`, `remoteid scan`, and `recon ble` automatically notify the Android app, cleanly suspend the phone BLE GATT link, buffer detections in an 8 KB console ring buffer, run for a configurable timer (`fh bt_timer <sec>`, default 45 s, or per-command `--dur <sec>`), and automatically resume BLE advertising so the phone reconnects and receives buffered detections. Holding the PRG button for 5 s stops any active scan immediately.
- **Reticulum 915 MHz US LoRa (`net.h` / `net.cpp`)**: `microReticulum` + `RadioLib` on SX1262 + KCT8103L FEM (902–928 MHz US ISM band, default 915.0 MHz, BW 125 kHz, SF 8, CR 5, 2 dBm) plus optional Wi-Fi STA UDP bridging that automatically yields whenever Marauder owns the Wi-Fi radio.
- **Internal 16 MB Flash Captures (`HAS_FLASH_SD`)**: Custom `partitions.csv` allocates `7.875 MB` to LittleFS (`spiffs` subtype) aliased cleanly to Marauder's `SD` storage layer for `.pcap`, `.csv`, and wardrive files. Captures browse and download to Android `Downloads/FIELDHUB/` over the BLE `DATA` characteristic with live progress and CRC32 verification.
- **Onboard GNSS (`HAS_GPS`)**: Powers and reads a GNSS module plugged into the Heltec V4.3 R2's SH1.25-8P GNSS socket (`GPIO 39/38/34/40/42/41`).
- **Battery, OLED, PRG Button, LED & Macros**: Switched ADC battery reading (`GPIO 37` + `GPIO 1`), 5-line OLED dashboard, single-button PRG menu (short press = next, hold 0.65 s = select, hold 5 s = stop scan + home), white status LED (`GPIO 35`), and 6 NVS-backed macros supporting `wait <ms>`.
- **Dual Console Routing (`cli_io.h`)**: Thread-safe spinlock ring buffers mirror Marauder CLI output simultaneously to the BLE `CONSOLE` characteristic and USB-C CDC Serial, with deferred Core-1 notifications so Core-0 Wi-Fi/BT callbacks never deadlock NimBLE.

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
| `nvs` | data | nvs | `0x9000` | 20 KB | Radio config, Reticulum identity key, macros, BT timer |
| `otadata` | data | ota | `0xe000` | 8 KB | OTA slot metadata |
| `app0` | app | ota_0 | `0x10000` | **4 MB** | Main firmware (Marauder + microReticulum + BLE) |
| `app1` | app | ota_1 | `0x410000` | **4 MB** | Secondary OTA slot |
| `spiffs` | data | spiffs | `0x810000` | **7.875 MB** | LittleFS (`settings.json`, captures, microReticulum stores) |
| `coredump` | data | coredump | `0xFF0000` | 64 KB | Crash diagnostics |

---

## BLE GATT & `fh` Control Protocol

Advertising name: **`FIELDHUB`** (MTU 247)

| Characteristic | UUID | Properties | Purpose |
|---|---|---|---|
| Service | `7f1d0001-5b7a-4c2e-9a3e-2f6c1d8a4b10` | Primary | FIELDHUB BLE service |
| `CMD` | `7f1d0002-5b7a-4c2e-9a3e-2f6c1d8a4b10` | Write / Write NR | Newline-terminated Marauder CLI or `fh` / `@fh` control commands |
| `CTRL` | `7f1d0003-5b7a-4c2e-9a3e-2f6c1d8a4b10` | Notify | Structured JSON lines (`@FH:STATUS:`, `@FH:NET:`, `@FH:FILES:`, `@FH:MACROS:`, `@FH:DL_META:`, `@FH:DL_DONE:`, `@FH:EVENT:`, `@FH:ACK:`, `@FH:ERR:`) |
| `CONSOLE` | `7f1d0004-5b7a-4c2e-9a3e-2f6c1d8a4b10` | Notify | Live Marauder terminal output (mirrored to USB-C CDC) |
| `DATA` | `7f1d0005-5b7a-4c2e-9a3e-2f6c1d8a4b10` | Notify | Binary file download chunks: `[uint32_t offset LE][<=200 bytes payload]` |

Supported control commands (usable over BLE `CMD` or USB-C Serial):

- `fh status` — emit full telemetry JSON (battery, GPS, heap, PSRAM, LittleFS, scan state, BT timer, Reticulum summary, Wi-Fi IP)
- `fh net` — emit Reticulum state, node hash, radio config, discovered peers, and recent messages
- `fh announce` — broadcast a Reticulum node announce
- `fh send <32-hex-hash> <text>` — send an encrypted Reticulum message with delivery receipt
- `fh radio <0|1> <freq> <bw> <sf> <cr> <pwr> [udp:0|1]` — validate, persist to NVS, and reboot to apply radio config
- `fh files` / `fh dl <path>` / `fh dl_cancel` / `fh rm <path>` — browse, CRC32-stream, cancel, or delete LittleFS capture files
- `fh macros` / `fh macro_set <0-5> <name>|<cmds with \n>` / `fh macro_run <0-5>` — manage and execute NVS macros
- `fh bt_timer <0-3600>` — set default BT scan auto-stop timeout in seconds (`0` = manual PRG 5 s hold)
- `fh wifi_join <ssid>|<pass>` / `fh wifi_off` — optional Wi-Fi STA connection for Reticulum UDP
- `fh stop` — abort macros/downloads and issue `stopscan`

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

### App Tabs

1. **Console**: Phone-GPS Wardriving quick-start banner (with live logged-AP and GPS accuracy counters), live Marauder terminal, categorized Wi-Fi / BT / Info quick-scan chips, BT auto-resume timer picker, 6 editable NVS macros (tap to run, long-press to edit), and raw command input.
2. **LoRa RNS**: Reticulum node status & copyable hash, Announce button, tap-to-select peer list, messaging with delivery receipts, and 915 MHz US band SX1262 + KCT8103L radio settings form.
3. **Captures**: **Phone-local storage primary** — lists all locally logged WiGLE 1.4 wardrive `.csv` files, timestamped network scan `.log` files, and pulled `.pcap` captures (also exported to `Downloads/FIELDHUB/`) with View, Share, and Delete. Routine scans keep Heltec `SavePCAP` disabled so Heltec flash is unused; high-bandwidth packet captures (`sniffraw`, `sniffpmkid`, `sniffdeauth`, `sniffpwn`, `sniffsae`) temporarily use Heltec's RAM buffer and auto-pull + wipe on `STOP`.
4. **System / GPS**: **Phone GPS primary** (1 Hz `LocationManager` + `GnssStatus` + location foreground service so wardriving keeps logging with the screen off — no external GPS module required on Heltec), Copy Coords, Open in Maps, Heltec hardware telemetry (battery %, mV, heap, PSRAM, uptime, optional external GNSS), and optional Wi-Fi STA join/off for Reticulum UDP.

---

## Hardware Bring-Up Checklist

1. **Flash & Boot**: Flash `FIELDHUB_Heltec_merged_0x0.bin` at `0x0`. Confirm the 5-line OLED dashboard appears (`BLE: ready`, battery %, GPS status, `RNS off`) and USB-C CDC prints boot diagnostics at `115200` baud.
2. **BLE Link**: Install and open the Android app, grant Nearby Devices permissions, and confirm `BLE OK` turns green with live status bar telemetry. The app automatically sets `SavePCAP disable` on Heltec so routine scans log only on the phone.
3. **Phone-GPS Wardriving**: Tap **Start Wardrive (Phone GPS)** on the Console or System/GPS tab (grant Fine Location when prompted). Verify AP beacons stream into a local WiGLE 1.4 `.csv` with live phone GPS coordinates, press `STOP`, and confirm the deduplicated `.csv` appears in **Captures** and `Downloads/FIELDHUB/`.
4. **Packet Capture Auto-Pull**: Run `sniffpmkid` or `sniffraw`, then press `STOP`. Confirm the app pulls the temporary `.pcap` from Heltec over BLE with CRC32 verification, saves it locally + `Downloads/FIELDHUB/`, and wipes the temp file from Heltec.
5. **BT Auto-Resume**: Tap `sniffbt -t 30` (or `sniffairtag`). Confirm the phone shows `BT Scan`, waits ~30 s while the Heltec scans, and automatically reconnects when the timer expires (or immediately when holding PRG for 5 s).
6. **915 MHz LoRa Reticulum**: **Attach the 915 MHz antenna first**, enable LoRa on the **LoRa RNS** tab, save & reboot, and test Announce + two-way messaging against a second node or `tools/rns_peer.py --lora`.
