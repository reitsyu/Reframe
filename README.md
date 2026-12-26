<div align="center">

<br />

# Reframe

**A calm, film-inspired Camera2 app for Android.**  
Shoot the full frame, keep your colors natural and gradeable, and focus on the shot without clutter.

<br />

![Version](https://img.shields.io/badge/release-v0.4.81-18181b?style=flat-square)
![Platform](https://img.shields.io/badge/android-9%2B-27272a?style=flat-square)
![Open Gate](https://img.shields.io/badge/open%20gate-4%3A3-3f3f46?style=flat-square)
![Privacy](https://img.shields.io/badge/ads%20%26%20tracking-none-52525b?style=flat-square)

<br />

</div>

---

Reframe is built for people who want phone photos and videos to feel more intentional — less over-sharpened, more predictable, and ready to grade or share straight from your gallery.

## Download & Install

1. Open the **Actions** tab at the top of this repository.
2. Select the latest passing **Build Reframe Android APK** run.
3. Download the **`reframe-v<version>`** artifact (contains **`reframe-v<version>.apk`**, currently `reframe-v0.4.81.apk`).
4. Install it on your Android 9+ phone.

Every build is signed with the same deterministic keystore, so you can install new versions right over older ones without losing your settings or presets.

## Highlights

<table>
  <tr>
    <td width="50%" valign="top">
      <strong>Open Gate 4:3 Video</strong><br />
      Record the full 4:3 frame (plus standard 16:9 presets) so one clip works for both vertical reels and widescreen edits. Choose 24, 25, 30, or 60 fps, auto-detected hardware encoders (HEVC, H.264, AV1), and a 10–200 Mbps bitrate slider.
    </td>
    <td width="50%" valign="top">
      <strong>Log &amp; Flexible Color</strong><br />
      Pick clean flat curves ready for color grading — <strong>Standard 709</strong>, <strong>Flat Neutral</strong>, <strong>Log</strong>, and <strong>HLG 10-bit</strong> (on supported Android 13+ lenses).
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <strong>Natural Photo Capture</strong><br />
      Shoot <strong>JPG</strong>, <strong>HEIC</strong>, lossless <strong>PNG</strong>, or <strong>RAW DNG</strong> across 4:3, 16:9, 1:1, 3:2, 5:4, 2:1, 2.39:1, and Full framing. Tune sharpening, noise reduction, shading, distortion, hot pixels, and color fringing per lens.
    </td>
    <td width="50%" valign="top">
      <strong>Manual Controls &amp; Assists</strong><br />
      Dial in EV, shutter angle/speed, ISO, white balance, and manual focus with AE/AF lock. Frame with composition grids, horizon level, live face boxes, adaptive <strong>Focus Peaking</strong>, and highlight/shadow <strong>clipping zebras</strong>.
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <strong>Smart &amp; Battery-Friendly</strong><br />
      Proper Auto Flash pre-flash metering, front screen fill light, group-selfie auto-wide, and clean landscape orientation. Heavy assists pause in the background, face detection runs only when needed, and live overlays sample at ~11 fps.
    </td>
    <td width="50%" valign="top">
      <strong>Local &amp; Shareable</strong><br />
      Everything saves directly to your phone with zero accounts, ads, or uploads. Pick your preferred gallery app, choose an accent theme, inspect hidden lenses in Camera diagnostics, and export or import settings as JSON.
    </td>
  </tr>
</table>

## What's New in v0.4.81

- **Cleaner Profile Lineup** — Streamlined video profile switching to Standard 709, Flat Neutral, Log, and HLG 10-bit with smoother curve math and automatic fallback for older saved selections.
- **Responsive Viewfinder & Scaling** — Better layout scaling on compact or zoomed displays, capped font scaling, live face-detection boxes aligned to the preview crop, and a toggleable WYSIWYG viewfinder mode.
- **Landscape Layout & Flash Fixes** — Status, REC, AE/AF lock, and auto-wide badges anchor along the physical top edge without clipping; Auto Flash waits for the real pre-flash metering cycle instead of firing early.
- **Reorganized Settings** — Grouped into **Photo**, **Video**, **Assists**, and **General** with plain-English descriptions, stronger contrast, and larger touch targets.
- **Lower Battery Draw** — Orientation polling relaxes when Horizon Level is off, hardware face detection runs only on the front camera with Auto-Wide enabled, and Settings allows the screen to dim.
- **Versioned APK Releases** — GitHub Actions builds are now named `reframe-v<version>.apk` automatically from `build.gradle.kts`.

## Tested Devices

Camera2 behavior varies significantly across Android vendors, so Reframe is shaped by real-world testing:

| Device | Status |
| :--- | :--- |
| **POCO F7** | Daily driver tested |
| **POCO M4 Pro 4G** | Tested |
| **Redmi Note 12 4G** | Tested — camera ID, autofocus & ultra-wide recovery |
| **Samsung Galaxy A07** | Tested — recording, exposure & aspect fixes |

Notice a quirk on your phone? Open an issue with your **device model**, **Android version**, and a screenshot from **Settings → Camera diagnostics**.

## Contributors & Credits

- **@rdnmgh** — *Creator & lead developer*  
  Designed, built, and maintains Reframe — from the Camera2 engine, Open Gate video pipeline, and Log color profiles to daily UI polish tested on POCO F7 and POCO M4 Pro 4G.
- **@lezexlied** — *Early tester & quality feedback*  
  Put early builds through real-world shooting on Samsung Galaxy A07, catching recording blockers, dark preview exposure, and aspect-stretching bugs while providing side-by-side photo comparisons.
- **@aarrcz** — *Color & storage feedback*  
  Evaluated Log profile flatness (including S-Log3 accuracy), file-size expectations, and real-world storage usage so recordings stay faithful to grade and practical on-device.
- **@brohauzan** — *Hardware tester & pro-tool contributor*  
  Tracked down Redmi Note 12 4G camera-ID and autofocus bugs (including ultra-wide fallback and multi-zoom AF recovery), and inspired the upgraded Focus Peaking and clipping zebra overlays.

<details>
<summary><strong>For developers</strong></summary>

<br />

### Repository Layout

```text
android/   Native Kotlin + Jetpack Compose Camera2 Android app (app.reframe.camera)
src/       Lightweight React + Vite browser preview for UI prototyping
.github/   GitHub Actions workflow that builds and names reframe-v<version>.apk
```

### Build the Android APK

Requires JDK 17, Android SDK 35 (`platforms;android-35`, `build-tools;35.0.0`), and Gradle 8.11.1 (or Android Studio):

```bash
cd android
gradle assembleDebug
```

Pushes to `main` touching `android/**` or `.github/workflows/android-build.yml` automatically build and upload `reframe-v<version>.apk`.

### Run the Web Preview

```bash
npm install
npm run dev
```

</details>

<br />

<div align="center">
  <sub>Made for slow framing, softer highlights, and honest photos.</sub>
</div>
