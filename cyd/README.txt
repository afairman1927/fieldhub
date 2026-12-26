FIELDHUB build - 2026-12-24

WIRING (3.3V logic, do not join the two boards' power rails)
  CYD GPIO22 (lane 1 TX)  ->  Heltec GPIO47
  CYD GPIO35 (lane 1 RX)  <-  Heltec GPIO48
  CYD GPIO21 (lane 2 TX)  ->  Heltec GPIO41    (GPIO21 is on P3, not CN1)
  CYD GPIO27 (lane 2 RX)  <-  Heltec GPIO42
  CYD GND                 --  Heltec GND
  GPS TX -> CYD GPIO3 (P1).  GPS RX <- CYD GPIO1 (optional).
  Heltec GPIO38/39 are left free for the RP2040 CAN board.

REMOVE THE OLD WIRING FIRST. GPIO22 and GPIO27 carried GPS in your last build;
GPIO27 is now an input from the Heltec and GPIO22 an output to it.

FLASH
  CYD:    FIELDHUB_CYD_merged_0x0.bin (this folder) at offset 0x0, chip ESP32.
          Unplug the GPS from P1 while flashing.
  Heltec: FIELDHUB_Heltec_merged_0x0.bin (in FIELDHUB_Heltec.zip from chat)
          at offset 0x0, chip ESP32-S3.
  Flashing a merged image at 0x0 resets saved settings on the board.

FIRST TEST (in this order)
  1. Flash both with nothing wired between them. Each should boot.
  2. Power off, wire ground and both lanes, power both.
  3. Heltec OLED: L1 and L2 should show up.
  4. Join Wi-Fi HELTEC-CONTROL (password heltec1234), open http://192.168.4.1
  5. Connect GPS and confirm a fix outdoors.
  6. Start a passive capture, then download the file from the web page.

KNOWN LIMITS
  - Nothing has been tested on hardware.
  - No CYD USB serial console while it runs (lanes and GPS take both pin sets).
  - Do not use Marauder's "set Evil Portal HTML from serial"; that port is now lane 1.

CYD SOURCE BUILD SETTINGS
  FIELDHUB\cyd_v2\esp32_marauder_backup, board ESP32 Dev Module, esp32 core 2.0.10,
  Partition: Minimal SPIFFS, libraries from the nightly folder's "libraries".
