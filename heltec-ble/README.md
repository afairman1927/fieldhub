# FIELDHUB Heltec-BLE (standalone)

A second-generation FIELDHUB build that drops the CYD entirely. The
`heltec/` design in this repo is a two-board setup: a CYD ESP32 running
the Marauder scan engine, linked over a dual-UART "FieldLink" to a
Heltec WiFi LoRa 32 V4.3 for comms/display/LoRa. That UART link never
got reliable bytes through on real hardware (traced to a wiring/board
orientation fault, not firmware), which was the trigger to simplify:
one board, no inter-board link to debug.

## What this is

The user's own custom Marauder build (WiFi scanning, GPS, buffer,
settings — all byte-for-byte the same engine) ported to run directly
on the Heltec V4.3 (ESP32-S3), with:

- A new board target, `MARAUDER_HELTEC_BLE`, added to `configs.h`
  (cloned from the existing headless `MARAUDER_CYD_2USB` profile).
- The CYD's touchscreen UI replaced by a BLE link to an Android phone:
  a NimBLE GATT server exposes a `CMD` (write) characteristic and a
  `CONSOLE` (notify) characteristic, bridged to Marauder's existing
  `CommandLine`/CLI so the exact same command set (`scanall`,
  `stopscan`, `help`, etc.) works from the phone.
- The OLED + single PRG button on the Heltec still work standalone,
  with the original timing contract (short press = next, hold 0.65 s
  = select, hold 5 s = stop scan + home) — see `fieldhub_heltec_ui.h`.

### Why BLE instead of the core's own `<BLEDevice.h>`

Marauder's `WiFiScan.h` already pulls in NimBLE-Arduino for its own
BT-tracker features (AirTag/FindMy/etc.), gated behind `HAS_BT`. The
new board profile deliberately leaves `HAS_BT`/`HAS_NIMBLE_2`
undefined, so that code compiles out entirely and the phone-link BLE
server (`fieldhub_heltec_ui.h`, `cli_io.h`) is the only thing using
NimBLE on this board — no class/stack collision.

### CLI bridge

`CommandLine.cpp`'s ~280 `Serial.*` calls are hardwired to the global
Arduino `Serial`. Rather than rewrite them, a translation-unit-scoped
`#define Serial cliIO` / `#undef Serial` pair (only in that one file)
redirects them to `CliIO`, a small `Stream` subclass that pipes bytes
to/from the BLE characteristics. No other file is affected.

## Status

- [x] WiFi scanning engine, GPS, buffer/settings ported unmodified.
- [x] BLE console bridge (CMD write / CONSOLE notify) + OLED/button menu.
- [x] Compiles clean for `esp32:esp32:esp32s3` (CDC on boot, 16 MB
      flash, PSRAM, `app3M_fat9M_16MB` partition scheme) — see
      `esp32_marauder_heltec/`.
- [x] Flashed and booting on real hardware (no boot panic over
      USB-CDC); hardware test of the full WiFi-scan + BLE-console
      loop (phone app in `android/`) still pending.
- [ ] Reticulum (planned next: reuse `heltec/FIELDHUB_Heltec/net.cpp`
      and `net.h` as-is — the LoRa radio is separate hardware from
      WiFi/BLE, lower risk than the scanning port).
- [ ] Bluetooth scanning tools (last — BT scanning fights the BLE
      phone link for the radio; agreed behavior is to drop the phone
      link during a BT scan and reconnect after, same as a WiFi
      sniff).

## Layout

- `esp32_marauder_heltec/` — the firmware sketch. `libraries/` holds
  the exact library versions it was built against (NimBLE-Arduino
  2.3.2, U8g2, MicroNMEA, ArduinoJson, ESPAsyncWebServer, AsyncTCP,
  etc.) so the build is reproducible without hunting versions down.
- `android/` — the phone-side console app (`MainActivity.java` +
  manifest + a Gradle-free build script using raw SDK tools). Scans
  for the `FIELDHUB` BLE service, connects, and gives a plain text
  box to send any CLI command and see the live output.

## Build

```
arduino-cli compile --fqbn esp32:esp32:esp32s3:CDCOnBoot=cdc,FlashSize=16M,PSRAM=enabled,PartitionScheme=app3M_fat9M_16MB ^
  --library esp32_marauder_heltec\libraries\<each lib> ^
  --library <path to U8g2> ^
  esp32_marauder_heltec
```

(`--library` per folder, not a single `--libraries` directory, to
avoid pulling in a different U8g2/ArduinoJson version from elsewhere
on the build machine.)
