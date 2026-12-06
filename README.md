# AI Camera Detection

An on-device Android app that tracks your **face** and **hands** with a camera and
draws a cyan holographic overlay on top of the live preview. Everything runs
locally (ML Kit + MediaPipe) — no video ever leaves the device.

## Features

- **FACE MODE** — shows whether you're focused, turned away, or too close,
  with a face-landmark point cloud.
- **HAND MODE** — shows a 21-point hand skeleton and a 3D wireframe shape
  (cube / pyramid / octahedron) you control with gestures:
  - One hand: move the shape
  - Pinch (thumb + index): change shape
  - Two hands: stretch to scale, rotate to turn
- Auto-switches between FACE and HAND mode, with manual **Auto / Face / Hand**
  lock buttons and a **front/back camera switch**.
- Runs entirely on-device: ML Kit Face Detection + MediaPipe Face Landmarker and Gesture Recognizer.

## Tech stack

- Kotlin + Jetpack Compose (Material 3)
- CameraX (preview + `ImageAnalysis`)
- ML Kit Face Detection (`PERFORMANCE_MODE_FAST`)
- MediaPipe Gesture Recognizer (2 hands) and Face Landmarker (`VIDEO` mode)
- Min SDK 26 · Target SDK 34 · Java 17

## Build

You need JDK 17 and the Android SDK (platform 34). This repo has no Gradle
wrapper yet — build with a system Gradle 8.9:

```bash
gradle assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

Or use GitHub Actions: the **Build APK** workflow (`.github/workflows/ai-camera-setup.yml`)
runs on pushes to `main`, pull requests, and manual dispatch; it uploads the debug APK as an artifact.

> TODO: add a Gradle wrapper (`gradle wrapper`) so `./gradlew` works locally.

## Privacy

All detection is on-device. The app requests only the `CAMERA` permission and
has no network permission — frames are never uploaded. Screenshots are saved only when you choose a location.

## Project layout

```
app/src/main/java/com/akira/aicamera/
  MainActivity.kt    — entry point (edge-to-edge, dark Material 3)
  CameraScreen.kt    — CameraX preview + overlay + controls
  FrameAnalyzer.kt   — per-frame gesture inference and throttled face tracking
  MainViewModel.kt   — UI state, mode switching, gesture logic
  HoloOverlay.kt     — face dots + hand skeleton drawing
  CubeView.kt        — 3D wireframe shapes (cube / pyramid / octahedron)
app/src/main/assets/
  gesture_recognizer.task — MediaPipe canned gesture model (8 MB)
```

## Roadmap / ideas

- [ ] Gradle wrapper + version catalog
- [ ] Unit tests for gesture math (pinch, two-hand scale/rotate)
- [ ] Validate and improve overlay alignment on devices with different preview/analysis crops
- [x] Face landmarker point cloud instead of 9 ML Kit dots
- [x] Gesture recognizer (thumbs up, open palm, fist, peace)
- [x] Screenshot capture of the holo overlay
- [x] Performance HUD and battery-saver analysis resolution
- [ ] Release signing + App Bundle (AAB) for Play Store, R8 minification
- [ ] Bump to compile/target SDK 35 (needs AGP 8.6+)

## New camera controls

- Face mode renders the MediaPipe face-landmarker point cloud alongside ML Kit's
  face status. Gesture recognition displays the highest-scoring canned hand
  gesture (including open palm, fist, victory and thumbs up/down). Pinch and
  two-hand manipulation still control the shape.
- **Capture** takes a screenshot of the app window (preview, overlays and UI).
  Choose a location in the Android document picker; screenshots are saved only
  when you choose a destination. No storage permission is required.
- The HUD shows analysis FPS and the most recent processing time. **Settings**
  lets you adjust tracking response, pinch sensitivity and gesture confidence.
  Battery saver requests a lower analysis resolution and limits analysis to
  about 10 FPS. Settings persist on the device.
- The build downloads the official MediaPipe face landmarker model and verifies
  its SHA-256. It needs network access on the first build (or after `clean`).
  The gesture bundle is the MediaPipe canned model (mirrored from
  `R2W1cs/TRADUMust`, `public/models/gesture_recognizer.task`), SHA-256
  `97952348cf6a6a4915c2ea1496b4b37ebabc50cbbf80571435643c455f2b0482`.
  The face model URL and digest are pinned in `app/build.gradle.kts`.

Overlay mapping assumes preview and analysis have the same camera crop;
alignment can still vary by device. Verify camera switching, screenshot capture,
recognition and battery-saver behaviour on a physical device.

## Agent smoke test

This section verifies that the patch workflow can propose a documentation-only change.