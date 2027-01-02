<p align="center">
  <img src="../assets/banner-fieldhub-marauder.jpg" alt="FIELDHUB Marauder FHM v0.4.0 Banner" width="100%" />
</p>

# FIELDHUB Marauder (FHM v3.1.2) — CLI & Tool Reference Manual

Complete syntax reference and function guide for the ESP32 Marauder CLI, Global Flock/ALPR/LPRD Proximity Alarm, Non-Root Android Cell Guard, `CANBus` TWAI listener, Watchlist/Sentry engine, and FIELDHUB control commands compiled into the standalone **Heltec WiFi LoRa 32 V4.3 R2** (`MARAUDER_HELTEC_BLE`) firmware.

> **Authorization Notice:** Operate RF monitoring, LAN discovery, `CANBus` listening, and lab testing tools strictly on networks, vehicles, devices, and spectrum you own or have explicit written authorization to assess.

---

## 1. Syntax Notation & Heltec Operating Rules

### Notation
- `<arg>` — required argument (e.g., `<index>`, `<channel>`, `<mac>`).
- `[arg]` — optional argument or flag.
- `a/b` or `a|b` — mutually exclusive choices.
- `"<text>"` — quoted string argument (required when a value contains spaces).
- All commands are **newline-terminated** and accepted over **BLE (`CMD` characteristic)** or **USB-C CDC Serial (`115200` baud)**.

### Heltec + Android Companion Behavior (`v3.1.2`)
- **Non-Root Android Cell Guard (Zero Extra Hardware, Background Service + Alerts):** Built directly into the Android APK (`System / GPS` tab and `Tools -> Cell Guard`) using official Android 12–15 `TelephonyManager` APIs. Evaluates 7 transparent heuristics (`2G Downgrade`, `3G Downgrade`, `Zero-Neighbor Strong Tower`, `Stationary TAC/LAC Jump`, `MCC/MNC Mismatch / Test MCC`, `Unseen Close-Range / TA=0 Tower`, and `Rapid Cell Flip-Flop`) against a local baseline + **Trust Tower** whitelist + optional offline **OpenCelliD / BeaconDB CSV**. Runs persistently in the background (screen off / minimized) via foreground service with ongoing status + `IMPORTANCE_HIGH` heads-up alert notifications (`Inspect` / `Mute` / `Stop`), logs `cell_sentinel_*.csv` to `Downloads/FIELDHUB/`, plots `Cell` & `CellAlert` pins on the **Map** tab (KML/GPX/CSV exportable), and optionally relays critical `fh ui_toast` warnings to the Heltec OLED when BLE is linked.
- **OLED Turquoise-Cyan Matrix UI, Flipper-Style Heltec Board Widget & Power Tools:** The Android app renders an interactive Heltec V4.3 R2 board with swipeable turquoise-cyan `ProFont` OLED mirroring physical PRG controls in lockstep, plus **Multi-Session Regional Wardrive Atlases** (4 free Leaflet layers, MAC deduplication, KML/GPX/Merged WiGLE CSV export), a built-in pure-Java **`.pcap` Packet Viewer & Hex Inspector** (802.11/RadioTap/EAPOL M1–M4 + OUI lookup), and a **Live `CANBus` Monitor & OBD-II Analyzer** (byte-diff table, per-ID `dtMs`/Hz, 5 OBD-II gauges, `candump`/SavvyCAN CSV export).
- **Worldwide Stationary & Vehicle-Mounted FLOCK / ALPR / LPRD Proximity Alarm:** Passive BLE + Wi-Fi detection runs automatically across **all** active scans (covering Flock Safety, Axon Fleet/Signal/BodyWorn, Motorola/Vigilant/WatchGuard, Genetec AutoVu, Leonardo/ELSAG, Rekor/Neology/PIPS, Jenoptik/Kapsch/Vitronic/PoliScan/Gatso/Tattile/Survision/AeroRanger/Redflex/Acusensus, and global ALPR/ANPR/LPRD markers). Any match drives a ~9 Hz strobing Heltec LED (`GPIO 35`), full-screen flashing **`!! FLOCK !!` / `!! CAR LPR !!`** OLED takeover (waking from Stealth Mode), and Android's flashing banner + repeating radar tone + intense haptics. Alarms repeat continuously while the unit remains in range and auto-clear **10 s** after it falls off (`fh flock_hold <5-60>`). Tapping **`MUTE LED+SFX`** (or Heltec **PRG** / `fh flock_mute 1`) silences the strobing LED and phone sound/haptics **without stopping the OLED alert**.
- **Full Offline 46,500+ IEEE OUI Database:** The Android app bundles **46,521 official IEEE MA-L/MA-M/MA-S/IAB entries** merged with Heltec's flash OUI table, `/oui_db.csv` custom entries, and `/protected_macs.txt` guardrail, resolving MAC lookups instantly offline and echoing `[OUI]` results in the Console.
- **Zero-Disconnect Concurrent NimBLE Scanning:** ESP32-S3 runs NimBLE **Peripheral (Android GATT Server)** and **Observer (`NimBLEScan`)** simultaneously (`8 KB` host stack, continuous scanning without 1 s blind gaps). All Bluetooth scans (`sniffbt`, `sniffbt -t flock`, `airtag`, `flipper`, `meta`, `ibeacon`, `sniffskim`, `remoteid scan`, `foxhunt -b`, `recon ble`, `mactrack`) stream live over the authenticated BLE link with **zero disconnects** and **zero Wi-Fi SoftAP overhead**, allowing `Flock` and `RemoteID` to scan both BLE and Wi-Fi simultaneously. By default (`fh bt_timer 0`), scans run untimed until `STOP` (or auto-stop after `--dur <sec>` if provided).
- **Random 4-Digit OLED Pairing Lock PIN on Boot:** On every reboot, the Heltec plays the fixed `2FA -> AUTOMATION` simultaneous-wipe OLED boot animation, generates a random 4-digit PIN (`0000`–`9999`) via `esp_random()`, and sits idle on the **`PAIRING LOCK`** OLED screen. Wireless BLE commands (other than `fh ping` and `fh auth <PIN>`) are rejected until unlocked (4 wrong tries -> 10 s lockout); wired USB-C CDC remains locally unlocked.
- **3-Second Auto-Return Status Display & Dynamic Counters:** After 3 seconds of menu inactivity, the Heltec OLED automatically returns to the **Live Status Display**, showing active counters for whichever scanner is running (Wi-Fi AP/STA/Beacons/Probes/Auth/Mgmt/Data, BT/Flock/AirTag/RemoteID/Packets, LAN IPs, `CANBus` unique IDs/FPS, Foxhunt RSSI bar, or Idle summary). Enable **Stealth OLED** (`fh stealth 1`) to blank the panel after 3 s idle once unlocked.
- **MAJOR `4/4` Auth Packet Alert:** Capturing all 4 EAPOL authentication packets for an authorized network triggers a 3.5-second pulsing inverted **`4/4 AUTH CAPTURED!`** OLED takeover + white LED strobe + Android dialog & haptic vibration, then returns to the Status screen.
- **Post-Scan Last-10 Paged Results, Persistent `.json` Snapshots & Target Focus:** When a scan stops (or via `fh results`), the Heltec emits `@FH:SCAN_RESULTS:` containing the last 10 SSIDs/APs, Stations/MACs, BLE devices, and LAN IPs plus a 13-channel Wi-Fi congestion histogram. Android automatically saves each non-empty snapshot to `scan_results_YYYYMMDD_HHmmss.json` (+ `Downloads/FIELDHUB/`); open **Results** or tap **Inspect** on any saved `.json` in **Captures** (5 per page) and use `fh focus <ap|sta|ble|ip|clear> <id>` to filter console output and act on one target.
- **Phone-Local Logging (default ON):** After unlock, the Android companion disables Heltec `SavePCAP` (`settings -s SavePCAP disable`) so routine Wi-Fi scans, `CANBus` logs, and Phone-GPS wardriving save directly to phone storage + `Downloads/FIELDHUB/`.
- **Packet Captures & Low-Battery Safe Flush:** High-bandwidth raw captures (`sniffraw`, `sniffpmkid`, `sniffdeauth`, `sniffpwn`, `sniffsae`) temporarily use Heltec's RAM double-buffer PCAP writer and auto-pull with CRC32 verification on `STOP` (inspectable directly via **Captures -> Inspect PCAP** or **WiFi -> PCAP Viewer**). If battery stays below 15% (`3.45 V`) for 10 seconds, the watchdog flushes buffers, halts active scans, and sends a `@FH:EVENT:{"type":"low_bat"}` alert.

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
| `backupspiffs` | `backupspiffs [--machine <tx-id>]` | Copies SPIFFS/settings state to `/spiffs` backup path (legacy SD helper). |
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

> All Bluetooth scanners below run **concurrently** alongside the active Android BLE GATT connection (ESP32-S3 NimBLE Peripheral + Observer — **zero disconnect**). By default (`fh bt_timer 0`), scans run untimed until `STOP` (or holding PRG for 5 s). Pass `--dur <sec>` (or set `fh bt_timer <sec>`) to auto-stop after a fixed duration while staying connected live over BLE.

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

## 7. GPS, Wardriving, Map Overlay & KML/GPX Export

### Phone-GPS Wardriving (Recommended — No External Heltec GPS Required)
- Tap **Start Wardrive (Phone GPS)** in the Android app (or type `wardrive` in the app console, or trigger **`WarDriver -> Phone GPS WD`** from the Heltec PRG button).
- The phone supplies 1 Hz GNSS fixes via Android `LocationManager` + foreground location service while the Heltec runs `sniffbeacon` with `SavePCAP disable`.
- Output is saved directly on the phone (and exported to `Downloads/FIELDHUB/`) as a deduplicated **WiGLE 1.4 CSV** (`wardrive_YYYYMMDD_HHmmss.csv`) keeping the strongest-RSSI coordinates per BSSID.

### Interactive Wardrive Map Overlay & KML / GPX Export (`Map` Tab)
- Open the **Map** tab (or tap **Map** next to any `.csv` in **Captures**) to plot geocoded detections color-coded by OUI category (`Flock`, `IoT`, `UAS`, `Camera`, `Router`, `Other`), or tap **`+ Merge Atlas`** to combine unlimited wardrive sessions into persistent town/city/state Regional Atlases with MAC deduplication and 46.5k IEEE vendor lookup.
- Tap **Drop CSV** to import any external WiGLE CSV from phone storage onto the overlay alongside your live Phone GPS marker.
- Switch between 4 free Leaflet map layers (**`OLED Cyan`**, **`Street OSM`**, **`Satellite`**, **`Offline Radar`** — zero native Maps SDK) with high-performance `L.canvas()` rendering and live SSID/MAC/Vendor search.
- Tap **KML** (Google Earth / ATAK), **GPX**, or **CSV** (Merged WiGLE 1.4 CSV) to write exports to `Downloads/FIELDHUB/` and open the Android Share sheet; tap **Share Session ZIP** in **Captures** to bundle CSVs, logs, and PCAPs into one archive.

### Optional External Heltec SH1.25-8P GNSS Commands
*(Active only if a 9600-baud UART GNSS module is physically attached to Heltec `GPIO 39/38/34/40/42/41` — completely untouched by the Header J3 `Pin 4`/`Pin 6` `CANBus` interface.)*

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

## 9. Captive Portal `/portals/` Workflow & Scope Notice

### Conflict-Free Captive Portal (`/portals/`)
- On LittleFS mount, FIELDHUB automatically creates **`/portals/`** and seeds a transparent, benign connectivity-check page (`/portals/lab_status.html`, zero login/password fields) if no `.html` files are present.
- **Zero Wi-Fi conflicts:** Starting a portal (`fh portal_start` or `evilportal -c start`) automatically stops active Wi-Fi scans, CSI Motion, Recon Mission, and yields Reticulum Wi-Fi UDP before switching to SoftAP mode (`172.0.0.1`). Stopping the portal (`fh portal_stop` or `stopscan`) tears down DNS + SoftAP and resets `WiFi.mode(WIFI_OFF)` so subsequent Wi-Fi tools start cleanly.
- Upload custom `.html` pages from Android (**Console -> Portals -> Upload .html to /portals/**) or select/start/stop any `/portals/*.html` file from either the Android APK or the Heltec OLED **`Portals`** submenu.
- Upstream CLI compatibility: `evilportal -c <start [-w <file.html>] | sethtml <file.html> | setap <ap_idx> | sethtmlstr>` looks in `/portals/<file.html>` first and falls back to `/<file.html>`.

### Scope & Protocol Safety Notes
- **Protected IoT Sensor Guardrail:** Any MAC marked `[PROTECTED]` in `/protected_macs.txt` (via `fh protect`, Android **MACs** tab, or Heltec OLED **MAC Lookup**) is protected at the firmware transmit layer; frames targeting a protected MAC or broadcast frames targeting an AP hosting a protected station are automatically blocked with `[GUARD] Blocked frame targeting a protected IoT MAC or its AP`.
- **BLE & Drone Boundaries:** Bluetooth Low Energy has no 802.11-style deauthentication frame, and active disruption of drones is unlawful and not provided in the FIELDHUB UI or macros. Drone monitoring uses passive FAA/ASTM F3411 **RemoteID** (`remoteid`) and local **OUI Vendor/Model** identification.
- Only execute active RF transmission or captive-portal tests inside an isolated, authorized lab environment you own.

---

## 10. FIELDHUB BLE & USB Control Commands (`fh` / `@fh`)

Intercepted directly by `fieldhub_heltec_ui.cpp` over BLE `CMD` (`7f1d0002-...`) or USB-C Serial before Marauder's CLI parser. Both `fh <cmd>` and `@fh <cmd>` prefixes are accepted.

| Command | Syntax | Description |
|---|---|---|
| `fh auth` | `fh auth <4-digit-PIN>` | Authenticates a wireless BLE session against the random 4-digit PIN displayed on the Heltec OLED (`@FH:AUTH_OK:` / `@FH:AUTH_ERR:`; 4 wrong attempts trigger a 10 s lockout). |
| `fh status` | `fh status` | Emits `@FH:STATUS:{...}` JSON (`fw`, scan state, dynamic `counts`, `chHist`, optional BT auto-stop timer, `stealth`, `canActive`, `watchCount`, `sentryOn`, `focus`, battery % & mV, external GPS, heap, PSRAM, LittleFS, uptime, Wi-Fi IP, Reticulum summary). |
| `fh results` | `fh results` | Emits `@FH:SCAN_RESULTS:{aps,stas,ble,ips,chHist}` containing the last 10 discovered SSIDs/APs, Stations/MACs, BLE devices, and LAN IPs (displayed 5 per page in Android `Results` and auto-saved as `scan_results_*.json`). |
| `fh focus` | `fh focus <ap\|sta\|ble\|ip\|clear> [id]` | Locks onto a single discovered AP index, Station index, BLE index, or IP address (marking it selected and filtering the Android console to matching lines) or clears focus. |
| `fh can` | `fh can start <125\|250\|500\|1000> [listen\|obd]` <br> `fh can obd [kbps]` <br> `fh can filter <hex\|clear>` <br> `fh can pinout\|status\|stop` | Controls ESP32-S3 hardware TWAI `CANBus` on Header J3 **`GPIO 4` (`TX`)** & **`GPIO 6` (`RX`)** (remains completely dormant/uninstalled at boot until started). Emits `@FH:CAN:{...}` with wiring pins, bitrate, FPS, OBD-II PIDs, and up to 16 recent unique `CANBus` IDs with cycle period (`dt`). |
| `fh watch` | `fh watch <MAC\|OUI\|SSID> <0\|1> [label]` | Adds (`1`) or removes (`0`) a MAC address, OUI prefix, or SSID from LittleFS `/watchlist.txt` for instant hit alerts and emits `@FH:WATCHLIST:{...}`. |
| `fh watchlist` | `fh watchlist` | Emits `@FH:WATCHLIST:{sentry,peer,items:[...]}` JSON listing current watchlist rules and LoRa Sentry state. |
| `fh sentry` | `fh sentry <0\|1> [peer32hex\|clear]` | Enables/disables Off-Grid 915 MHz LoRa Sentry forwarding (relays rate-limited Watchlist, `4/4` Auth, Flock, and RemoteID alerts to the configured Reticulum peer). |
| `fh stealth` | `fh stealth <0\|1>` | Persists and toggles **Stealth OLED Mode** (blanks SSD1306 after 3 s idle once unlocked while scans/BLE continue; wakes on PRG press or toast). |
| `fh net` | `fh net` | Emits `@FH:NET:{...}` JSON (Reticulum stack state, LoRa state, 32-hex node hash, RX/TX/RSSI/SNR, radio config, peers, recent messages). |
| `fh announce` | `fh announce` | Broadcasts a Reticulum node announce and flashes `RNS Announce` on the Heltec OLED. |
| `fh send` | `fh send <32-hex-hash> <message>` | Sends an encrypted Reticulum message (1–200 chars) to a discovered peer hash with delivery receipt tracking. |
| `fh radio` | `fh radio <0\|1> <freq> <bw> <sf> <cr> <pwr> [udp:0\|1]` | Validates US ISM parameters (`902–928 MHz`, BW `125/250/500`, SF `7–12`, CR `5–8`, SX1262 drive `-9..10 dBm`), persists to NVS, and reboots to apply. **Attach 915 MHz antenna before setting `<0|1>` to `1`.** |
| `fh ui` | `fh ui sync` <br> `fh ui nav <catId> [subIdx]` <br> `fh ui step <-1\|1>` <br> `fh ui select\|back` <br> `fh ui toast <text>` <br> `fh ui wd <0\|1>` | Drives and synchronizes the Heltec SSD1306 animated icon carousel (`wardriver`, `wifi`, `bluetooth`, `portals`, `lora`, `macs`, `macros`, `canbus`, `system`), flashes a toast overlay on OLED, or mirrors Phone-GPS Wardrive state (`wd 1`/`0`). Emits `@FH:UI:{...}`. |
| `fh portals` | `fh portals` | Refreshes `/portals/` (and legacy `/` `.html` files) and emits `@FH:PORTALS:{active,ap,running,files:[...]}`. |
| `fh portal_sel` | `fh portal_sel <file.html>` | Selects the active HTML file from `/portals/`, persists it in NVS, updates OLED, and emits `@FH:PORTALS:`. |
| `fh portal_ap` | `fh portal_ap <ssid>` | Sets and persists the SoftAP SSID (1–31 chars) used by `fh portal_start`. |
| `fh portal_start` | `fh portal_start [ssid]` | Cleanly stops competing Wi-Fi/CSI/Recon modes, yields Reticulum Wi-Fi UDP, and starts the captive portal SoftAP with the selected `/portals/` HTML file. |
| `fh portal_stop` | `fh portal_stop` | Stops DNS/SoftAP, resets `WiFi.mode(WIFI_OFF)`, and emits updated `@FH:PORTALS:` and `@FH:UI:`. |
| `fh portal_rm` | `fh portal_rm <file.html>` | Deletes an HTML file from `/portals/` (stopping the portal first if currently serving that file). |
| `fh targets` | `fh targets` | Emits `@FH:TARGETS:{aps:[...],ble:[...],oui:{builtin,custom,protected:[...]}}` enriched with Heltec's local OUI Vendor/Model database, Watchlist, Auth `4/4` status, and Protected IoT status. |
| `fh oui` | `fh oui <MAC or OUI>` | Resolves a 3-byte OUI (`AA:BB:CC`) or 6-byte MAC (`AA:BB:CC:DD:EE:FF`) against LittleFS `/oui_db.csv` and compiled-in `PROGMEM` entries; Android merges the result with its bundled 46,521-entry offline IEEE OUI DB, echoes `[OUI]` to console, and flashes Vendor on OLED. |
| `fh oui_add` | `fh oui_add <MAC_or_OUI>\|<Vendor>\|<Model>\|<Category>` | Appends or updates a custom exact-MAC or 3-byte OUI definition in LittleFS `/oui_db.csv` and refreshes `@FH:TARGETS:`. |
| `fh protect` | `fh protect <MAC> <0\|1> [label]` | Adds (`1`) or removes (`0`) a MAC address from LittleFS `/protected_macs.txt` (Protected IoT Sensor Guardrail) and syncs both OLED and Android immediately. |
| `fh flock_test` | `fh flock_test` | Triggers a 10-second simulated Mobile Car LPR / Flock alarm to bench-test Heltec's ~9 Hz strobing LED, flashing OLED takeover, Android radar SFX + haptics, Mute, and auto-clear. |
| `fh flock_mute` | `fh flock_mute [0\|1]` | Mutes (`1`), unmutes (`0`), or toggles the strobing Heltec LED and Android radar/haptics during an active Flock/LPRD alert **without stopping the flashing OLED display**. Resets automatically on the next encounter. |
| `fh flock_hold` | `fh flock_hold <5-60>` | Sets and persists the auto-clear timeout in seconds after the last detected Flock/LPRD packet (default `10` s; repeats continuously while still in range). |
| `fh flock_clear` | `fh flock_clear` | Immediately clears an active Flock/LPRD proximity alarm across Heltec and Android. |
| `fh put_begin` / `put_data` / `put_end` / `put_abort` | `fh put_begin <path>` <br> `fh put_data <base64>` <br> `fh put_end` | Safe chunked Base64 BLE file uploader restricted strictly to `/portals/*.html` (max 48 KB), `/oui_db.csv` (max 256 KB), and `/protected_macs.txt` (max 16 KB). Atomically replaces target file and reloads portals/OUI DB on completion. |
| `fh files` | `fh files` | Emits `@FH:FILES:[...]` listing user capture files on LittleFS (excluding system, portal, watchlist, and OUI DB files). |
| `fh dl` / `fh dl_cancel` / `fh rm` | `fh dl <path>` / `fh dl_cancel` / `fh rm <path>` | Streams a capture file over BLE `DATA` with CRC32 verification, cancels an active transfer, or deletes a capture file. |
| `fh macros` / `macro_set` / `macro_run` | `fh macros` <br> `fh macro_set <0-5> <name>\|<cmds with \n>` <br> `fh macro_run <0-5>` | Lists, edits (max 20-char name, 500-char body with `wait <ms>`), or executes the 6 NVS macro slots. |
| `fh bt_timer` | `fh bt_timer <0-3600>` | Sets and persists the default optional BT auto-stop timer (`0` [default] = untimed live concurrent BLE scan until `stopscan`; `1–3600 s` = auto-stop countdown while keeping the Android BLE link live). |
| `fh wifi_join` / `fh wifi_off` | `fh wifi_join <ssid>\|<pass>` / `fh wifi_off` | Joins or disconnects Wi-Fi STA for optional Reticulum UDP bridging (cleanly stops any running portal first). |
| `fh stop` | `fh stop` | Aborts macros/downloads/uploads, clears active Flock/LPRD alarm, stops CAN/Recon/CSI/Portal/scans, executes `stopscan`, and restores BLE if temporarily suspended by an exclusive operation. |
| `fh ping` | `fh ping` | Returns `@FH:ACK:{"cmd":"ping"}` link heartbeat. |

---

## 11. Local OUI CSV Format (`/oui_db.csv`)

You can import custom vendor/model CSV files from GitHub directly via **Console -> MACs -> Import OUI CSV** (uploaded over BLE to `/oui_db.csv`). Supported CSV line formats (header lines and `#` comments are ignored automatically):

```csv
# Exact 6-byte MAC override (highest priority) or 3-byte OUI prefix
AA:BB:CC:DD:EE:FF,Shelly,Temp & Humidity Plus,IoT
60:60:1F,DJI,Mavic / Phantom / Mini,UAS
24:6F:28,Espressif,ESP32 Sensor Node,IoT
# Standard 2-column IEEE OUI CSVs are also accepted (Model defaults to Generic):
DC:A6:32,Raspberry Pi Trading
```

---

## 12. CANBus (ESP32-S3 TWAI — Header J3 `Pin 4` & `Pin 6`)

FIELDHUB `v3.1.1` includes a dedicated **`CANBus`** category on both the Heltec OLED carousel and the Android **Console** deck (plus the full-screen **`Live CANBus Monitor`** dialog) powered by the ESP32-S3 hardware TWAI controller (`CAN 2.0B`). The TWAI driver remains **completely dormant/uninstalled at boot** and only runs when manually started.

### Exact Heltec V4.3 R2 Wiring (Header J3 — GNSS `GPIO 38`/`39` Untouched)

| CANBus Signal | External 3.3 V Transceiver (`SN65HVD230` / `TJA1051T/3`) | Heltec Header J3 Pin | Notes |
|---|---|---:|---|
| **`CANH`** | Transceiver `CANH` <-> Transceiver `TXD` (`D`) | **`Pin 4`** (`GPIO 4`, `CAN_TX`) | Displayed on OLED as `CANH -> XCVR -> Pin 4` |
| **`CANL`** | Transceiver `CANL` <-> Transceiver `RXD` (`R`) | **`Pin 6`** (`GPIO 6`, `CAN_RX`) | Displayed on OLED as `CANL -> XCVR -> Pin 6` |
| **Power / Ref** | `VCC` = `3V3`, `GND` = `GND` | `3V3` / `GND` | Share `GND` with vehicle OBD-II or **CANable 2.0** bench bus |

> **Electrical Safety:** Never connect raw differential automotive `CANH`/`CANL` lines directly to `3.3 V` ESP32-S3 pins. Always use a `3.3 V` CAN transceiver module (`SN65HVD230` or `TJA1051T/3`) and confirm bus termination (`120 Ω` on bench rigs with **CANable 2.0**).

### Modes & Commands
- **Safe Passive Listen (`TWAI_MODE_LISTEN_ONLY`, default):** Zero ACK / zero bus interference. Supports `125`, `250`, `500` (standard OBD-II), and `1000` kbps (`fh can start <kbps> listen`).
- **Read-Only OBD-II Telemetry (`fh can obd [500]`):** Sends standard read-only SAE J1979 Mode 01 diagnostic PID requests (`0x7DF` -> `0x7E8`: RPM, Vehicle Speed, Coolant Temp, Throttle %, Engine Load) at 1 Hz — rendered live on Android's 5-gauge OBD-II dashboard.
- **Live Monitor, Byte-Diff Highlighting & Exports:** Open **`CANBus -> Live CANBus Monitor`** for SavvyCAN-style per-byte change highlighting, per-ID cycle timing (`dtMs` / Hz), tap-to-filter (`fh can filter <HEX>` / `fh can filter clear`), and one-tap **SocketCAN `candump` (.log) & SavvyCAN (.csv)** export to Captures & `Downloads/FIELDHUB/`.
- **Pinout Display:** Run `fh can pinout` or select **`CANBus -> Wiring Pins`** on Heltec OLED to display the full-screen `Pin 4` / `Pin 6` wiring reminder.

---

## 13. Watchlist (`/watchlist.txt`) & Off-Grid 915 MHz LoRa Sentry

- **Watchlist (`/watchlist.txt`):** Store up to 24 MAC addresses, 3-byte OUIs, or SSIDs (`fh watch <key> 1 [label]`, or tap **Watch** on any device in **Console -> MACs** or **Results**). Whenever a matching device appears during scanning, FIELDHUB triggers an OLED toast, LED blink, and Android alert (`@FH:EVENT:{"type":"watch_hit"}`).
- **Off-Grid 915 MHz LoRa Sentry (`fh sentry 1 <32-hex-peer>`):** With a **915 MHz antenna attached** and LoRa enabled, configure a Reticulum peer hash in **LoRa RNS** to forward rate-limited alerts (Watchlist hits, `4/4` Auth captures, Flock detections, and RemoteID events) over 915 MHz LoRa even when out of BLE/cellular range.
- **Remote `@status` Telemetry Query:** Send `@status` (or `status?`) over Reticulum from a remote node and the Heltec automatically replies with a compact status line (`FH v3 Bat:..% Scan:.. AP:.. BT:.. 4/4:.. CAN:..`).
