<div align="center">

<br />

# Reframe

A quiet, film-inspired camera app for Android.  
Shoot the whole frame, keep your colors soft and flexible, and frame your shot without clutter.

<br />

![Version](https://img.shields.io/badge/release-v0.4.8-18181b?style=flat-square)
![Platform](https://img.shields.io/badge/android-9%2B-27272a?style=flat-square)
![Framing](https://img.shields.io/badge/open%20gate-4%3A3-3f3f46?style=flat-square)
![Privacy](https://img.shields.io/badge/ads%20%26%20tracking-none-52525b?style=flat-square)

<br />

</div>

---

<br />

Reframe is built for people who want their phone photos and videos to feel more intentional — less sharpened, less rushed, and ready to edit however you like.

<br />

### What makes it nice to shoot with

<table>
  <tr>
    <td width="50%" valign="top">
      <strong>Open Gate Framing</strong><br />
      Record the full 4:3 image so a single clip works for both tall stories and wide edits — no awkward re-shooting needed.
    </td>
    <td width="50%" valign="top">
      <strong>Soft, Ready-to-Grade Color</strong><br />
      Choose gentle flat profiles inspired by S-Log3, Samsung Log, Canon Log, and HLG10 when you want extra room to color grade.
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <strong>Simple Manual Control</strong><br />
      Fine-tune focus, shutter, ISO, and white balance with clean sliders, plus subtle focus peaking and highlight zebras while you frame.
    </td>
    <td width="50%" valign="top">
      <strong>Calm in Any Orientation</strong><br />
      Smooth zoom switching and controls that gently rotate with your phone, whether you shoot upright or sideways.
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <strong>Stays on Your Phone</strong><br />
      Every photo and video saves directly to your gallery. No sign-ups, no pop-ups, and nothing uploaded behind the scenes.
    </td>
    <td width="50%" valign="top">
      <strong>Easy Preset Sharing</strong><br />
      Keep your favorite look tucked inside settings, and export or import setups with friends in a couple of taps.
    </td>
  </tr>
</table>

<br />

### Get the app

1. Open the **Actions** tab at the top of this repository.
2. Select the latest completed **Android APK** run.
3. Download the APK file and install it on your phone.

Updating from an older version? Just install the new APK right over it — your saved settings stay right where you left them.

<br />

### Tested phones

Camera behavior varies a lot across Android brands, so Reframe is shaped by real-world testing:

| Phone | Status |
| :--- | :--- |
| **POCO F7** | Daily driver tested |
| **POCO M4 Pro 4G** | Tested |
| **Redmi Note 12 4G** | Tested — focus & ultra-wide improvements |
| **Samsung Galaxy A07** | Tested |

Spot something odd on your phone? Open an issue with your phone model and what happened — it genuinely helps make the app better for everyone.

<br />

### People behind Reframe

Thank you to everyone who has built, tested, and sent feedback:

- **@rdnmgh** — *Creator & lead developer* — Designed, built, and maintains Reframe, from the camera engine, Open Gate video pipeline, and Log color profiles to daily UI polish tested on POCO F7 and POCO M4 Pro 4G.
- **@lezexlied** — *Early tester & quality feedback* — Put early builds through real-world shooting on Samsung Galaxy A07, catching recording blockers, dark preview exposure, and aspect-stretching bugs along with side-by-side photo comparisons.
- **@aarrcz** — *Color & storage feedback* — Evaluated Log profile flatness (including S-Log3 accuracy), file-size expectations, and real-world storage usage so recordings stay faithful to grade and practical on-device.
- **@brohauzan** — *Hardware tester & pro-tool contributor* — Tracked down Redmi Note 12 4G camera-ID and autofocus bugs (including ultra-wide fallback and multi-zoom AF recovery), and inspired the upgraded Focus Peaking and clipping zebra overlays.

<br />

<details>
<summary><strong>For developers</strong></summary>

<br />

The native Android app lives under `android/`. Releases are built automatically via GitHub Actions on pushes to `main` touching `android/**`.

```bash
cd android
./gradlew assembleDebug
```

A lightweight browser preview also sits at the repository root (`src/`) for quick UI prototyping.

```bash
npm install
npm run dev
```

</details>

<br />

<div align="center">
  <sub>Made for slow framing, softer highlights, and honest photos.</sub>
</div>
