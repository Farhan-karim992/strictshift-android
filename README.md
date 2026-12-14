# StrictShift (`BossYellingAtMe`) — ADHD-Friendly Android Time-Slot & Accountability Scheduler

A native Android task execution, workday time-blocking, and science-backed hydration app designed around **ADHD time blindness**, **task-initiation friction**, and **strict external accountability**.

> Packaged locally under the playful **`BossYellingAtMe`** launcher name for its optional **"Ruthless Boss" harassment mode**.

---

## Core Capabilities

### 1. Boss Time-Slot Auto-Scheduler (`8-Hour Morning Shift` + Considerate Pacing)
- **Dump tasks, get assigned windows:** Enter one task or a multi-line batch (`;` or newline-separated) and let the scheduler pack open work into non-overlapping time slots (`Slot #1`, `Slot #2`, ...) formatted in your device's **local 12-hour/24-hour clock**.
- **8-Hour Job Shift Windows:** Presets for **`8 AM 8h`** (`8:00 AM – 4:00 PM`), **`9 AM 8h`**, **`10 AM 8h`**, or flexible **`Now`** mode.
- **Anti-Burnout Interleaving & Healthy Breaks:** Alternates lighter (`≤ 20m`) and heavier focus blocks (`🎲 Shuffle Slots`), injects randomized human breathers (`5–8m` Quick Breather, `8–12m` Water & Stretch, `14–20m` Recharge Break after deep work), and protects **Lunch (`1:00–1:45 PM`)** and **Afternoon Tea (`4:00–4:20 PM`)** windows.

### 2. "Ruthless Boss" Accountability & Same-Day Skip Enforcement
- **5-Minute Idle Roast Loop (`ACTION_MISSED_TASK`):** When open tasks exist for today and no focus timer is running, `AlarmManager` sends escalating insults every 5 minutes via a dedicated `boss_harass_channel` (`USAGE_ALARM` audio + heavy multi-burst vibration) — and pauses automatically once you tap **`▶ Start`** or **`⚡ 5m`**.
- **Angry Auto-Reschedule on Missed/Skipped Slots:** Missing or skipping an assigned slot increments your `🤬 Skip` strike counter, surfaces a live Boss roast banner, and **forces the skipped work onto the next open slot on the same day** (never letting skipped work escape to tomorrow) while promoting your next task onto the **`Now`** tab.
- **Lock-Screen Actions:** Notifications include **`✓ Finished!`**, **`Beg +15m`**, and **`⏭ Re-Slot`** broadcast actions (`ReminderReceiver`) plus reboot recovery (`BootReceiver`).
- **Switchable Tone:** Toggle **`🤬 Harsh ON`** / **`🙂 Gentle`** directly from the Boss banner.

### 3. Single-Task Focus Mode (`Now` Tab)
- **One Card, One Countdown:** Circular progress ring that escalates color (`Teal` → `Amber` → `Orange` → `Red`), **`⚡ 5m`** low-friction starter sprint, collapsible 3-step micro-checklist, and real-time synthesized **Brown Noise** (`AudioTrack` PCM synthesis in `BrownNoisePlayer`).

### 4. Weekly Schedule Import (`.txt`, `.csv`, `.ics`, `.docx`, `.json`)
- **Upload File or Paste Text:** Built-in `WeeklyScheduleParser` reads plain text day headers/lines, CSV/TSV spreadsheets, `.ics` iCalendar `VEVENT` schedules (`DTSTART`/`DTEND`/`RRULE:BYDAY`), `.docx` (`word/document.xml` via `ZipInputStream`), and JSON.
- **7-Day Overview & Auto-Sync:** Stores your full week locally in `SchedulerStore` and automatically loads today's scheduled work onto the Boss timeline each day.

### 5. Science-Backed Hydration Tracker (`Water` Tab)
- Computes personalized daily fluid target (`L`, `250 mL` glasses, and safe `35–75m` spacing capped around ~800 mL/hr kidney absorption) from body weight, daily activity minutes, and climate (`Mild` / `Warm` / `Hot`), paired with high-priority lock-screen water nudges (`I Drank 1 Glass ✓` / `Snooze 15m`) and quick **Meds** / **Food** check-ins.

---

## Tech Stack & Architecture

- **Language & UI:** Kotlin (`2.3.20`), Jetpack Compose + Material 3 (`Compose BOM 2026.03.01`), Edge-to-Edge `SystemBarStyle.dark`
- **Architecture:** Single-Activity MVVM (`MainActivity`, `SchedulerViewModel` with `StateFlow`, pure domain functions in `Models.kt` & `WeeklyScheduleParser.kt`, local persistence via `SharedPreferences` JSON in `SchedulerStore.kt`)
- **Background Alarms & Audio:** Android `AlarmManager` (`setExactAndAllowWhileIdle`), `BroadcastReceiver` (`ReminderReceiver`, `BootReceiver`), `NotificationCompat` channels (`hydration_channel`, `focus_channel`, `boss_channel`, `boss_harass_channel`), `AudioTrack` brown-noise synthesizer
- **SDK Targets:** `minSdk = 24`, `compileSdk = 36`, `targetSdk = 36`, Java 17 toolchain

### Project Layout
```text
app/src/
├── main/
│   ├── AndroidManifest.xml
│   ├── kotlin/com/farhan/scheduler/
│   │   ├── MainActivity.kt
│   │   ├── alarm/
│   │   │   ├── BootReceiver.kt
│   │   │   ├── ReminderReceiver.kt
│   │   │   └── ReminderScheduler.kt
│   │   ├── audio/
│   │   │   └── BrownNoisePlayer.kt
│   │   ├── data/
│   │   │   ├── Models.kt                # Shift scheduler, breaks, roasts, hydration science
│   │   │   ├── SchedulerStore.kt        # Local SharedPreferences persistence
│   │   │   └── WeeklyScheduleParser.kt  # .txt / .csv / .ics / .docx / .json parser
│   │   └── ui/
│   │       ├── FarhanSchedulerApp.kt    # Now, Plan, Water Compose screens
│   │       └── SchedulerViewModel.kt    # Timer tick loop, alarm wiring, UI state
│   └── res/values/strings.xml
└── test/kotlin/com/farhan/scheduler/
    └── HydrationPlanTest.kt             # Unit tests for shifts, breaks, roasts & parser
```

---

## Build & Run Locally

```bash
# Run unit tests
./gradlew testDebugUnitTest

# Build debug APK
./gradlew assembleDebug

# Install onto a connected Android device or emulator
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
