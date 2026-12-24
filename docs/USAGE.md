# Usage Guide

**LTDZ-35-4400M** uses a distraction-free, full-screen landscape layout with two movable floating radial dot menus.

---

## Controls Overview

### 1. Action Dot (Bottom-Right)
A glowing circular floating dot controls live actions:
- **Green ring/dot:** Idle
- **Red ring/dot:** Sweeping active
- **Drag:** Move the dot anywhere on screen. Its position is saved automatically.
- **Hold (~180 ms) & slide** (or **tap** to toggle open) to reveal 4 options in a half-circle:
  - **▲ MAX:** Toggle Max Hold trace
  - **▼ MIN:** Toggle Min Hold trace
  - **↺ CLR:** Clear Max/Min Hold traces
  - **▶ Run / ■ Stop:** Start or stop continuous sweeping

### 2. Tabs Dot (Top-Left `☰`)
Positioned near the left edge and also freely draggable:
- **Hold & slide** (or **tap**) to fan out all **9 setting tabs** in a non-overlapping two-tier radial menu:
  - **FREQ:** Edit `Center`, `Start`, `Stop` (MHz), `Full range`, `Marker to center`
  - **SPAN:** Edit `Span` (MHz), **Span Adjuster rotary knob** + `−` / `+`, `Zoom in`, `Zoom out`, `Full range`
  - **AMPT:** Toggle `Auto scale`, edit `Ref level` and `Scale/div`
  - **SWEEP:** Start/Stop, edit `Points`, select `Averaging` (`Off` / `4` / `16`)
  - **TRACE:** Toggle `Max hold`, `Min hold`, `Clear hold`
  - **MARKER:** Toggle `Marker`, `Marker to center`, `Marker off`
  - **PEAK:** `Peak search`, `Next peak`, `Marker to center`
  - **GEN:** Set `Generator freq` (MHz), toggle RF `Output`, view live `Reading` plot
  - **SYS:** Select `Port` (USB board or `Simulator`), `Refresh ports`, `Style`, `Theme`, `Presets`, `About`

### 3. Editing Values (Native Keyboard)
- Tapping a tab opens its **floating panel** on the right.
- Each editable field has its own native numeric/decimal `EditText`.
- Tap the box to open the Android keyboard, enter a value, and press **Done** (or tap **✓**).
- Frequency fields include quick-apply **GHz**, **MHz**, and **kHz** buttons.

### 4. Chart Gestures
- **2-finger pinch:** Zoom Span in or out centered right between your fingers.
- **1-finger touch & drag:** Display live crosshair with exact frequency and dBm readout.

### 5. System Bars
- The app runs full-screen edge-to-edge and automatically hides the status and navigation bars after **2 seconds**.
- Swipe from the top or bottom edge anytime to peek at battery, Wi-Fi, signal, or clock; they auto-hide again after 2 seconds.

---

## Using the Built-in Simulator

1. Open **`☰` → `SYS` → Port**.
2. Choose **Simulator**.
3. Hold the **Action Dot** and slide to **▶ Run**.

---

## Importing Custom Calibration

1. Prepare a `calibration.toml` file with your board's measured constants.
2. Open **`☰` → `SYS` → About → Import calibration.toml**.
3. Select the file using the Android document picker.
4. To revert, tap **Reset calibration** in the same dialog.
