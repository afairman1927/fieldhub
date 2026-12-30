# Build FIELDHUB standalone Heltec WiFi LoRa 32 V4.3 R2 firmware on Windows
# Requires: arduino-cli, esp32:esp32@2.0.9, and Arduino libraries:
#   U8g2, RadioLib@7.1.2, MsgPack@0.4.2, ArxContainer, ArxTypeTraits, DebugLog, attermann/Crypto
$ErrorActionPreference = 'Stop'

$ScriptDir = $PSScriptRoot
$RepoRoot  = Split-Path -Parent $ScriptDir
$Sketch    = Join-Path $ScriptDir "esp32_marauder_heltec"
$Libs      = Join-Path $Sketch "libraries"
$BuildDir  = Join-Path $ScriptDir "build\esp32s3"
$OutBin    = Join-Path $ScriptDir "build\FIELDHUB_Heltec_merged_0x0.bin"

if (-not $env:ARDUINO_LIBS) {
  $candidates = @(
    (Join-Path $env:USERPROFILE "OneDrive\Documents\Arduino\libraries"),
    (Join-Path $env:USERPROFILE "Documents\Arduino\libraries")
  )
  $ArduinoLibs = $candidates | Where-Object { Test-Path $_ } | Select-Object -First 1
  if (-not $ArduinoLibs) { throw "Could not locate Arduino libraries folder. Set `$env:ARDUINO_LIBS." }
} else {
  $ArduinoLibs = $env:ARDUINO_LIBS
}

New-Item -ItemType Directory -Force -Path $BuildDir | Out-Null

$libArgs = @(
  "--library", (Join-Path $RepoRoot "heltec\libraries\microReticulum"),
  "--library", (Join-Path $RepoRoot "heltec\libraries\microStore"),
  "--library", (Join-Path $Libs "ArduinoJson"),
  "--library", (Join-Path $Libs "NimBLE-Arduino"),
  "--library", (Join-Path $Libs "AsyncTCP"),
  "--library", (Join-Path $Libs "ESPAsyncWebServer"),
  "--library", (Join-Path $Libs "ESP32Ping"),
  "--library", (Join-Path $Libs "EspSoftwareSerial"),
  "--library", (Join-Path $Libs "LinkedList"),
  "--library", (Join-Path $Libs "MicroNMEA"),
  "--library", (Join-Path $Libs "Adafruit_BusIO"),
  "--library", (Join-Path $Libs "Adafruit_MAX1704X"),
  "--library", (Join-Path $Libs "Adafruit_NeoPixel"),
  "--library", (Join-Path $ArduinoLibs "U8g2"),
  "--library", (Join-Path $ArduinoLibs "RadioLib"),
  "--library", (Join-Path $ArduinoLibs "MsgPack"),
  "--library", (Join-Path $ArduinoLibs "ArxContainer"),
  "--library", (Join-Path $ArduinoLibs "ArxTypeTraits"),
  "--library", (Join-Path $ArduinoLibs "DebugLog"),
  "--library", (Join-Path $ArduinoLibs "Crypto")
)

& arduino-cli compile `
  --fqbn "esp32:esp32:esp32s3:CDCOnBoot=cdc,FlashSize=16M,PSRAM=enabled,PartitionScheme=default_8MB" `
  --build-property "compiler.cpp.extra_flags=-std=gnu++17 -DMSGPACK_USE_BOOST=OFF -DRNS_USE_FS -DUSTORE_USE_LITTLEFS" `
  --build-property "upload.maximum_size=4194304" `
  @libArgs `
  --build-path $BuildDir `
  $Sketch

if ($LASTEXITCODE -ne 0) { throw "arduino-cli compile failed" }

$merged = Join-Path $BuildDir "esp32_marauder_heltec.ino.merged.bin"
if (Test-Path $merged) {
  Copy-Item -Force $merged $OutBin
  Write-Host "Merged flashable image ready: $OutBin"
} else {
  $esptool = Get-ChildItem "$env:LOCALAPPDATA\Arduino15\packages\esp32\tools\esptool_py" -Recurse -Filter "esptool.exe" | Select-Object -First 1
  $bootApp = Get-ChildItem "$env:LOCALAPPDATA\Arduino15\packages\esp32\hardware\esp32" -Recurse -Filter "boot_app0.bin" | Select-Object -First 1
  if ($esptool -and $bootApp) {
    & $esptool.FullName --chip esp32s3 merge_bin -o $OutBin `
      --flash_mode dio --flash_freq 80m --flash_size 16MB `
      0x0 (Join-Path $BuildDir "esp32_marauder_heltec.ino.bootloader.bin") `
      0x8000 (Join-Path $BuildDir "esp32_marauder_heltec.ino.partitions.bin") `
      0xe000 $bootApp.FullName `
      0x10000 (Join-Path $BuildDir "esp32_marauder_heltec.ino.bin")
    Write-Host "Merged flashable image ready: $OutBin"
  }
}
