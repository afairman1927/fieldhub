<p align="center">
  <img src="../assets/banner-fieldhub-marauder.jpg" alt="FIELDHUB Marauder FHM v0.4.0 Banner" width="100%" />
</p>

# FIELDHUB Marauder (FHM v0.4.0) — CLI & Tool Reference Manual

Complete syntax reference and function guide for the ESP32 Marauder CLI and FIELDHUB control commands compiled into the standalone **Heltec WiFi LoRa 32 V4.3 R2** (`MARAUDER_HELTEC_BLE`) firmware.

> **Authorization Notice:** Operate RF monitoring, LAN discovery, and lab testing tools strictly on networks, devices, and spectrum you own or have explicit written authorization to assess.

---

## 1. Syntax Notation & Heltec Operating Rules

### Notation
- `<arg>` — required argument (e.g., `<index>`, `<channel>`, `<mac>`).
- `[arg]` — optional argument or flag.
- `a/b` or `a|b` — mutually exclusive choices.
- `"<text>"` — quoted string argument (required when a value contains spaces).
- All commands are **newline-terminated** and accepted over **BLE (`CMD` characteristic)** or **USB-C CDC Serial (`115200` baud)**.

### Heltec + Android Companion Behavior
- **Phone-Local Logging (default ON):** On connect, the Android companion disables Heltec `SavePCAP` (`settings -s SavePCAP disable`) so routine Wi-Fi scans and Phone-GPS wardriving write zero files to Heltec flash and save directly to phone storage + `Downloads/FIELDHUB/`.
- **Packet Captures:** High-bandwidth raw captures (`sniffraw`, `sniffpmkid`, `sniffdeauth`, `sniffpwn`, `sniffsae`) temporarily enable Heltec's RAM double-buffer PCAP writer, then automatically pull the CRC32-verified `.pcap` to the phone on `STOP` and wipe the temporary file from Heltec.
- **Bluetooth Auto-Pause / Auto-Resume:** Any Bluetooth scan (`sniffbt`, `sniffskim`, `remoteid`, `recon ble`, `foxhunt -b/-t/-f`, `findmy`) shares the ESP32-S3 Bluetooth radio with the phone BLE GATT server. The Heltec warns the phone, pauses the BLE link, buffers detections in its 8 KB console ring buffer, and automatically stops + resumes BLE advertising after the configured timer (`fh bt_timer <sec>`, default `45 s`).
  - **Per-command duration override:** Append `--dur <5-3600>` to any BT command (for example, `sniffbt -t flock --dur 90`) to override the auto-stop timer for that run without colliding with Marauder's `-t` flag.
  - **Manual early stop:** Hold the Heltec **PRG** button for **5 seconds** at any time to stop the active scan and immediately resume BLE advertising.

---

## 2. System & Administration Commands

| Command | Syntax | Description |
|---|---|---|
| `help` | `help` | Prints the compiled CLI command list. |
| `stopscan` | `stopscan [-f]` | Stops any active Wi-Fi, BLE, CSI Motion, or RemoteID scan/operation and flushes capture buffers. `-f` forces cleanup. |
| `channel` | `channel [-s <1-14>]` | Without arguments, displays the current Wi-Fi channel. With `-s <ch>`, locks the Wi-Fi radio to channel `1`–`14`. |
| `settings` | `settings` <br> `settings -s <name> enable\|disable` <br> `settings -r` | Prints all saved settings JSON, enables/disables a boolean setting, or resets `/settings.json` on LittleFS to defaults (`-r`). |
| `reboot` | `reboot` | Reboots the Heltec ESP32-S3 immediately. |
| `ls` | `ls [directory]` | Lists files stored in LittleFS (default `/`). |
| `sdstream` | `sdstream <file>` | Streams a LittleFS file over the console as framed Base64 (used by serial host tools; Android app uses binary `fh dl`). |
| `protocolinfo` | `protocolinfo [--machine <tx-id>]` | Prints Marauder protocol metadata (human-readable or machine-framed). |
| `backupspiffs` | `backupspiffs [--machine <tx-id>]` | Copies SPIFFS/settings state to `/spiffs` backup path (legacy CYD SD helper). |
| `backupstatus` | `backupstatus [--machine <tx-id>]` | Reports status of `/spiffs` backup files. |
| `restorespiffs` | `restorespiffs [--machine <tx-id>]` | Restores settings from `/spiffs` backup. |
| `update` | `update -s` | Flashes an OTA firmware binary (`update.bin`) from storage (LittleFS/SD). |
| `led` | `led -s <#RRGGBB>` / `led -p rainbow` | Controls NeoPixel LEDs on boards with RGB LEDs (Heltec V4.3 R2 uses a single white status LED controlled by `EnableLED`). |
| `brightness` | `brightness [-c]` / `brightness [-s <0-9>]` | Displays or changes screen backlight level on TFT boards (no-op on headless/OLED Heltec). |

### Settings Keys (`settings -s <key> enable|disable`)

| Setting Key | Type | Default | Definition |
|---|---|---|---|
| `SavePCAP` | bool | `true` (app sets `false` on connect) | Controls whether Marauder opens `.pcap`/`.log` files on Heltec LittleFS. Keep `disable` for phone-only scan logging. |
| `ChanHop` | bool | `false` | Enables automatic Wi-Fi channel hopping during passive sniffing modes. |
| `EnableLED` | bool | `true` | Enables/disables the Heltec white activity LED (`GPIO 35`). |
| `ForcePMKID` | bool | `false` | Forces active PMKID probing during `sniffpmkid`. |
| `ForceProbe` | bool | `false` | Sends active probe requests during certain AP scans. |
| `EPDeauth` | bool | `false` | Toggles paired deauth behavior in upstream Evil Portal mode. |
| `ClientSSID` / `ClientPW` | string | `""` | Saved Wi-Fi STA credentials for Marauder `join -s`. |
| `wu` / `wt` / `wdg_key` | string | `""` | Optional WiGLE / WDG upload API credentials. |

---

## 3. Wi-Fi Passive Scanning & RF Monitoring

| Command | Syntax | Description |
|---|---|---|
| `scanall` | `scanall` | Discovers both 2.4 GHz Access Points (beacons + capabilities) and associated client Stations (`ap <-> sta`), populating the in-memory AP (`list -a`) and Station (`list -c`) tables. |
| `sniffbeacon` | `sniffbeacon` | Continuously streams every received 802.11 beacon (`RSSI`, `Ch`, `BSSID`, `ESSID`) without growing Heltec's AP list in RAM. Used automatically by the Android app's **Phone-GPS Wardrive** mode. |
| `sniffprobe` | `sniffprobe` | Passively listens for client 802.11 Probe Requests (`RSSI`, `Ch`, `Client MAC`, requested `SSID`) and populates `list -p`. |
| `sniffdeauth` | `sniffdeauth` | Passively monitors for 802.11 Deauthentication and Disassociation management frames (defensive Wi-Fi anomaly / attack detection). |
| `sniffraw` | `sniffraw` | Captures raw 802.11 management/data/control frames into a `.pcap` file using Heltec's RAM double-buffer (auto-pulled to phone on `STOP`). |
| `sniffpmkid` | `sniffpmkid [-c <channel>] [-d] [-l]` | Listens for EAPOL / PMKID frames on authorized networks into a `.pcap`. `-c <ch>` locks channel; `-d` enables active trigger; `-l` restricts to selected targets (`select -a`). |
| `sniffsae` | `sniffsae` | Passively captures WPA3 SAE (Simultaneous Authentication of Equals) commit/confirm management frames. |
| `sniffpwn` | `sniffpwn` | Detects Pwnagotchi 802.11 beacon frames and decodes identity metadata. |
| `sniffpinescan` | `sniffpinescan` | Passively detects Wi-Fi Pineapple / rogue multi-BSSID karma-style responders and populates `list -x`. |
| `sniffmultissid` | `sniffmultissid` | Detects access points or radios broadcasting an unusually high number of distinct SSIDs from the same BSSID/OUI (`list -m`). |
| `packetcount` | `packetcount` | Measures and prints real-time 802.11 packet-per-second rates across channels. |
| `mactrack` | `mactrack` | Monitors nearby Wi-Fi/BLE MAC addresses over time to identify persistent devices following the operator across locations. |

---

## 4. Bluetooth & Surveillance / Tracker Detection

> All commands below pause the phone BLE link during execution and auto-resume after `fh bt_timer` seconds (or `--dur <sec>`, or holding PRG for 5 s). Detections buffer in Heltec RAM and flush to the phone console upon reconnect.

| Command | Syntax | Description |
|---|---|---|
| `sniffbt` | `sniffbt [--dur <sec>]` | General BLE advertisement scanner; populates `list -b`. |
| `sniffbt -t flock` | `sniffbt -t flock [--dur <sec>]` | **Flock Safety / ALPR Surveillance Detector.** Passively scans both BLE (service UUIDs, advertised names, Penguin battery signatures, OUIs) and Wi-Fi OUIs/probes for Flock camera systems. Also available directly on the Heltec OLED PRG menu as **Flock Sniff**. |
| `sniffbt -t airtag` | `sniffbt -t airtag [--dur <sec>]` | Passively detects Apple AirTag / FindMy BLE tracker advertisements and populates `list -t`. |
| `sniffbt -t flipper` | `sniffbt -t flipper [--dur <sec>]` | Passively detects nearby Flipper Zero BLE advertisements and populates `list -f`. |
| `sniffbt -t meta` | `sniffbt -t meta [--dur <sec>]` | Passively detects Meta / Ray-Ban smart glasses BLE manufacturer frames. |
| `sniffbt -t ibeacon` | `sniffbt -t ibeacon [--dur <sec>]` | Passively detects and decodes Apple iBeacon UUID/major/minor advertisements. |
| `sniffskim` | `sniffskim [--dur <sec>]` | Passively scans for known Bluetooth credit-card skimmer module signatures (`HC-05`/`HC-06` and known skimmer patterns). |
| `findmy` | `findmy -t <index>` | Connects to an owned AirTag/FindMy tracker at `<index>` (from `list -t`) to trigger its audible chime. |

---

## 5. Drone RemoteID, CSI Motion, Foxhunt & Recon Mission

### RemoteID Drone Receiver (`remoteid`)
Passively receives and decodes FAA/ASTM F3411 **Drone Remote ID** broadcasts over Wi-Fi Beacon/NAN and BLE Legacy/Extended advertisements.

- `remoteid scan [--dur <sec>]` — Scans for all broadcasting Remote ID drones.
- `remoteid list` — Prints indexed list of detected drones (ID, position, altitude, operator location).
- `remoteid track <index> [--dur <sec>]` — Locks onto and continuously tracks a single drone index from `remoteid list`.
- `remoteid clear` — Clears the detected drone table.

### Wi-Fi CSI Motion Monitor (`csimotion`)
Uses ESP32-S3 **Channel State Information (CSI)** amplitude/phase variance from a fixed nearby AP to detect physical movement in the RF path.

1. Run `scanall`, wait a few seconds, run `stopscan`, then `list -a` to find a strong nearby AP index.
2. Place the Heltec stationary and run:
   - `csimotion start <AP index>` — Locks onto the AP's channel/BSSID and runs a 30-second still baseline calibration, then reports live `STILL` / `MOTION` scores over BLE & USB serial.
   - `csimotion recalibrate` — Restarts the 30-second baseline calibration window.
   - `csimotion status` — Prints current state, reliability, sample rate, and motion score.
   - Stop with `stopscan` or `fh stop`.

### Foxhunt / RSSI Signal-Strength Tracker (`foxhunt`)
Continuously tracks the RSSI of one specific target for directional locating. Run the corresponding `list` command first to obtain indices.

```text
foxhunt -w <ap_idx>              # Wi-Fi Access Point (from list -a)
foxhunt -s <ap_idx> <sta_idx>    # Wi-Fi Station on an AP (from list -c)
foxhunt -b <ble_idx>             # BLE device (from list -b; pauses phone BLE)
foxhunt -t <findmy_idx>          # FindMy / AirTag (from list -t; pauses phone BLE)
foxhunt -f <flipper_idx>         # Flipper Zero (from list -f; pauses phone BLE)
foxhunt -p <pinescan_idx>        # PineScan target (from list -x)
foxhunt -m <multissid_idx>       # MultiSSID target (from list -m)
```

### Recon Mission (`recon`)
Unified passive situational-awareness collector that correlates APs, probes, repeat sightings, and deauth anomalies.

- `recon wifi` — Starts passive Wi-Fi Recon Mission.
- `recon ble [--dur <sec>]` — Starts passive BLE Recon Mission (pauses phone BLE until timer/PRG hold).
- `recon status` — Reports `active` or `stopped`.
- `recon stop` — Stops Recon Mission and returns radio to idle.

---

## 6. Target Lists, Filtering, Inspection & Persistence

### Listing Discovered Entities (`list`)

| Command | Table Displayed |
|---|---|
| `list -a` | Access Points (`[index][CH:n] ESSID RSSI`) |
| `list -c` | Stations / Clients grouped under each AP |
| `list -s` | Custom SSID list |
| `list -p` | Observed Probe Request SSIDs |
| `list -b` | Observed BLE Devices (`[index][RSSI:n] name`) |
| `list -t` | Observed AirTags / FindMy devices |
| `list -f` | Observed Flipper Zero devices |
| `list -x` | Observed PineScan detections |
| `list -m` | Observed MultiSSID detections |
| `list -i` | Discovered LAN IP addresses (from `pingscan` / `arpscan`) |

### Inspecting, Selecting, Adding & Clearing Targets

| Command | Syntax | Description |
|---|---|---|
| `info` | `info` / `info -a <index>` | Prints board/firmware summary, or detailed BSSID/security/channel/station info for AP `<index>`. |
| `select` | `select -a\|-s\|-c <i1,i2,...>` <br> `select -a -f "equals <str>\|contains <str>"` | Marks AP (`-a`), SSID (`-s`), or Station (`-c`) indices as selected targets, or filters APs by exact/substring ESSID match. |
| `clearlist` | `clearlist -a\|-c\|-s` | Clears in-memory AP (`-a`), Station (`-c`), or SSID (`-s`) list. |
| `ssid` | `ssid -a -n <name>` <br> `ssid -a -g <count>` <br> `ssid -r <index>` | Adds a named SSID, generates `<count>` random SSIDs, or removes SSID at `<index>`. |
| `add` | `add -a -b <mac> [-ch <ch>] [-e <ssid>]` <br> `add -c -b <mac> -ap <ap_idx>` | Manually inserts an AP or Station entry into the in-memory target list. |
| `save` / `load` | `save -a\|-s` / `load -a\|-s` | Saves or reloads the AP (`-a`) or SSID (`-s`) list to/from LittleFS. |
| `randapmac` / `randstamac` | `randapmac` / `randstamac` | Randomizes the ESP32-S3 SoftAP or Station MAC address in RAM. |
| `cloneapmac` / `clonestamac` | `cloneapmac [-a <idx>]` / `clonestamac [-s <idx>]` | Sets local AP/STA MAC from an authorized target entry in the list. |
| `upload` | `upload -d <wdg\|wigle\|both>` | Uploads stored wardrive logs when joined to Wi-Fi with configured API credentials. |

---

## 7. GPS, Wardriving & Geofences

### Phone-GPS Wardriving (Recommended — No External Heltec GPS Required)
- Tap **Start Wardrive (Phone GPS)** in the Android app (or type `wardrive` in the app console).
- The phone supplies 1 Hz GNSS fixes via Android `LocationManager` + foreground location service while the Heltec runs `sniffbeacon` with `SavePCAP disable`.
- Output is saved directly on the phone (and exported to `Downloads/FIELDHUB/`) as a deduplicated **WiGLE 1.4 CSV** (`wardrive_YYYYMMDD_HHmmss.csv`) keeping the strongest-RSSI coordinates per BSSID.

### Optional External Heltec SH1.25-8P GNSS Commands
*(Active only if a 9600-baud UART GNSS module is physically attached to Heltec `GPIO 39/38/34/40/42/41`.)*

| Command | Syntax | Description |
|---|---|---|
| `gpsdata` | `gpsdata` | Streams live parsed fix, satellite count, coordinates, altitude, and accuracy from an attached GNSS module. |
| `gps` | `gps -g <fix\|sat\|lon\|lat\|alt\|date\|accuracy\|text\|nmea>` <br> `gps -n <native\|all\|gps\|glonass\|galileo\|navic\|qzss\|beidou> [-b]` <br> `gps -t` | Queries individual GNSS fields (`-g`), configures NMEA talker output (`-n`), or starts GPS tracker mode (`-t`). |
| `nmea` | `nmea` | Streams raw NMEA sentences from the attached GNSS module. |
| `gpstracker` | `gpstracker -c <start\|stop>` | Starts or stops GPX track logging on an attached GNSS module. |
| `gpspoi` | `gpspoi -s\|-m\|-e` | Starts (`-s`), marks (`-m`), or ends (`-e`) a GPS Point-of-Interest session. |
| `wardrivepoi` | `wardrivepoi [label]` | Tags a named Point of Interest during a hardware-GPS wardrive. |
| `geofence` | `geofence list` <br> `geofence set <1-5> <lat> <lon> <0.1-1.0> "<name>"` <br> `geofence clear <1-5>` | Lists, configures (radius in miles), or clears up to 5 saved GPS geofences. |

---

## 8. LAN Discovery (Authorized Networks Only)

Join an authorized Wi-Fi network first using `join`, then run LAN discovery commands:

| Command | Syntax | Description |
|---|---|---|
| `join` | `join -a <ap_idx> -p <password>` <br> `join -s` | Connects Heltec Wi-Fi STA to AP `<ap_idx>` from `list -a`, or reconnects using saved `ClientSSID`/`ClientPW` (`-s`). |
| `pingscan` | `pingscan` | ICMP ping sweep across the joined IPv4 subnet; populates `list -i`. |
| `arpscan` | `arpscan [-f]` | ARP host discovery across the joined subnet; populates `list -i`. |
| `portscan` | `portscan -a -t <ip_idx>` <br> `portscan -s <ssh\|telnet\|dns\|http\|smtp\|https\|rdp>` | Scans common TCP ports on a single discovered host index (`-a -t <idx>`) or checks a specific service port across the subnet (`-s <service>`). |

---

## 9. Upstream Active Lab-Testing CLI Modules (Scope Notice)

The compiled firmware preserves upstream ESP32 Marauder CLI commands (`evilportal`, `karma`, `attack`, `spoofat`) for isolated, authorized hardware-lab testing:

- `evilportal -c <start [-w <html.html>] | sethtml <html.html> | setap <ap_idx> | sethtmlstr>` — Captive portal server serving a user-supplied authorized lab HTML page from LittleFS (`/`). No deceptive or third-party login templates are included in this repository.
- `karma -p <probe_idx>` — Starts SoftAP using a selected probe SSID index from `list -p`.
- `attack -t <quiet|csa|sae|beacon [-l/-r/-a]|deauth [-c]/[-s <src>] [-d <dst>]|probe|rickroll|funny|badmsg [-c]|sleep [-c]>` — Upstream Wi-Fi frame-generation test suite.
- `blespam -t <...>` — Intentionally disabled (no-op) in this firmware build (`WiFiScan::executeBLESpam`).

Only execute active RF transmission or captive-portal tests inside an isolated, authorized test environment you own.

---

## 10. FIELDHUB BLE & USB Control Commands (`fh` / `@fh`)

Intercepted directly by `fieldhub_heltec_ui.cpp` over BLE `CMD` (`7f1d0002-...`) or USB-C Serial before Marauder's CLI parser. Both `fh <cmd>` and `@fh <cmd>` prefixes are accepted.

| Command | Syntax | Description |
|---|---|---|
| `fh status` | `fh status` | Emits `@FH:STATUS:{...}` JSON (hardware, scan state, BT pause/timer, battery % & mV, external GPS, heap, PSRAM, LittleFS usage, uptime, Wi-Fi IP, Reticulum summary). |
| `fh net` | `fh net` | Emits `@FH:NET:{...}` JSON (Reticulum stack state, LoRa state, 32-hex node hash, RX/TX/RSSI/SNR, radio config, peers, recent messages). |
| `fh announce` | `fh announce` | Broadcasts a Reticulum node announce over active interfaces (915 MHz LoRa and/or idle Wi-Fi UDP). |
| `fh send` | `fh send <32-hex-hash> <message>` | Sends an encrypted Reticulum message (1–200 chars) to a discovered peer hash with delivery receipt tracking. |
| `fh radio` | `fh radio <0\|1> <freq> <bw> <sf> <cr> <pwr> [udp:0\|1]` | Validates US ISM parameters (`902–928 MHz`, BW `125/250/500`, SF `7–12`, CR `5–8`, SX1262 drive `-9..10 dBm`), persists to NVS, and reboots to apply. **Attach 915 MHz antenna before setting `<0|1>` to `1`.** |
| `fh files` | `fh files` | Emits `@FH:FILES:[...]` listing non-system files on LittleFS (excluding `/settings.json`, `/SCRIPTS`, and microReticulum stores). |
| `fh dl` | `fh dl <path>` | Streams a LittleFS file over the BLE `DATA` characteristic (`[uint32_t offset LE][<=200 B payload]`) framed by `@FH:DL_META:` and `@FH:DL_DONE:` with CRC32. |
| `fh dl_cancel` | `fh dl_cancel` | Aborts an active BLE file download. |
| `fh rm` | `fh rm <path>` | Deletes a capture/user file from LittleFS (refuses internal system files). |
| `fh macros` | `fh macros` | Emits `@FH:MACROS:[...]` for all 6 NVS macro slots (`0`–`5`). |
| `fh macro_set` | `fh macro_set <0-5> <name>\|<cmds with \n>` | Saves a macro slot to NVS (max 20-char name, 500-char body). Supports `wait <ms>` delays (`1`–`600000 ms`) between lines. |
| `fh macro_run` | `fh macro_run <0-5>` | Executes macro slot `0`–`5`. |
| `fh bt_timer` | `fh bt_timer <0-3600>` | Sets and persists the default BT scan auto-stop timer in seconds (`0` = manual PRG 5 s hold only; default `45`). |
| `fh wifi_join` | `fh wifi_join <ssid>\|<pass>` | Joins a local Wi-Fi AP in STA mode for optional Reticulum UDP bridging (auto-yields during Marauder Wi-Fi scans). |
| `fh wifi_off` | `fh wifi_off` | Disconnects Wi-Fi STA and powers down the Wi-Fi interface. |
| `fh stop` | `fh stop` | Aborts macros/downloads, stops Recon Mission and CSI Motion, executes `stopscan`, and resumes BLE if suspended. |
| `fh ping` | `fh ping` | Returns `@FH:ACK:{"cmd":"ping"}` link heartbeat. |
