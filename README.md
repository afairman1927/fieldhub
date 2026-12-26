# FIELDHUB

Two-board portable field assessment and comms platform.

- **cyd/** - ESP32-2432S028 (headless): ESP32 Marauder with a FieldLink UART layer for capture, GPS and SD.
  Based on [ESP32 Marauder](https://github.com/justcallmekoko/ESP32Marauder) (see `cyd/LICENSE`).
- **heltec/** - Heltec WiFi LoRa 32 V4.3 R2: web console, OLED, and Reticulum over Wi-Fi and LoRa.
  `heltec/libraries/` holds patched copies of microReticulum and microStore by attermann (their licenses apply).
- **tools/rns_peer.py** - PC test peer for Reticulum.

Wiring and first-test steps are in `cyd/README.txt`. Web app, Reticulum and build notes are in `heltec/README.txt`.

## Status
Firmware compiles. **ALWAYS test your hardware connections** Reticulum messaging was tested on a computer between the ESP32 library and Python Reticulum 1.6.2. BLE, target filtering and event/health registries are not built. Further exploration and development in regards to Reticulum is needed, as well as any other comparable LoRa client.

Change the default Wi-Fi password in `heltec/FIELDHUB_Heltec/FIELDHUB_Heltec.ino` before real use.
