<p align="center">
  <img src="assets/banner-fieldhub-marauder.jpg" alt="FIELDHUB Marauder FHM v0.4.0 Banner" width="100%" />
</p>

# FIELDHUB Marauder (`FHM v3.1.4`)

A **single-board, headless ESP32 Marauder field operations, RF diagnostics, global Flock/ALPR/LPRD proximity alarm, Non-Root Android Cell Guard (Armed Zone + Drive-By + `LOCK TOWER` Watchdog), CANBus listener, and 915 MHz Reticulum LoRa platform** built for the **Heltec WiFi LoRa 32 V4.3 R2** (`ESP32-S3R2`), protected by a **random 4-digit OLED Pairing PIN on every boot** and paired **continuously over BLE** (using **ESP32-S3 Concurrent NimBLE Peripheral + Observer** so Bluetooth scans stream live with **zero BLE disconnects** and **zero SoftAP switches**) to its **OLED turquoise-cyan Matrix `ProFont` Android companion app** featuring a **Flipper-Zero-style interactive Heltec V4.3 R2 board widget** with **full bidirectional OLED <-> Android synchronization**.

No second board, no inter-board UART wiring, and no external GPS module required. Power on the Heltec, open the app on your Android phone, enter the 4-digit PIN displayed on the Heltec OLED, and you are securely linked — or run **Cell Guard** standalone in the background directly on your Android phone with zero extra hardware.

> **Authorized Use Only:** Use RF monitoring, network discovery, CANBus listening, and lab assessment tools strictly on networks, vehicles, spectrum, and devices you own or have explicit permission to assess.
>
> **RF Hardware Safety:** Always attach a **915 MHz LoRa antenna** before enabling LoRa TX. The LoRa radio ships **OFF by default** in NVS, and SX1262 drive power is capped at `+10 dBm` because the onboard KCT8103L PA adds gain on top.
>
> **CANBus Electrical Safety:** Always wire automotive or bench CANH/CANL lines through a **3.3 V CAN transceiver** (`SN65HVD230` or `TJA1051T/3`) to Header J3 **`GPIO 4` (`TX`)** and **`GPIO 6` (`RX`)** — never connect raw differential CANH/CANL directly to ESP32-S3 GPIO pins. The TWAI CANBus driver stays **completely dormant/uninstalled at boot** until manually started.

---

## What's New in `v3.1.4`

- **Non-Root Android Cell Guard — Armed Learned Zones, Transient Drive-By Detection & `LOCK TOWER` Watchdog (`CellSentinelEngine.java` + `CellSentinelDialog.java`)**:
  - **Armed Learned Zones (`Learn 15m` → `Arm Zone`)**: Passively records every legitimate serving Cell ID (`CID`) **and** neighbor `PCI/ARFCN` across all 4G/5G bands in your Home/Work area, then arms the zone so known local sectors stay quiet while any **brand-new unseen serving `CID` (`+55/+70`)** or **strong unseen neighbor `PCI > -82 dBm` (`+40/+65`)** immediately fires a heads-up alert with a 1-tap **`Approve Cell`** action.
  - **Transient "Drive-By" Cell Escalation (`+75 CRITICAL`)**: Tracks unapproved cells appearing strongly (`> -82 dBm` or capturing your phone) while stationary and immediately escalates to **`TRANSIENT DRIVE-BY CELL`** if the cell vanishes within 5 minutes, pinning its GPS coordinates onto your **Map Atlas** as `CellAlert`.
  - **`LOCK TOWER` Watchdog + 1-Tap `Airplane Cutoff`**: Pins your currently connected trusted tower (`CID`/`PCI`/`TAC`/`RAT`) with **`Strict Lock`** (or same-zone band allowance). The millisecond your modem switches off that pinned tower, Cell Guard fires **`LOCKED TOWER BREACH! (+80)`** with a **1-tap `Cutoff (Airplane Mode)`** button on the dialog, banner, and Android notification. *(Non-root note: standard Android does not allow third-party APKs to hardware-block baseband handovers without root, so `LOCK TOWER` operates as an instant handover-breach watchdog paired with 1-tap Airplane Mode cutoff.)*
  - **Calibrated Zero-Spam Background Engine**: Includes US multi-PLMN/MVNO carrier-group matching (AT&T/FirstNet, T-Mobile/Sprint, Verizon, Dish/Boost), RRC-idle & 5G NSA stabilization, **5-minute per-incident notification deduplication**, offline **OpenCelliD / BeaconDB CSV** import, Android **2G Settings** & **Battery Unrestricted** shortcuts, WiGLE CSV logging (`Downloads/FIELDHUB`), `Cell`/`CellAlert` Map pins (KML/GPX/CSV), and optional `fh ui_toast` relay to the Heltec OLED when BLE is linked.

## What's Included from `v3.1.1`

- **OLED Turquoise-Cyan Matrix Theme + Authentic Heltec `ProFont` + Custom Logo**:
  - Redesigned the Android companion app in glowing SSD1306 **turquoise-cyan (`#00E5FF` / `#18FFFF`) on pure black (`#000000`)** using the exact Heltec OLED **`ProFont`** typeface (`res/font/profont.ttf`, matching `u8g2_font_profont22_tr`) and a custom OLED cyan FIELDHUB logo/launcher icon.
- **Flipper-Zero-Style Interactive Heltec V4.3 R2 Board + Live OLED Widget (`HeltecBoardView.java`)**:
  - Renders an illustrated dark-PCB Heltec V4.3 R2 board (915 MHz SMA stub, USB-C bezel, gold GPIO header rails highlighting J3 `Pin 4`/`Pin 6` during `CANBus`, live/strobing status LED, swipeable turquoise-cyan 128×64 OLED glass with icon-above-word carousel, tactile `PRG` & `↩` buttons, and a one-tap **`SLIM` / `BOARD`** toggle).
  - Swiping or tapping the virtual Heltec switches categories on both the physical Heltec OLED and the expanded APK tool decks in lockstep — and pressing the Heltec's physical `PRG` button mirrors straight back to the phone.
- **Fixed Heltec OLED Boot Animation + All-at-Once `AUTOMATION` Wipe (`fh_oled_carousel.cpp`)**:
  - Rewrote the `2FA` + `utomation` two-hit collision physics so `'2'` and `'F'` knock cleanly off the left edge with **zero character overlap, jumps, or garbled pixels**.
  - Upgraded the `Automation -> AUTOMATION` uppercase wipe to animate **all 9 lowercase letters simultaneously** in one fast, crisp 12-frame alternating vertical pass.
- **Power-User Android Modules**:
  - **Multi-Session Regional Wardrive Atlas (`AtlasManager.java` + upgraded `MapFragment.java`)**: Merge unlimited wardrive `.csv` sessions into persistent named town/city/state Atlases with automatic MAC deduplication, strongest-RSSI GPS fixes, offline 46.5k IEEE OUI vendor + **`FLOCK` highlight pins**, 4 free Leaflet layers (**`OLED Cyan`**, **`Street OSM`**, **`Satellite`**, **`Offline Radar`** — no native Maps SDK), `L.canvas()` rendering, live search, and **KML / GPX / Merged WiGLE CSV** export.
  - **Built-In `.pcap` Packet Viewer & Hex Inspector (`PacketViewerDialog.java`)**: Pure-Java `libpcap` + IEEE 802.11 / RadioTap frame decoder with **EAPOL 4-Way Handshake (M1–M4 + PMKID)** tags, Beacons/Probes/Deauths/Data filters, offline IEEE OUI resolution, and tap-to-inspect **Hex + ASCII payload dump** accessible from **Captures** and the **WiFi** deck.
  - **Full Live `CANBus` Monitor & OBD-II Analyzer (`CanBusMonitorDialog.java`)**: One-word **`CANBus`** branding everywhere, live scrolling arbitration-ID table with **SavvyCAN-style per-byte diff highlighting**, per-ID cycle timing (`dtMs` / Hz), 5-gauge live **OBD-II dashboard** (RPM, mph/km/h, Coolant °F/°C, Throttle %, Load %), bitrate selectors, single-ID filter, and one-tap **SocketCAN `candump` (.log) & SavvyCAN (.csv)** export.
- **Built on `v3.0.1` Worldwide Flock/ALPR/LPRD Alarm + 46.5k Offline IEEE OUI + Concurrent NimBLE**:
  - Keeps passive always-on worldwide stationary & patrol-car **FLOCK / ALPR / LPRD proximity alarming** (~9 Hz LED strobe, flashing OLED, repeating radar SFX + haptics, `MUTE LED+SFX` keeping OLED active, 10 s repeating auto-clear, `fh flock_test`), 46,521-entry offline IEEE OUI DB, concurrent zero-disconnect NimBLE scanning, 4-digit OLED Pairing Lock PIN, and 915 MHz Reticulum LoRa.

---

## Core Platform Capabilities

- **Animated Icon OLED Carousel (9 Categories)**: Smooth right-to-left 24×24 monochrome icon + label transitions across **`WarDriver`**, **`WiFi`**, **`Bluetooth`**, **`Portals`**, **`LoRa RNS`**, **`MAC Lookup`**, **`Macros`**, **`CANBus`**, and **`System`**, mirrored bidirectionally with the Flipper-style **Interactive Heltec V4.3 R2 Board Widget**.
- **Offline 46.5k IEEE + Local Heltec OUI Database & Protected IoT Guardrail**: Instant 46,521-entry offline IEEE OUI lookup in Android + expanded Heltec `PROGMEM` OUI table + LittleFS `/oui_db.csv` + `/protected_macs.txt` guardrail marking owned IoT sensors `[PROTECTED]` across both OLED and Android.
- **Conflict-Free Captive Portal & `/portals/` Directory**: Dedicated LittleFS `/portals/` folder seeded with a benign `/portals/lab_status.html` connectivity check, phone-to-Heltec `.html` BLE uploader, and automatic Wi-Fi/CSI/Recon/Reticulum-UDP handoff on start/stop.
- **Phone-GPS WiGLE 1.4 Wardriving & Multi-Session Regional Atlases**: Automatic BLE auto-linking, 1 Hz Android GPS foreground service paired with Heltec `sniffbeacon`, phone-local `.csv`/`.json`/`.log`/`.pcap` storage (`Downloads/FIELDHUB/`), persistent town/city/state Atlases, and RAM double-buffered auto-pulled PCAP captures.
- **915 MHz US Band Reticulum LoRa**: `microReticulum` + `RadioLib` on SX1262 + KCT8103L FEM (`902–928 MHz`, default `915.0 MHz`, BW `125 kHz`, SF `8`, CR `5`, `2 dBm`), plus optional Wi-Fi STA UDP bridging.

---

## Quick Start (Prebuilt Release)

Download the latest release assets from **[GitHub Releases](https://github.com/afairman1927/fieldhub/releases)**:

1. **Flash the Heltec WiFi LoRa 32 V4.3 R2** at offset `0x0` (put board into flash/bootloader mode via USB-C):
   ```powershell
   esptool --chip esp32s3 --baud 921600 write_flash 0x0 FIELDHUB_Heltec_merged_0x0.bin
   ```
   *(Or flash directly from Chrome/Edge using [esptool-js](https://espressif.github.io/esptool-js/) at address `0x0`.)*
2. **Install the Android Companion App**: Install `FIELDHUB-v3.1.1-android.apk` on Android 12+ (API 31+) and grant **Nearby Devices** and **Fine Location** permissions.
3. **Power On & Pair with 4-Digit OLED PIN**: Watch the crisp `2FA -> AUTOMATION` OLED boot animation finish into the **`PAIRING LOCK`** screen showing a random 4-digit PIN, open the **FIELDHUB** app, enter the 4-digit code when prompted, and confirm **`BLE OK`** glows aqua with the **Flipper-style Heltec Board Widget** synced in real time.
4. **Explore Power Tools**: Swipe the virtual Heltec OLED across categories, tap **`PCAP Viewer`** (WiFi deck or Captures), open **`Live CANBus Monitor`** (`CANBus` deck), or build a multi-session map in **Map -> `+ Merge Atlas`**.
5. **Enable LoRa (Optional)**: Attach a **915 MHz LoRa antenna first**, then open **LoRa RNS** to enable the radio and save/reboot.

---

## Android Companion Application

<p align="center">
  <img src="assets/banner-android-app.jpg" alt="FIELDHUB Marauder Android Application Banner" width="100%" />
</p>

Built as a native Android Studio Gradle project (`heltec-ble/android/`, `minSdk 31`, `targetSdk 35`, Java 17) in an **OLED turquoise-cyan on black Matrix `ProFont`** theme with a custom OLED logo header, persistent connection/PIN + **`SLIM`/`BOARD`** + **`STOP`** bar, **Flipper-style Interactive Heltec V4.3 R2 Board Widget** (`<` / `OK` / `>` / `↩` controls), and **5 tabs**:

| Tab | What It Does |
|---|---|
| **Console** | Animated right-to-left icon+word Category Carousel (**`WarDriver`**, **`WiFi`**, **`Bluetooth`**, **`Portals`**, **`MACs`**, **`Macros`**, **`CANBus`**), built-in **`PCAP Viewer`**, **`Live CANBus Monitor`** (byte-diff table + 5 OBD-II gauges + `candump`/SavvyCAN export), `Results (N)` last-10 paged target picker, searchable CLI **`Help`** browser, **Field Profiles**, 2.4 GHz 13-channel congestion chart, Haptic Geiger Foxhunt bar, live zero-disconnect concurrent BT/Flock/RemoteID scanner launcher, target-filtered `ProFont` OLED console, and raw CLI input |
| **Map** | **Multi-Session Regional Wardrive Atlas** — tap **`+ Merge Atlas`** to merge unlimited wardrive CSV sessions into persistent town/city/state Atlases with MAC deduplication and 46.5k IEEE OUI / `FLOCK` tagging, switch between 4 free Leaflet layers (**`OLED Cyan`**, **`Street OSM`**, **`Satellite`**, **`Offline Radar`**), search SSID/MAC/Vendor, filter by category, track live Phone GPS, and export **KML / GPX / Merged WiGLE CSV** |
| **LoRa RNS** | 915 MHz Reticulum node status & copyable 32-hex hash, Announce (mirrored to OLED), tap-to-select peers, encrypted messaging with receipts, **Off-Grid LoRa Sentry** toggle & peer hash, **Watchlist** manager, and SX1262 + KCT8103L radio configuration |
| **Captures** | Phone-local file manager for WiGLE 1.4 `.csv` (with **Map** plot), saved post-scan **`.json`** snapshots (**Inspect** 5/page viewer), pulled **`.pcap`** captures (one-tap **`Inspect PCAP`** packet & hex viewer), `.log`, `.kml`/`.gpx`/`.zip`, and `CANBus` `candump`/SavvyCAN logs, plus **Share Session ZIP** |
| **System / GPS** | Live **Phone GPS** lock/satellites/coordinates/speed, Copy Coords, Open in Maps, **Stealth OLED** toggle, **Field Profiles**, live scanner/`CANBus`/BT/Sentry/Low-Battery watchdog status, Heltec telemetry (battery %, mV, heap, PSRAM, uptime), and optional Wi-Fi STA join/off |

---

## Hardware & On-Board Controls

### Required Hardware
- **Heltec WiFi LoRa 32 V4.3 R2** (`ESP32-S3R2`, 16 MB flash, 2 MB QSPI PSRAM, SX1262 + KCT8103L FEM)
- **915 MHz LoRa antenna** (required before enabling LoRa TX)
- **Android 12+ phone** (API 31+) with Bluetooth LE
- *(Optional for CANBus)* 3.3 V CAN transceiver (`SN65HVD230` or `TJA1051T/3`) wired to Header J3 `GPIO 4` / `GPIO 6` for vehicle OBD-II or **CANable 2.0**

### Heltec V4.3 R2 Pin Map

| Subsystem | Signal | ESP32-S3 GPIO | Notes |
|---|---|---:|---|
| **SX1262 LoRa** | NSS / SCK / MOSI / MISO | `8 / 9 / 10 / 11` | Dedicated SPI bus |
| **SX1262 LoRa** | RST / BUSY / DIO1 | `12 / 13 / 14` | DIO2 auto RF switch (`PA_CPS`) |
| **KCT8103L FEM** | `VFEM_Ctrl` / `PA_CSD` / `PA_CTX` | `7 / 2 / 5` | `PA_CTX`: HIGH = TX PA, LOW = RX LNA |
| **SSD1306 OLED** | SDA / SCL / RST / `Vext` | `17 / 18 / 21 / 36` | `Vext` active LOW |
| **CANBus (TWAI)** | `CAN_TX` (via XCVR to `CANH`) / `CAN_RX` (via XCVR to `CANL`) | **`4` / `6`** | Header J3 rail; requires 3.3 V transceiver (`SN65HVD230`/`TJA1051T/3`); GNSS pins untouched |
| **Battery ADC** | `VBAT_ADC` / `ADC_Ctrl` | `1 / 37` | Switched 4.9x voltage divider |
| **UI / Status** | PRG Button / White LED | `0 / 35` | PRG active LOW; LED toggled by `EnableLED` |
| **Optional GNSS** | `RX / TX / EN / WAKE / RST / PPS` | `39 / 38 / 34 / 40 / 42 / 41` | Optional SH1.25-8P socket (not needed when using Phone GPS) |

### Heltec PRG Button Controls

| Action | Behavior |
|---|---|
| **Short press (< 0.6 s)** | Wake Status screen into menu (or wake Stealth OLED), or slide right-to-left to next category / submenu item (mirrored live to Android APK) |
| **Hold 0.6 s – 2.4 s, release** | Open highlighted category submenu, execute highlighted tool/macro, view `CANBus` pinout, select portal HTML, or toggle Protected IoT MAC |
| **Hold 2.4 s – 5 s** | Back out of current submenu to top-level categories |
| **Hold 5 s** | Emergency stop all active scans, `CANBus` driver, portals, macros, and downloads & immediately resume phone BLE |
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

Send `@status` (or `status?`) over Reticulum from a remote node and FIELDHUB automatically replies with compact live battery, active scan, AP/BT/4-of-4 Auth, `CANBus`, and LoRa telemetry. A Python test peer (`tools/rns_peer.py`) is included for testing against a PC over Wi-Fi UDP or an RNode (`python tools/rns_peer.py --lora COMx`).

---

## Manuals & Repository Structure

| Path | Description |
|---|---|
| [`heltec-ble/MARAUDER_MANUAL.md`](heltec-ble/MARAUDER_MANUAL.md) | **Complete CLI & Tool Reference Manual** — every Marauder command, flag, setting key, `fh` control command, `CANBus` pinout/syntax, and Sentry/Watchlist reference |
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
