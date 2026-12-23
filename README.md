# Reframe

A minimal, Camera2-native Android camera app focused on Open Gate 4:3 capture, log video profiles, manual exposure controls, and clean device-wide compatibility—paired with an interactive React + Vite web preview.

**Current version:** `v0.4.72` (`versionCode 13`)  
**Package ID:** `app.reframe.camera`  
**Minimum Android:** Android 9.0 (API 28) · **Target SDK:** 35

---

## Features

### Native Camera2 Engine (`android/`)
- **Multi-lens discovery & probing:** Automatically detects official logical, physical, and auxiliary OEM camera IDs (including Xiaomi/Redmi/POCO ultra-wide lenses) while preferring standalone autofocus sensors so fixed-focus macro lenses never hijack `1×`, `2×`, or `5×` zoom stops.
- **Photo, RAW & Video modes:**
  - **Photo:** JPEG, HEIC (when supported), and PNG with `4:3`, `16:9`, `1:1`, and `Full` aspect ratios and selectable capture resolutions.
  - **RAW:** DNG capture gated by hardware `RAW` capability.
  - **Video:** Open Gate `4:3` (`4K`, `3.2K`, `2.8K`, `2K`, `1440`, `1080`) and `16:9` (`4K`, `1440p`, `1080p`, `720p`) presets with `24 / 25 / 30 / 60 fps` detection and `10–200 Mbps` bitrate control.
- **Video profiles & tone curves:**
  - `Standard 709`, `Flat Neutral`, `DirectLog`, `Canon Log`, `Samsung Log` (2025 white paper piecewise anchors), `Sony S-Log3` (official OETF), and native `HLG 10-bit` HDR on Android 13+ lenses.
  - Adjustable Log Lift control to fine-tune curve brightness per sensor.
- **Auto-detected video encoders:** Supports `AUTO`, `HEVC (H.265)`, `H.264 / AVC`, `AV1`, and `MPEG-4 SP` based on device hardware encoders, with automatic fallback chains so recording works reliably on budget and flagship chipsets.
- **Manual Pro controls:** EV, Shutter Speed / Shutter Angle, ISO, White Balance (Kelvin + Tint), and Manual Focus (with smooth reset back to continuous Auto), plus capability-gated ISP controls (NR, Edge, Shading, Distortion, Hot Pixel, Aberration).
- **Viewfinder assists:**
  - Adaptive **Focus Peaking** (240px Sobel + Laplacian edge map with dynamic noise floor, plus optional Auto Peaking in manual focus).
  - Crisp native-resolution diagonal **Sensor Clipping Zebras** for clipped highlights and crushed shadows.
  - Composition grids (`3×3`, Golden, Cross), frame guides, horizon level, and live EV info badge.
- **Orientation-aware UI:** Rotating icons, Quick Tools drawer tiles, AE/AF lock reticle, and a landscape floating `REC` pill positioned cleanly along the viewfinder edge without clipping into the status bar.
- **Smooth zoom & haptics:** Combined optical/digital zoom pill and rotary arc dial with auto-hide and tactile haptic ticks.
- **Smart front camera:** Hardware face detection with optional Auto Wide selfie switching that yields to manual zoom choices.
- **Presets & backups:** Export and import camera presets as JSON with cross-version compatibility between builds and the web preview.
- **Diagnostics & safety:** Built-in Camera2 ID diagnostics screen and crash guard with copyable stack traces if a vendor HAL misbehaves.

### Interactive Web Preview (`src/`)
- Browser-based React + TypeScript + Tailwind CSS preview mirroring Reframe's framing guides, lens controls, dial strip, scopes overlay, video profile math, and settings structure.

---

## Project Structure

```text
.
├── android/                        # Native Kotlin + Jetpack Compose Camera2 app
│   ├── app/
│   │   ├── build.gradle.kts        # App config, versioning & deterministic signing
│   │   ├── reframe-debug.p12       # Shared debug keystore for seamless APK updates
│   │   └── src/main/
│   │       ├── AndroidManifest.xml
│   │       ├── java/app/reframe/camera/
│   │       │   ├── MainActivity.kt
│   │       │   ├── engine/Camera2Engine.kt
│   │       │   ├── storage/{MediaStorage,PreferencesStore}.kt
│   │       │   └── ui/             # Settings, Pro bar, Zoom arc, Assists, Icons, Haptics
│   │       └── res/
│   ├── build.gradle.kts
│   ├── gradle.properties
│   └── settings.gradle.kts
├── src/                            # Interactive React + Vite web preview
│   ├── components/
│   ├── data/presets.ts
│   ├── types/camera.ts
│   └── utils/imagePipeline.ts
├── .github/workflows/
│   └── android-build.yml           # Automated APK build via GitHub Actions
├── index.html                      # Vite entry point
├── package.json
└── vite.config.ts
```

---

## Building the Android APK

### Option 1: GitHub Actions (Recommended)
Every push modifying `android/**` or `.github/workflows/android-build.yml` (or a manual `workflow_dispatch` trigger) automatically builds and uploads the `reframe-debug-apk` artifact using JDK 17, Android SDK 35, and Gradle 8.11.1.

### Option 2: Build Locally
Requirements: **JDK 17**, **Android SDK 35** (`build-tools;35.0.0`, `platforms;android-35`), and **Gradle 8.11.1**.

```bash
cd android
gradle assembleDebug --no-daemon
```

The APK will be generated at:

```text
android/app/build/outputs/apk/debug/app-debug.apk
```

> **Note on updating installed builds:** `android/app/reframe-debug.p12` is used as a deterministic signing key so new APKs share the exact same signature and install cleanly over previous versions without losing saved settings or requiring an uninstall.

---

## Running the Web Preview

```bash
npm install
npm run dev      # Starts dev server on http://localhost:3000
npm run lint     # TypeScript type-check (tsc --noEmit)
npm run build    # Production Vite build
```

---

## Tested Hardware Notes

Feedback from real-world testing actively guides hardware compatibility fixes:
- **POCO F7** — Primary development & Log curve verification device.
- **POCO M4 Pro 4G** — Log curve & haptic compatibility testing.
- **Redmi Note 12 4G** — Multi-camera standalone `0.5×` fallback, macro vs main AF prioritization, and Focus Peaking / Clipping feedback.
- **Samsung Galaxy A07** — Auto-exposure variable FPS range & MediaRecorder fallback compatibility.

---

## Credits

- **@rdnmgh** — Developer · Core app & Camera2 engine
- **@lezexlied** — Testing, photo comparisons & feedback
- **@aarrcz** — Storage & file size feedback
- **@brohauzan** — Hardware tester · Redmi Note 12 4G lens/AF debugging, Focus Peaking & Clipping ideas
