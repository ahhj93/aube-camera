<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="96" height="96" alt="Aube logo: a camera lens with a sunrise inside">

# Aube

[![CI](https://github.com/ahhj93/aube-camera/actions/workflows/ci.yml/badge.svg)](https://github.com/ahhj93/aube-camera/actions/workflows/ci.yml)

An Android camera app whose interface borrows the look and feel of recent EOS mirrorless cameras: screen on the
left, grip with shutter button, dials and buttons on the right, Q screen, color-tabbed menus.
Kotlin + Camera2, with no dependencies. Android 7.0 (API 24) and up. Available in English and French.

Independent project, not affiliated with Canon. EOS is a trademark of Canon.

![Preview: M mode with histogram and level, manual focus with peaking, shutter speed ruler in Tv mode, menu](docs/preview.png)

*Emulator screenshots: the colored shapes are the simulated camera's test scene.*

## Install

Download the APK from the [Releases](https://github.com/ahhj93/aube-camera/releases) page, open it on the phone
and allow installs from unknown sources. Photos are saved to `DCIM/Aube`.

## Build

Open the folder in Android Studio, or run:

```bash
./gradlew :app:assembleRelease
```

The APK is written to `app/build/outputs/apk/release/`. It is signed with the machine's debug key, so a version
built elsewhere must be uninstalled first.

## Controls

| Gesture | Effect |
|---|---|
| Press the shutter button | Focus (half-press) |
| Release the shutter button | Take the photo. Slide the finger off the button to cancel |
| Hold the shutter button in continuous mode | Burst until released |
| Volume keys | Shutter button |
| Main dial | Shutter speed (Tv, M, Fv) or exposure compensation (P) |
| Rear dial | ISO (M) or exposure compensation (Tv, Fv, P); tap its edges for up/down/left/right |
| Tap the image | Move the AF point and focus |
| Tap a value at the bottom | Open its ruler |
| Pinch | Zoom |
| ✱ | AE lock |
| INFO | Cycle the display: full, + histogram and level, minimal, image only |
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
| `Catalog.kt` | List of settings, shared by the Q screen and the menus |
| `PhotoStore.kt` | Saving to `DCIM/Aube` and reading back |
| `ui/` | Screens drawn on a Canvas |

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). Coding agents should also read [AGENTS.md](AGENTS.md).

## Author

Created by [@ahhj93](https://github.com/ahhj93). Released under the [MIT license](LICENSE).
