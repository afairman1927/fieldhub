# Project Context & Cross-Model Handoff — FIELDHUB

> Canonical handoff file for switching between AI models (**Claude**, **Gemini / Antigravity**, **OpenAI / Codex**) or starting fresh conversations with minimal context overhead.
> Always reconcile against `git status`, `git branch -vv`, and `git log --all --oneline --decorate -n 10` before acting.

---

## 1. Overview & Architecture

- **Repository**: `afairman1927/fieldhub` (public GitHub repo)
- **Product**: Standalone headless **Heltec WiFi LoRa 32 V4.3 R2** RF/wireless field unit paired over BLE with a native **Android** companion app (**FIELDHUB**). *(Legacy CYD dual-board architecture is retired; `cyd/` is historical reference only.)*
- **Heltec Firmware (`heltec-ble/esp32_marauder_heltec/`)**:
  - Target MCU: `ESP32-S3R2`, 16 MB flash (`dio`, `80m`), 2 MB QSPI PSRAM, **no MicroSD slot** (captures buffer in RAM / LittleFS via `Buffer::append()` and stream over BLE/Serial to Android).
  - Radios & I/O: Wi-Fi 2.4 GHz + concurrent NimBLE BLE (`v3.0.0+`, no BLE drop during BT scans) + SX1262 LoRa 915 MHz US band (`KCT8103L` FEM, microReticulum/RNS) + SSD1306 128×64 OLED (`SDA=17`, `SCL=18`, `RST=21`, `Vext=36`, `PRG=0`) + `CANBus` TWAI (`J3 Pin 4` TX / `J3 Pin 6` RX).
  - Key features: 4-digit random OLED Pairing PIN, 9-category right-to-left sliding OLED carousel synced bidirectionally with Android (`@FH:UI` / `@FH:STATUS`), smooth `2FA -> Automation -> AUTOMATION` simultaneous-wipe boot animation, global Flock/ALPR/LPRD proximity alarm (`fh_flock_alarm.*`), 46.5k offline IEEE OUI database (`oui_db.h`), Evil Portal folder sync (`fh_portal_sync.*`), watchlist, macros, and `CANBus` (manual-start only; never auto-scans).
- **Android Companion App (`heltec-ble/android/`)**:
  - Package: `com.fieldhub.ble` · `minSdk 31` · `targetSdk 35` · Java 17 (Android Studio Gradle).
  - Theme: OLED **turquoise-cyan (`#00E5FF`) on pure black (`#000000`)** using the exact Heltec **`ProFont`** typeface (`res/font/profont.ttf`) and custom cyan launcher/header logo.
  - Key features: Flipper-Zero-style interactive Heltec V4.3 R2 board + live OLED widget (`HeltecBoardView`), Phone GPS Wardriving (`LocalCaptureLogger` -> WiGLE 1.4 CSV + `Downloads/FIELDHUB`), OSM Map Tiles + Multi-Session Regional Atlas + KML/GPX export (`MapFragment`, `AtlasManager`, `ExportHelper`), PCAP Viewer, Live `CANBus` Monitor, Flock/ALPR radar SFX + haptics + mute, and **Non-Root Android Cell Guard** (`CellSentinelEngine`, `WardriveForegroundService`, `CellSentinelDialog`).

---

## 2. Branch & Release Map

| Branch / Tag | Purpose / Owner | Rule | Latest Verified State |
| :--- | :--- | :--- | :--- |
| `main` | Stable base + user's local **Claude Desktop `3.2.1`** work on Windows PC | **DO NOT PUSH OR MODIFY** without explicit user approval | `491d981` (`v3.1.1`) |
| `cell-guard` | Active **Antigravity / Gemini** branch for `v3.1.2+` Cell Guard & follow-up updates | Active working branch (push & tag `v3.1.x` here) | `f84fc02` (`v3.1.4`, live on GitHub Releases) |
| `v3.1.1` | Last firmware + Matrix UI overhaul release | Firmware unchanged in `v3.1.2`–`v3.1.4` | `491d981` |
| `v3.1.4` | Latest live release: Cell Guard Armed Learned Zones (`Learn 15m` -> `Arm Zone`), Transient Drive-By escalation, `LOCK TOWER` watchdog + 1-tap `Airplane Mode` cutoff | APK `versionCode 35`, `versionName "3.1.4"` (no Heltec reflash required from `v3.1.1`) | `f84fc02` |

---

## 3. Hard User Rules & Preferences

1. **Plan-First Rule (MANDATORY)**: Before writing or modifying code for any feature/change, inspect the relevant files, present a concise plan, and **wait for explicit user approval**.
2. **Mandatory Feedback**: Always surface questions, technical gotchas, complaints, or better alternatives upfront before coding.
3. **Visual & Naming Conventions**:
   - Android UI palette: OLED turquoise-cyan `#00E5FF` on `#000000` with `ProFont` (`res/font/profont.ttf`).
   - Always write **`CANBus`** as one word (never "CAN bus").
   - `CANBus` scanning is strictly manual on-demand (never runs continuously at boot).
4. **Honest Non-Root Android Framing**: Never overclaim baseband capabilities on non-root Android — Cell Guard is heuristic (`TelephonyManager`), and `LOCK TOWER` is an instant software breach watchdog + 1-tap `Settings.ACTION_AIRPLANE_MODE_SETTINGS` RF cutoff (true hardware handover blocking requires root/RIL).
5. **ESP32-S3 Firmware Performance**: No regex libraries and no heap-allocating Arduino `String` construction inside Wi-Fi promiscuous RX callbacks (`WiFiScan.cpp`); use zero-allocation C helpers and cached `volatile bool` flags.
6. **Hardware Storage Constraint**: All wardrive CSVs and scan logs are saved locally on the Android phone (`LocalCaptureLogger`); Heltec only buffers temporarily in RAM/LittleFS during high-bandwidth captures.

---

## 4. Build, Test & Release Commands

- **Android Release APK (Linux VM)**:
  ```bash
  # Run from heltec-ble/android
  export ANDROID_HOME="${ANDROID_HOME:-/opt/android-sdk}"
  [ -d /usr/lib/jvm/java-21-openjdk-amd64 ] && export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
  ./gradlew assembleRelease --no-daemon --console=plain
  "$ANDROID_HOME/build-tools/35.0.0/apksigner" verify --print-certs app/build/outputs/apk/release/app-release.apk
  "$ANDROID_HOME/build-tools/35.0.0/aapt2" dump badging app/build/outputs/apk/release/app-release.apk | grep -E "package:|uses-permission:|uses-feature"
  ```
- **Heltec V4.3 R2 Firmware**:
  - CI workflow: `.github/workflows/release.yml` (ESP32 Arduino core `2.0.9`, compiles & merges `FIELDHUB_Heltec_merged_0x0.bin` at `0x0`, flash mode `dio`, `80m`, `16MB`).
  - Windows local build/flash scripts: `heltec-ble/build_firmware.ps1` (`arduino-cli` + `esptool.exe` on `COM5`).
- **Publishing Releases**:
  - Pushing an annotated tag `vX.Y.Z` triggers `.github/workflows/release.yml`, which builds `FIELDHUB_Heltec_merged_0x0.bin`, `FIELDHUB-vX.Y.Z-android.apk`, and `SHA256SUMS.txt` and publishes the GitHub Release.

---

## 5. Key File Map

| Path | Role |
| :--- | :--- |
| `heltec-ble/esp32_marauder_heltec/WiFiScan.cpp` | Core Wi-Fi/BLE sniffer callbacks (`apSnifferCallbackFull`, `beaconSnifferCallback`, `wifiSnifferCallback`, `executeWarDrive`) |
| `heltec-ble/esp32_marauder_heltec/Buffer.cpp` | RAM double-buffer -> LittleFS/Serial PCAP & log writer (`buffer_obj.append`) |
| `heltec-ble/esp32_marauder_heltec/settings.h`, `settings.cpp` | Persistent Marauder settings cache (`ForcePMKID`, `SavePCAP`, etc.) |
| `heltec-ble/esp32_marauder_heltec/fieldhub_heltec_ui.cpp` | `fh` CLI commands, NVS `fhPrefs`, BLE JSON telemetry (`@FH:STATUS`), 4-digit PIN auth |
| `heltec-ble/esp32_marauder_heltec/fh_oled_carousel.cpp` | SSD1306 OLED boot animation, 9-category carousel, bidirectional UI sync (`@FH:UI`) |
| `heltec-ble/esp32_marauder_heltec/fh_flock_alarm.cpp` | Global Wi-Fi + BLE Flock/ALPR/LPRD classifier & OLED/LED alarm |
| `heltec-ble/android/app/src/main/java/com/fieldhub/ble/CellSentinelEngine.java` | Non-Root Cell Guard engine (SQLite v3, US PLMN groups, Armed Learned Zones, Transient Drive-By, `LOCK TOWER`) |
| `heltec-ble/android/app/src/main/java/com/fieldhub/ble/CellSentinelDialog.java` | Cell Guard dashboard UI (`Learn 15m`, `Arm Zone`, `LOCK TOWER`, `Approve Cell`, `Airplane Cutoff`) |
| `heltec-ble/android/app/src/main/java/com/fieldhub/ble/WardriveForegroundService.java` | Unified background foreground service + `IMPORTANCE_HIGH` heads-up Cell Guard alerts |
| `heltec-ble/android/app/src/main/java/com/fieldhub/ble/LocalCaptureLogger.java` | Phone-local WiGLE 1.4 CSV & scan log writer parsing Heltec Serial/BLE output |
| `heltec-ble/android/app/src/main/java/com/fieldhub/ble/HeltecBoardView.java` | Interactive Flipper-style Heltec V4.3 R2 board + swipeable OLED canvas |
| `heltec-ble/MARAUDER_MANUAL.md`, `README.md`, `heltec-ble/README.md` | User manual, CLI syntax reference, and project documentation |

---

## 6. Active Work & Pending Queue

- **PLANNED — NOT STARTED (`v3.1.5` Commercial / Carrier Wi-Fi SSID Filter)**:
  - **Goal**: Default-ON, toggleable real-time filter in `WiFiScan.cpp` dropping 33 commercial/carrier-offload SSIDs (Xfinity, CableWiFi, Optimum/Altice, Spectrum/Charter, Cox, Verizon, AT&T, T-Mobile, Boingo/Transit/Starbucks/LinkNYC) before SRAM AP allocation, Serial/BLE wardrive output, or `buffer_obj.append()` PCAP writes, with zero-alloc `strncasecmp()` + precomputed lengths, `len == 0` / null-byte hidden-SSID bypass, Flock check kept *before* filter, and Pineapple/Multi-SSID detectors kept unfiltered.
  - **Awaiting user answers on 4 questions before coding**:
    1. Keep `sniffprobe` unfiltered (recommended) or filter probe requests too?
    2. Add a 192-byte BSSID ring buffer so `sniffraw` also drops non-beacon data frames from filtered commercial APs?
    3. Include synced Android toggle chip + release as `v3.1.5` on `cell-guard` (requires Heltec reflash)?
    4. Stick strictly to the 33 requested SSIDs or add siblings like `LinkNYC Private` / `CableWiFi-Passpoint`?
- **Separate Local Branch (Claude Desktop on Windows PC)**:
  - User has local `3.2.1` work based off `main` (`491d981`) not yet pushed. Keep `main` untouched until user merges.
- **Future Backlog**:
  - iOS / iPhone companion app (note: user currently has an older iPhone 11).

---

## 7. Model Handoff Log

| Date (UTC) | Model / Tool | Branch @ Commit | Summary & Next Step |
| :--- | :--- | :--- | :--- |
| `2027-01-02` | Gemini / Antigravity | `cell-guard` (docs) | Added `PROJECT_CONTEXT.md` + `AGENTS.md`/`CLAUDE.md` pointers and global Antigravity skill `model-context-handoff`. `v3.1.5` SSID filter audited & planned — awaiting user's 4 answers before editing code. |
| `2027-01-02` | Gemini / Antigravity | `cell-guard` @ `f84fc02` (`v3.1.4`) | Built, verified (`versionCode 35`, `apksigner`/`aapt2` OK), tagged, and published `v3.1.4` (Armed Learned Zones, Transient Drive-By Cell detection, `LOCK TOWER` watchdog + 1-tap `Airplane Mode` cutoff). CI passed & GitHub Release live. |
| `2027-01-02` | Gemini / Antigravity | `cell-guard` @ `fe621b9` (`v3.1.3`) | Fixed live-field `MCC/MNC MISMATCH` spam via US carrier PLMN groups, RRC-idle/5G NSA calibration, `Learn 2m`, `Trust Area` Safe Zones, and 5-min alert dedup. |
| `2027-01-02` | Gemini / Antigravity | `cell-guard` @ `a8b67fe` (`v3.1.2`) | Shipped initial Non-Root Android Cell Guard + background `WardriveForegroundService` + heads-up alerts on `cell-guard` (leaving `main` clean). |
| `2027-01-01` | Gemini / Antigravity | `main` @ `491d981` (`v3.1.1`) | Shipped OLED turquoise-cyan `ProFont` Matrix UI, interactive Flipper-style Heltec board widget, simultaneous-wipe boot animation, Multi-Session Regional Atlas, PCAP Viewer & Live `CANBus` Monitor. |
