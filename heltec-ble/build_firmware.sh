#!/usr/bin/env bash
set -euo pipefail

# Build FIELDHUB standalone Heltec WiFi LoRa 32 V4.3 R2 firmware (ESP32-S3R2, 16 MB flash, 2 MB QSPI PSRAM)
# Requires: arduino-cli, esp32:esp32@2.0.9, and Arduino libraries:
#   U8g2, RadioLib@7.1.2, MsgPack@0.4.2, ArxContainer, ArxTypeTraits, DebugLog, attermann/Crypto

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
SKETCH="$SCRIPT_DIR/esp32_marauder_heltec"
LIBS="$SKETCH/libraries"
ARDUINO_LIBS="${ARDUINO_LIBS:-$HOME/Arduino/libraries}"
BUILD_DIR="$SCRIPT_DIR/build/esp32s3"
OUT_BIN="$SCRIPT_DIR/build/FIELDHUB_Heltec_merged_0x0.bin"

mkdir -p "$BUILD_DIR"

arduino-cli compile \
  --fqbn "esp32:esp32:esp32s3:CDCOnBoot=cdc,FlashSize=16M,PSRAM=enabled,PartitionScheme=default_8MB" \
  --build-property "compiler.cpp.extra_flags=-std=gnu++17 -DMSGPACK_USE_BOOST=OFF -DRNS_USE_FS -DUSTORE_USE_LITTLEFS" \
  --build-property "upload.maximum_size=4194304" \
  --library "$REPO_ROOT/heltec/libraries/microReticulum" \
  --library "$REPO_ROOT/heltec/libraries/microStore" \
  --library "$LIBS/ArduinoJson" \
  --library "$LIBS/NimBLE-Arduino" \
  --library "$LIBS/AsyncTCP" \
  --library "$LIBS/ESPAsyncWebServer" \
  --library "$LIBS/ESP32Ping" \
  --library "$LIBS/EspSoftwareSerial" \
  --library "$LIBS/LinkedList" \
  --library "$LIBS/MicroNMEA" \
  --library "$LIBS/Adafruit_BusIO" \
  --library "$LIBS/Adafruit_MAX1704X" \
  --library "$LIBS/Adafruit_NeoPixel" \
  --library "$ARDUINO_LIBS/U8g2" \
  --library "$ARDUINO_LIBS/RadioLib" \
  --library "$ARDUINO_LIBS/MsgPack" \
  --library "$ARDUINO_LIBS/ArxContainer" \
  --library "$ARDUINO_LIBS/ArxTypeTraits" \
  --library "$ARDUINO_LIBS/DebugLog" \
  --library "$ARDUINO_LIBS/Crypto" \
  --build-path "$BUILD_DIR" \
  "$SKETCH"

if [ -f "$BUILD_DIR/esp32_marauder_heltec.ino.merged.bin" ]; then
  cp -f "$BUILD_DIR/esp32_marauder_heltec.ino.merged.bin" "$OUT_BIN"
  echo "Merged flashable image ready: $OUT_BIN"
else
  ESPTOOL="$(find "$HOME/.arduino15/packages/esp32/tools/esptool_py" -name "esptool.py" | head -n 1)"
  BOOT_APP0="$(find "$HOME/.arduino15/packages/esp32/hardware/esp32" -name "boot_app0.bin" | head -n 1)"
  if [ -n "$ESPTOOL" ] && [ -n "$BOOT_APP0" ]; then
    python3 "$ESPTOOL" --chip esp32s3 merge_bin -o "$OUT_BIN" \
      --flash_mode dio --flash_freq 80m --flash_size 16MB \
      0x0 "$BUILD_DIR/esp32_marauder_heltec.ino.bootloader.bin" \
      0x8000 "$BUILD_DIR/esp32_marauder_heltec.ino.partitions.bin" \
      0xe000 "$BOOT_APP0" \
      0x10000 "$BUILD_DIR/esp32_marauder_heltec.ino.bin"
    echo "Merged flashable image ready: $OUT_BIN"
  fi
fi
