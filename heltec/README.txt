FIELDHUB Heltec build - 2026-12-26  (CYD firmware is unchanged)

FLASH
  FIELDHUB_Heltec_merged_0x0.bin at offset 0x0 (ESP32-S3, Heltec V4.3 R2).
  This build uses a new partition layout; flashing resets saved macros and settings.
  Web flasher or:  esptool --chip esp32s3 write_flash 0x0 FIELDHUB_Heltec_merged_0x0.bin

WEB APP (PC or Android, nothing to install)
  Join Wi-Fi HELTEC-CONTROL (password heltec1234) and open http://192.168.4.1
  Android: if it complains about no internet, stay connected; turn mobile data off
  if the page will not load.
  Optional: enter your home Wi-Fi at the bottom of the page, then use
  http://fieldhub.local or the address shown (login fieldhub / heltec1234).
  Change AP_PASSWORD in the sketch before using this anywhere public.

RETICULUM TEST, NO EXTRA HARDWARE (over Wi-Fi)
  1. PC joined to HELTEC-CONTROL.   pip install rns
  2. python rns_peer.py        (allow Python through the Windows firewall)
  3. Press Announce in the web app. The PC lists FIELDHUB-xxxx and announces back;
     "PC-peer" then appears in the web app.
  4. PC:  s 1 hello      Web app: tap PC-peer, type, Send.
     Status should change to "delivered".

LORA (needs a second radio: an RNode, or another Heltec with this firmware)
  ATTACH THE ANTENNA FIRST. Web app > Radio settings > Radio on > Save and restart.
  Default 915 MHz, BW 125, SF8, CR5, 2 dBm (the front end adds gain on top).
  Both ends must use identical settings. PC with RNode: python rns_peer.py --lora COM7

KNOWN LIMITS
  - Not tested on hardware: Wi-Fi link, LoRa radio, flash storage, web page.
  - Tested on a computer: the ESP32 Reticulum library <-> Python Reticulum 1.6.2,
    both directions with delivery receipts, using rns_peer.py.
  - Reticulum 1.6 wants announce "stamps" the ESP32 library does not make yet.
    rns_peer.py switches that requirement off. A stock Reticulum app will likely
    ignore the Heltec.
  - No LXMF, so Sideband / NomadNet cannot chat with it.
  - Messages are kept in memory only (last 12).
  - Not built yet: BLE, target filtering, event/health registries.

BUILDING FROM SOURCE (only if you change the code)
  esp32 core 2.0.9. Libraries: the two patched ones in libraries/ (use these, not the
  originals) plus RadioLib 7.1.2, ArduinoJson 7.4.2, MsgPack 0.4.2, ArxContainer,
  ArxTypeTraits, DebugLog, attermann/Crypto, U8g2.
  Board ESP32S3 Dev Module, USB CDC On Boot on, Flash 16MB, PSRAM QSPI,
  Partition "8M with spiffs".
  Compiler flags: -std=gnu++17 -DMSGPACK_USE_BOOST=OFF -DRNS_USE_FS -DUSTORE_USE_LITTLEFS
  The two patches: create the known-peers store when relaying is off, and give
  LittleFS paths a leading "/".
