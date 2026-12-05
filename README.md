# AI Camera Detection

An on-device Android app that tracks your **face** and **hands** with a camera and
draws a cyan holographic overlay on top of the live preview. Everything runs
locally (ML Kit + MediaPipe) — no video ever leaves the device.

## Features

- **FACE MODE** — shows whether you're focused, turned away, or too close,
  with face landmark dots.
- **HAND MODE** — shows a 21-point hand skeleton and a 3D wireframe shape
  (cube / pyramid / octahedron) you control with gestures:
  - One hand: move the shape
  - Pinch (thumb + index): change shape
  - Two hands: stretch to scale, rotate to turn
- Auto-switches between FACE and HAND mode, with manual **Auto / Face / Hand**
  lock buttons and a **front/back camera switch**.
- Runs entirely on-device: ML Kit Face Detection + MediaPipe Hand Landmarker.

## Tech stack

- Kotlin + Jetpack Compose (Material 3)
- CameraX (preview + `ImageAnalysis`)
- ML Kit Face Detection (`PERFORMANCE_MODE_FAST`, landmarks on)
- MediaPipe Tasks Vision Hand Landmarker (2 hands, `LIVE_STREAM`)
- Min SDK 26 · Target SDK 34 · Java 17

## Build

You need JDK 17 and the Android SDK (platform 34). This repo has no Gradle
wrapper yet — build with a system Gradle 8.9:

```bash
gradle assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

Or use GitHub Actions: the **Build APK** workflow (`.github/workflows/ai-camera-setup.yml`)
runs on every push/PR and uploads the debug APK as an artifact.

> TODO: add a Gradle wrapper (`gradle wrapper`) so `./gradlew` works locally.

## Privacy

All detection is on-device. The app requests only the `CAMERA` permission and
has no network permission — frames are never stored or uploaded.

## Project layout

```
app/src/main/java/com/akira/aicamera/
  MainActivity.kt    — entry point (edge-to-edge, dark Material 3)
  CameraScreen.kt    — CameraX preview + overlay + controls
  FrameAnalyzer.kt   — per-frame inference (hand always, face throttled)
  MainViewModel.kt   — UI state, mode switching, gesture logic
  HoloOverlay.kt     — face dots + hand skeleton drawing
  CubeView.kt        — 3D wireframe shapes (cube / pyramid / octahedron)
app/src/main/assets/
  hand_landmarker.task — MediaPipe hand model (7.5 MB)
```

## Roadmap / ideas

- [ ] Gradle wrapper + version catalog
- [ ] Unit tests for gesture math (pinch, two-hand scale/rotate)
- [ ] Fix overlay alignment for `FILL_CENTER` preview cropping (aspect-ratio aware mapping)
- [ ] Full face mesh (MediaPipe Face Landmarker, 468 points) instead of 9 ML Kit dots
- [ ] Gesture recognizer (thumbs up, open palm, fist, peace) via MediaPipe GestureRecognizer
- [ ] Photo/screenshot capture of the holo overlay
- [ ] Performance HUD (FPS + inference time) and battery-saver analysis resolution
- [ ] Release signing + App Bundle (AAB) for Play Store, R8 minification
- [ ] Bump to compile/target SDK 35 (needs AGP 8.6+)
