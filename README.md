<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="96" height="96" alt="Aube logo: a camera lens with a sunrise inside">

# Aube

[![CI](https://github.com/ahhj93/aube-camera/actions/workflows/ci.yml/badge.svg)](https://github.com/ahhj93/aube-camera/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/ahhj93/aube-camera)](https://github.com/ahhj93/aube-camera/releases/latest)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

An Android camera app whose interface borrows the look and feel of recent EOS mirrorless cameras: screen on the
left, grip with shutter button, dials and buttons on the right, Q screen, color-tabbed menus.
Kotlin + Camera2, with no runtime dependencies. Android 7.0 (API 24) and up. Available in English and French.

Independent project, not affiliated with Canon. EOS is a trademark of Canon.

![Preview: M mode, shutter speed ruler in Tv mode, manual focus with peaking, menu](docs/preview.png)

*Emulator screenshots: the colored shapes are the simulated camera's test scene.*

## Features

- **Shooting modes:** `A+`, `P`, `Tv`, `Fv`, and `M`, with exposure compensation and AE lock
- **Focus:** One-Shot AF, Servo AF, manual focus with peaking, plus 1-point, whole area, and face + tracking AF
- **Image & color:** JPEG (`L`, `M`, `S`), RAW+JPEG (DNG), `4:3` / `3:2` / `16:9` / `1:1` aspect ratios, Picture Styles, and white balance presets or Kelvin
- **Drive & metering:** single, continuous burst, 2 s / 10 s self-timer, evaluative / center-weighted / spot metering, and flash
- **Viewfinder & playback:** grid, brightness/RGB histogram, electronic level, pinch zoom, and built-in playback with share and erase
- **Lenses & languages:** switch between available cameras; interface in English and French

## Install

Download the latest APK from the [Releases](https://github.com/ahhj93/aube-camera/releases) page, open it on the phone
and allow installs from unknown sources. Grant camera access (and storage access on Android 7–9) when prompted.
Photos are saved to `DCIM/Aube`.

## Build

Requires JDK 17 or later and the Android SDK (platform 35). Open the folder in Android Studio, or run:

```bash
./gradlew :app:assembleRelease
```

The APK is written to `app/build/outputs/apk/release/`. It is signed with the machine's debug key, so a version
built elsewhere must be uninstalled first. For debug, test and lint commands, see [CONTRIBUTING.md](CONTRIBUTING.md).

## Controls

| Gesture | Effect |
|---|---|
| Press the shutter button | Focus (half-press) |
| Release the shutter button | Take the photo. Slide the finger off the button to cancel |
| Hold the shutter button in continuous mode | Burst until released |
| Volume keys / camera button | Shutter button |
| `AF-ON` | Focus (or return to live view from another screen) |
| `MODE` | Open or close the shooting mode screen |
| `Q / SET` | Open the Q screen (in live view) or confirm (in menus) |
| `MENU` / `PLAY` | Open the menus or playback |
| Main dial | Shutter speed (Tv, M, Fv) or exposure compensation (P) |
| Rear dial | ISO (M) or exposure compensation (Tv, Fv, P); tap its edges for up/down/left/right |
| Tap the image | Move the AF point and focus |
| Tap a value at the bottom | Open its ruler |
| Pinch | Zoom |
| ✱ | AE lock |
| `INFO` | Cycle the display: full, + histogram and level, minimal, image only |
| Trash button, in live view | Re-center the AF point |

## Depending on the phone

Tv, M and Fv modes, manual focus, Kelvin white balance and RAW need a sensor that supports them
(see Menu → Set up → page 2). They are grayed out otherwise; A+ and P always work.
A phone's aperture is fixed, so there is no Av mode.

## Testing status

Tested on emulators only so far (Android 7 and 9). Not verified yet: RAW, Kelvin white balance, flash, face
detection, and saving on Android 10 and later. Reports from real phones are welcome.

## Code

| File | Role |
|---|---|
| `MainActivity.kt` | Ties camera, settings and screens together |
| `CameraController.kt` | Camera2: preview, AF, pre-flash, burst, RAW, recovery |
| `CameraCaps.kt` | What the camera module can do |
| `Exposure.kt`, `Analyzer.kt` | Semi-automatic exposure and light metering |
| `ColorMath.kt`, `Geometry.kt` | Kelvin, tone curves, rotations |
| `Model.kt` | Shooting modes, 1/3-stop scales and persistent settings |
| `Catalog.kt` | List of settings, shared by the Q screen and the menus |
| `PhotoStore.kt` | Saving to `DCIM/Aube` and reading back |
| `ui/` | Screens drawn on a Canvas |

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). Coding agents should also read [AGENTS.md](AGENTS.md).

## Author

Created by [@ahhj93](https://github.com/ahhj93). Released under the [MIT license](LICENSE).
