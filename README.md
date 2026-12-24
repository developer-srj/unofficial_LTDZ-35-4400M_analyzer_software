# LTDZ-35-4400M Analyzer Software (Unofficial Android App)

Standalone, zero-dependency Android spectrum analyzer app for **LTDZ 35–4400 MHz** RF spectrum analyzer boards over USB OTG.

[Platform](https://developer.android.com/) Version [License](LICENSE)

> **Created by** [**developer\_srj**](https://github.com/developer-srj/unofficial_LTDZ-35-4400M_analyzer_software) Inspired by [Pakespec](https://github.com/Pakequis/pakespec) (MIT License) by Rodrigo Feliciano (Pakequis).

---

## Features

- **Full-screen landscape spectrum view** with edge-to-edge display and system bars (battery, Wi-Fi, signal, clock) that auto-hide after 2 seconds.
- **Zero third-party runtime dependencies** — all USB serial drivers, protocol framing, simulator, calibration, and Canvas rendering are bundled directly.
- **Movable floating radial dot menus** (no bulky toolbars or overlays):
    - **Action Dot (bottom-right):** Hold \& slide (or tap) to open **MAX Hold**, **MIN Hold**, **Clear Hold**, and **Run / Stop** in a half-circle fan. Drag anywhere to reposition (saved automatically).
    - **Tabs Dot (top-left** **`☰`):** Hold \& slide (or tap) to fan out **FREQ**, **SPAN**, **AMPT**, **SWEEP**, **TRACE**, **MARKER**, **PEAK**, **GEN**, and **SYS** in a collision-free two-tier radial menu.
- **Floating right settings panel:** Opens cleanly when a tab is selected; every parameter has its own inline **native Android keyboard** `EditText`, `✓` apply button, and `GHz` / `MHz` / `kHz` quick-unit buttons for frequencies.
- **Dedicated Span Adjuster** (rotary knob + `−` / `+` + Zoom In / Out + Full Range) inside the **SPAN** tab.
- **2-finger pinch zoom** directly on the spectrum chart around the focal frequency between your fingers, plus **1-finger touch crosshair readout**.
- **Multiple view styles \& themes:** Bench, Classic, Instrument, Modern; Dark, Light, Phosphor themes and presets.
- **Built-in Simulator** so you can test every feature without connecting hardware.
- **Signal Generator mode** with live raw reading plot and automatic RF-off on pause.
- **Custom calibration import** (`calibration.toml`) from the About dialog.

---

## Screenshots

> 

| Full-screen Spectrum View | Tabs Radial Menu |
| :---: | :---: |
| Spectrum View | Tabs Radial Menu |

| Action Dot Half-Circle Menu | Floating Settings \& Span Knob |
| :---: | :---: |
| Action Dot Menu | Span Settings Panel |

---

## Quick Start

### 1. Install the APK

1. Download **`LTDZ-35-4400M-v0.1.0.apk`** from the [Releases page](https://github.com/developer-srj/unofficial_LTDZ-35-4400M_analyzer_software/releases/latest) (or build it using [docs/SETUP.md](docs/SETUP.md)).
2. Enable **Install from unknown sources** on your Android 7.0+ phone.
3. Install the APK and open **LTDZ-35-4400M**.

### 2. Connect Hardware (or Use Simulator)

- **Hardware:** Plug your LTDZ 35–4400M board into your phone using a **USB OTG adapter**. Grant USB permission when prompted.
- **No hardware handy:** Open the **Tabs Dot (`☰`) →** **`SYS`** **→ Port → Simulator**.

### 3. Start Sweeping

- Hold \& slide (or tap) the **Action Dot** (bottom-right) and pick **▶ Run**.
- Pinch with **two fingers** on the chart to zoom in/out.
- Touch and drag with **one finger** to read exact frequency and dBm at any point.

---

## Documentation

| Guide | Description |
| --- | --- |
| [docs/SETUP.md](docs/SETUP.md) | Prerequisites, Android Studio setup, CLI Gradle build, unit tests, signing \& ADB install |
| [docs/USAGE.md](docs/USAGE.md) | Complete control guide: radial dots, tabs, pinch zoom, markers, generator, calibration |
| [docs/HARDWARE.md](docs/HARDWARE.md) | Supported LTDZ 35–4400M boards, OTG wiring tips, and bundled USB serial drivers |

---

## Project Structure

```
unofficial_LTDZ-35-4400M_analyzer_software/
├── app/
│   ├── build.gradle.kts
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── assets/
│       │   ├── java/com/srj/ltdz/
│       │   │   ├── MainActivity.kt
│       │   │   ├── core/          # Protocol, Board, SimBoard, Trace, Scale, Calibration, Settings, Theme
│       │   │   ├── ui/            # SpectrumCanvasView, RadialDotMenuView, KnobView
│       │   │   └── usb/           # CH34x, CP210x, FTDI, PL2303, CDC-ACM drivers
│       │   └── res/               # Adaptive icons, strings, styles, USB device_filter.xml
│       └── test/                  # JUnit unit tests (CoreTest.kt)
├── docs/
│   ├── SETUP.md
│   ├── USAGE.md
│   ├── HARDWARE.md
│   └── screenshots/
├── gradle/
├── build.gradle.kts
├── settings.gradle.kts
├── gradle.properties
├── LICENSE                        # Apache License 2.0
└── README.md
```

---

## Building from Source (Quick)

Requires **JDK 17+**, **Android SDK (compileSdk 36)**, and **Gradle 8.14+** (or Android Studio):

```
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
gradle testReleaseUnitTest assembleRelease
```

For full signing, alignment, and `adb install` instructions, see [docs/SETUP.md](docs/SETUP.md).

---

## Inspiration \& Credits

- Inspired by [**Pakespec**](https://github.com/Pakequis/pakespec) by **Rodrigo Feliciano (Pakequis)** (MIT License).
- Original LTDZ 35–4400M protocol documentation and calibration methodology originate from the Pakespec project.

---

## License

This repository is distributed under the **Apache License, Version 2.0**. See [LICENSE](LICENSE) for full details.
