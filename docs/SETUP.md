# Setup & Build Guide

This guide covers setting up, building, testing, signing, and installing **LTDZ-35-4400M** from source.

---

## Prerequisites

- **JDK 17** (required by Android Gradle Plugin `8.13.1`)
- **Android SDK** with:
  - Platform **API 36** (`compileSdk = 36`, `targetSdk = 36`)
  - Minimum supported device: **Android 7.0 (API 24)**
  - Build-Tools **36.0.0** (or newer) for `zipalign` and `apksigner`
- **Gradle 8.14+** (or **Android Studio** Ladybug / Meerkat+)
- **USB OTG adapter** (optional, required only for real LTDZ 35–4400M hardware)

---

## Option A: Build with Android Studio

1. Open Android Studio and select **Open**.
2. Choose the repository root folder: `unofficial_LTDZ-35-4400M_analyzer_software/`.
3. Wait for Gradle Sync to finish (ensure Gradle JDK is set to **JDK 17** in **Settings → Build, Execution, Deployment → Build Tools → Gradle**).
4. Connect your Android phone with **USB Debugging** enabled (or start an emulator).
5. Click **Run** (`Shift + F10`).

---

## Option B: Build from Command Line

1. Configure your Android SDK path in `local.properties` at the repository root (this file is gitignored):

   ```properties
   sdk.dir=/path/to/Android/Sdk
   ```

2. Run unit tests and build the release APK:

   ```bash
   export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
   gradle testReleaseUnitTest assembleRelease --no-daemon
   ```

   Output unsigned APK:
   ```text
   app/build/outputs/apk/release/app-release-unsigned.apk
   ```

3. Align and sign the APK (example using the local Android debug keystore for personal testing):

   ```bash
   BT="$ANDROID_SDK_ROOT/build-tools/36.0.0"
   UNSIGNED="app/build/outputs/apk/release/app-release-unsigned.apk"
   ALIGNED="app/build/outputs/apk/release/app-release-aligned.apk"
   SIGNED="LTDZ-35-4400M-release.apk"

   "$BT/zipalign" -f -p 4 "$UNSIGNED" "$ALIGNED"
   "$BT/apksigner" sign \
     --ks "$HOME/.android/debug.keystore" \
     --ks-pass pass:android \
     --ks-key-alias androiddebugkey \
     --key-pass pass:android \
     --out "$SIGNED" "$ALIGNED"

   "$BT/apksigner" verify --print-certs "$SIGNED"
   ```

   > For Play Store or public release distribution, generate and use your own release keystore instead of `debug.keystore`. Never commit `.keystore` or `.jks` files.

---

## Installing via ADB

```bash
adb devices -l
adb install -r LTDZ-35-4400M-release.apk
adb shell am start -n com.srj.ltdz/.MainActivity
```

### Troubleshooting ADB Install
- **`INSTALL_FAILED_VERIFICATION_FAILURE`:** Some phones (e.g., Oppo/ColorOS, Realme, Xiaomi) block wireless/USB installs via **Verify apps over USB** or Play Protect. Unlock the phone screen, accept any install prompt, or copy the APK to `/sdcard/Download/` and install it manually:
  ```bash
  adb push LTDZ-35-4400M-release.apk /sdcard/Download/
  ```
