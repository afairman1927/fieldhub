<p align="center">
  <img src="assets/banner-fieldhub-marauder.jpg" alt="FIELDHUB Marauder FHM v0.4.0 Banner" width="100%" />
</p>

# FIELDHUB Marauder (FHM v0.4.0)

Portable field operations, wireless auditing, and Reticulum 915 MHz LoRa communications platform — featuring the standalone **Heltec WiFi LoRa 32 V4.3 R2** build with an **Android BLE Companion App** (`heltec-ble/`), alongside the original two-board CYD + Heltec architecture (`cyd/`, `heltec/`).

Use it only on networks and devices you own or have permission to assess.

## Status

Standalone Heltec V4.3 R2 firmware (`heltec-ble/esp32_marauder_heltec/`) and Android Studio companion app (`heltec-ble/android/`, `FHM v0.4.0`) compile cleanly with full CYD feature parity, Phone-GPS WiGLE 1.4 wardriving, phone-local logging, Flock/tracker detection, CSI Motion, and 915 MHz US band Reticulum LoRa. **ALWAYS test your hardware connections** and attach a **915 MHz LoRa antenna** before enabling LoRa TX.

<p align="center">
  <img src="assets/banner-android-app.jpg" alt="FIELDHUB Marauder FHM v0.4.0 Android Application Banner" width="100%" />
</p>

## Contents

| Folder | What it is |
|---|---|
| `heltec-ble/` | **Standalone Heltec WiFi LoRa 32 V4.3 R2** build: full Marauder Wi-Fi/BT/Flock/CSI engine, 915 MHz US Reticulum LoRa, BLE bridge, and Android Studio companion app (see [heltec-ble/README.md](heltec-ble/README.md) and [MARAUDER_MANUAL.md](heltec-ble/MARAUDER_MANUAL.md)) |
| `cyd/` | Legacy two-board CYD ESP32-2432S028 firmware: ESP32 Marauder plus the FieldLink UART layer |
| `heltec/` | Legacy two-board Heltec WiFi LoRa 32 V4.3 R2 firmware: web console, OLED, Reticulum |
| `heltec/libraries/` | Patched microReticulum and microStore (shared with `heltec-ble/`) |
| `tools/rns_peer.py` | PC test peer for Reticulum |

## Hardware

- ESP32-2432S028 "CYD", dual-USB version, LCD and touch panel removed, with SD card
- Heltec WiFi LoRa 32 V4.3 **R2** (ESP32-S3R2, 2 MB PSRAM), with LoRa antenna
- NEO-6 type GPS module
- For LoRa testing: a second radio (an RNode, or another Heltec running this firmware)

The exposed display connector pads on the CYD are **not used**. No soldering to them.

## Wiring

All 3.3 V logic. Connect grounds, but do not join the two boards' power rails.

| Signal | CYD | Heltec |
|---|---|---|
| Lane 1, CYD to Heltec | GPIO22 (TX) | GPIO47 (RX) |
| Lane 1, Heltec to CYD | GPIO35 (RX) | GPIO48 (TX) |
| Lane 2, CYD to Heltec | GPIO21 (TX), on P3 | GPIO41 (RX) |
| Lane 2, Heltec to CYD | GPIO27 (RX) | GPIO42 (TX) |
| Ground | GND | GND |

| GPS | CYD |
|---|---|
| TX | GPIO3 (P1) |
| RX (optional) | GPIO1 (P1) |

Heltec GPIO38 and GPIO39 are reserved for a future RP2040 CAN bus add-on.

**Coming from an earlier build?** Remove the old wiring first. GPIO22 and GPIO27 used to carry GPS.

## How it works

**FieldLink** is the link between the boards: two UARTs at 460800 baud, running at the same time.

- The CYD writes to SD first. The SD card is the send queue, so capture never waits on the link.
- Files go across in 1 KB chunks with a CRC32 check, acknowledgement and retry.
- The Heltec holds up to 8 files (about 1.2 MB total) in PSRAM. **They are lost on reboot.** The SD card keeps the originals.
- Deleting a capture on the Heltec does not delete it from the SD card.
- The CYD sends GPS and health status once a second.
- Lost records and SD errors are logged to `/LOSS.LOG`; counters go to `/HEALTH.LOG` once a minute.

## Flashing

Compiled binaries are not stored in this repo. Use the merged images from your build, at offset `0x0`:

| Board | Image | Chip |
|---|---|---|
| CYD | `FIELDHUB_CYD_merged_0x0.bin` | `esp32` |
| Heltec | `FIELDHUB_Heltec_merged_0x0.bin` | `esp32s3` |

```
esptool --chip esp32s3 write_flash 0x0 FIELDHUB_Heltec_merged_0x0.bin
esptool --chip esp32   write_flash 0x0 FIELDHUB_CYD_merged_0x0.bin
```

Unplug the GPS from P1 while flashing the CYD. Flashing a merged image resets saved settings.

## First test, in order

1. Flash both boards with nothing wired between them. Each should boot.
2. Power off. Wire ground and both lanes. Power both.
3. The Heltec OLED should show `L1:up L2:up`.
4. Join Wi-Fi `HELTEC-CONTROL` (password `heltec1234`) and open `http://192.168.4.1`.
5. Connect the GPS and confirm a fix outdoors.
6. Start a passive capture, then download the file from the web page.

## Web console

Works in any browser on PC or Android. On Android, stay connected if it warns about no internet, and turn
mobile data off if the page will not load.

- Live CYD console, quick command buttons and a command line
- CYD, GPS, lane, memory and capture status
- Capture download and delete
- Six macros, one command per line, with `wait <ms>` to pause
- Reticulum peers, messages, announce and radio settings
- Optional home Wi-Fi: then reach it at `http://fieldhub.local` (login `fieldhub`, same password as the AP)

Only these Marauder commands are accepted from the web:
`scanall sniffbeacon sniffprobe sniffraw sniffdeauth sniffbt remoteid wardrive packetcount gpstracker
stopscan channel list info help gps gpsdata nmea gpspoi ls led brightness reboot`

## Heltec button

| Press | Action |
|---|---|
| Short | Next menu item |
| Hold 0.65 to 5 s, then release | Select (run macro or restart) |
| Hold 5 s | Stop scan |

## Reticulum

**Test over Wi-Fi first** (no extra radio needed):

1. Join the PC to `HELTEC-CONTROL`.
2. `pip install rns`
3. `python tools/rns_peer.py`, and allow Python through the firewall.
4. Press **Announce** in the web console. Each side should list the other.
5. PC: `s 1 hello`. Web console: tap `PC-peer`, type, **Send**. Status should reach `delivered`.

**Then LoRa.** Attach the antenna **before** enabling the radio; transmitting without one can damage it.
The radio is off by default. Turn it on under **Radio settings**.

| Setting | Default | Allowed |
|---|---|---|
| Frequency | 915 MHz | 902 to 928 |
| Bandwidth | 125 kHz | 125, 250, 500 |
| Spreading factor | 8 | 7 to 12 |
| Coding rate | 5 | 5 to 8 |
| SX1262 power | 2 dBm | -9 to 10 (the front end adds gain) |

Both ends need identical settings. With an RNode on the PC: `python tools/rns_peer.py --lora COM7`.
You are responsible for operating within your local radio rules.

**Compatibility limits**

- Python Reticulum 1.6 expects announce "stamps" that the ESP32 library does not produce. `rns_peer.py`
  turns that requirement off. Stock Reticulum apps will likely ignore the Heltec.
- No LXMF, so Sideband and NomadNet cannot chat with it.
- Messages are kept in memory only (last 12).

**Library patches** (in `heltec/libraries/`)

1. The known-peers store is now created when relaying is off. Without this the node heard peers but could not message them.
2. LittleFS paths get a leading `/`, which the ESP32 filesystem requires.

## Building from source

**CYD:** ESP32 Dev Module, esp32 core 2.0.10, partition "Minimal SPIFFS", using the Marauder nightly libraries.

**Heltec:** esp32 core 2.0.9, ESP32S3 Dev Module, USB CDC On Boot enabled, 16 MB flash, QSPI PSRAM,
partition "8M with spiffs".

- Libraries: the two in `heltec/libraries/`, plus RadioLib 7.1.2, ArduinoJson 7.4.2, MsgPack 0.4.2,
  ArxContainer, ArxTypeTraits, DebugLog, attermann/Crypto and U8g2
- Compiler flags: `-std=gnu++17 -DMSGPACK_USE_BOOST=OFF -DRNS_USE_FS -DUSTORE_USE_LITTLEFS`

The flags mean the Arduino IDE will not build it with default settings; use `arduino-cli`.

## Troubleshooting

| Symptom | Check |
|---|---|
| `L1:--` or `L2:--` | Common ground, TX to RX crossover, both boards powered |
| CYD "not responding" | Lane 1 wiring and that the CYD booted |
| No GPS fix | Go outdoors; GPS TX goes to CYD GPIO3 |
| PC never lists the Heltec | PC on `HELTEC-CONTROL`, firewall, press Announce |
| No LoRa traffic | Radio on, antennas on, identical settings |

The CYD has no USB serial console while running, because the lanes and GPS use both pin sets. Do not use
Marauder's "set Evil Portal HTML from serial", as that port is now lane 1.

## What's tested

| Item | State |
|---|---|
| Both firmwares compile | Yes |
| FieldLink protocol logic on a computer | Yes |
| ESP32 Reticulum library with Python Reticulum 1.6.2, both directions with receipts | Yes, on a computer |
| Anything on the physical boards | Not yet |

## Not built yet

BLE, live capture forwarding to PC or Android, target filtering, and event and health registries.

## Before real use

Change the default Wi-Fi password (`AP_PASSWORD`) in `heltec/FIELDHUB_Heltec/FIELDHUB_Heltec.ino`.

## Credits

- [ESP32 Marauder](https://github.com/justcallmekoko/ESP32Marauder) by justcallmekoko (see `cyd/LICENSE`)
- [microReticulum](https://github.com/attermann/microReticulum) and [microStore](https://github.com/attermann/microStore) by attermann
- [Reticulum](https://github.com/markqvist/Reticulum) by Mark Qvist
