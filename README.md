# CanBlinker

A CAN bus overlay for the **KTM 890 Adventure R**. It connects to a cheap
ELM327 Bluetooth OBD2 dongle, puts it into raw CAN monitor mode, and (Phase 2)
draws a floating turn-signal overlay on top of the DMD2 navigation app.

- **Phase 1 (built):** CAN sniffer + session logger for PID discovery.
- **Phase 2 (scaffolded):** `TYPE_APPLICATION_OVERLAY` blinker arrows, driven by
  a table-driven decoder. Wired and working — just needs the blinker frame ID
  added to the decode table once you discover it.

Zero third-party runtime dependencies: pure Kotlin + Android framework. No
AndroidX, no Compose, no coroutines.

---

## Hardware setup

```
KTM 890R 6-pin diagnostic port
      │
   OBD2 Y-splitter
      ├── vLinker MC+  → DMD2 (already paired, leave it alone)
      └── ELM327 clone → CanBlinker  (this app)
```

Pair the **second** ELM327 in Android Settings → Bluetooth first (PIN `1234`).
It pairs as Classic Bluetooth (RFCOMM/SPP). The app only lists already-paired
("bonded") devices — it does not scan.

---

## Project layout

```
app/src/main/java/cc/cloudshift/canblinker/
  core/        CanFrame, CanRepository (shared state between service & UI)
  elm/         Elm327       — init commands + line parsing (pure, unit-tested)
  bluetooth/   BluetoothCanClient — RFCOMM socket + streaming read loop
  decoder/     SignalSpec, SignalTable, FrameDecoder  ← add new PIDs here
  service/     CanConnectionService (BT + logging), OverlayService (Phase 2),
               SessionLogger
  ui/          MainActivity
app/src/test/  DecoderTest  — JVM tests for the parser & bit helpers
```

Data flow:

```
ELM327 ──BT──> BluetoothCanClient ──> CanConnectionService.handleFrame()
                                          ├─> CanRepository.addFrame()   → on-screen log
                                          ├─> FrameDecoder.decode()      → CanRepository.signals → OverlayService
                                          └─> SessionLogger.write()      → capture file
```

The two services share nothing directly: the overlay only *reads*
`CanRepository`, so you can add/remove it independently of the connection.

---

## Build

**Easiest path (recommended, especially if you're new to Android):**

1. Install [Android Studio](https://developer.android.com/studio).
2. `File → Open` this folder. Android Studio downloads the SDK, generates the
   Gradle wrapper, and syncs automatically.
3. Build the APK: `Build → Build Bundle(s)/APK(s) → Build APK(s)`.
   Output: `app/build/outputs/apk/debug/app-debug.apk`.

> **JDK note:** This project uses Android Gradle Plugin 8.13 (Gradle 8.13,
> Kotlin 2.2, compile/target SDK 36). AGP needs **JDK 17+**; Android Studio ships
> its own JDK (21), so use it. Don't build from the command line with your system
> `java` (26) — it isn't a tested AGP JDK.

**Command line:** Once Android Studio has generated `gradle/wrapper/gradle-wrapper.jar`
(or if you have Gradle installed, run `gradle wrapper` once), you can:

```bash
./gradlew assembleDebug      # build the debug APK
./gradlew test               # run the JVM unit tests (parser/decoder)
./gradlew installDebug       # build + install onto a connected device
```

---

## Sideload onto the DMD2 tablet

The DMD2 tablet is just an Android device. Enable **Developer options** on it
(Settings → About → tap *Build number* 7×), then **USB debugging**.

```bash
# from this repo, with the tablet plugged in over USB (adb is already on your Mac)
adb devices                                  # confirm the tablet shows up
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

No USB? Copy the `.apk` to the tablet (USB storage / cloud / `adb push`) and tap
it in a file manager to install (allow "install from unknown sources").

---

## Permissions to enable manually

The app requests Bluetooth + notifications at first launch. Two things need
manual attention:

| Permission | When | How |
|---|---|---|
| **Nearby devices / Bluetooth** | First launch (Android 12+) | Tap *Allow* in the prompt |
| **Notifications** | First launch (Android 13+) | Tap *Allow* (needed for the foreground service) |
| **Display over other apps** | Before using the overlay | App deep-links you to the toggle; flip it on for CanBlinker. Settings → Apps → CanBlinker → *Display over other apps* |

If Bluetooth is off, the app tells you — turn it on in system Settings.

---

## Run a sniffer capture session

Goal of Phase 1: capture labeled CAN logs so you can diff them to find unknown
PIDs (starting with the **blinker** frame).

1. Key the bike on (engine off is fine; the CAN bus is live).
2. Open CanBlinker. Pick your ELM327 from the dropdown → **Connect**.
   Status goes `Connecting…` → `Streaming (STMA…)`. Frames scroll in the log.
   - The app sends `ATZ, ATE0, ATL0, ATH1, ATSP6`, then `STMA`
     (auto-falls back to `ATMA` on clones that reject ST commands). `ATH1`
     keeps CAN IDs on every frame; spaces are left on for robust parsing.
3. Tap **Start session** — everything from here is written to a file.
4. **Isolate one signal at a time.** For the left blinker:
   - Tap **Mark** (drops a timestamped marker), flick the left blinker ON,
     let it flash ~5×, turn it OFF, tap **Mark** again.
   - Do *nothing else* during the window so the only thing changing is the blinker.
5. **Stop session**. A toast shows the file path.

### Pull the capture off the tablet

```bash
adb pull /sdcard/Android/data/cc.cloudshift.canblinker/files/sessions/ ./sessions
```

### File format (easy to grep/diff)

```
# epochMillis,id,dlc,data
1719600000123,129,8,00 11 22 33 44 55 66 77
# MARK 1719600005000 event @1719600005000
```

### Find the blinker bit

Compare frames in the "blinker on" window vs "blinker off" window for a byte or
bit that toggles with the flash cadence. E.g. with `awk`/`sort`:

```bash
# which IDs even appear, and how often
cut -d, -f2 sessions/session-*.log | grep -v '^#' | sort | uniq -c | sort -rn

# watch one candidate ID change over time
grep ',2A0,' sessions/session-*.log
```

Once you've found it (say ID `0x2A0`, byte 1, bit 0 = left), add **one line** to
`decoder/SignalTable.kt`:

```kotlin
SignalSpec(BLINKER_LEFT,  0x2A0) { it.bit(8) },   // byte 1, bit 0  → global bit 8
SignalSpec(BLINKER_RIGHT, 0x2A0) { it.bit(9) },   // byte 1, bit 1  → global bit 9
```

Rebuild — the overlay arrows now blink for real. No other code changes.

---

## Phase 2: the overlay

Tap **Overlay** in the app. First time, it sends you to enable *Display over
other apps*; flip it on and tap **Overlay** again. The overlay has two modes:

- **Placement** (how it starts): dim ghost arrows you can see and **drag** to
  position over DMD2.
- **Locked**: **long-press** the overlay to lock it. Now the arrows are
  **completely hidden** until a blinker fires, and the window is
  touch-transparent so DMD2 receives every tap. When a blinker is active, the
  matching arrow flashes at the cadence; otherwise nothing is drawn.

To reposition later, toggle **Overlay** off then on — it returns to placement
mode. Arrows light up only when `blinker_left` / `blinker_right` read non-zero,
i.e. as soon as you've added the PID above.

Adding more widgets later (gear, RPM redline flasher, coolant) is the same
pattern: add a `SignalSpec` to the table, read `CanRepository.signal("name")`
wherever you want to display it.

---

## ⚠️ The pre-loaded CAN IDs are UNVERIFIED

`SignalTable.kt` ships with KTM 790/890 community-research IDs (throttle `0x120`,
gear `0x129`, brakes `0x290`/`0x12B`, riding mode/ABS `0x450`) as **starting
points only**. Byte order and scaling vary by model year/ECU. Verify each
against your own captures before trusting it.

---

## Safety

Glance only. Don't operate the app while riding. The overlay is for ambient
at-a-glance info, not interaction.
