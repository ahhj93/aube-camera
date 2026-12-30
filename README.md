<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="96" height="96" alt="Aube logo: a camera lens with a sunrise inside">

# Aube

[![CI](https://github.com/ahhj93/aube-camera/actions/workflows/ci.yml/badge.svg)](https://github.com/ahhj93/aube-camera/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/ahhj93/aube-camera)](https://github.com/ahhj93/aube-camera/releases/latest)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

**Aube** is an independent camera app for Android and iPhone, inspired by the layout of modern EOS mirrorless
cameras. Both apps share one Kotlin code base with no third-party runtime dependencies, and are available in English
and French.

[Read the user and developer documentation](https://ahhj93.github.io/aube-camera/).

[![Presentation video: a coast from blue hour to sunrise, seen through Aube's shooting modes, shutter speed ruler, manual focus with peaking and playback](docs/assets/aube-video.webp)](https://ahhj93.github.io/aube-camera/assets/aube-video.mp4)

*Click the preview to watch the 32-second video with sound. The screens are redrawn from the app's own code; the coast
is an illustration.*

![Preview: M mode, shutter speed ruler in Tv mode, manual focus with peaking, menu](docs/preview.png)

*Emulator screenshots: the colored shapes are the simulated camera's test scene.*

> [!NOTE]
> Aube is not affiliated with Canon. EOS is a trademark of Canon.

## Highlights

- EOS-inspired landscape interface with a live-view screen, right-hand grip, dials and physical-style controls
- A+, P, Tv, Fv and M shooting modes with exposure compensation and AE lock
- One-Shot/Servo AF, manual focus, manual focus peaking, and 1-point, whole-area or face + tracking AF
- JPEG image sizes, optional RAW+JPEG (DNG), aspect-ratio selection and in-camera Picture Styles
- Evaluative, center-weighted or spot metering, flash controls and multiple white-balance presets
- Continuous burst, 2-second/10-second self-timer, and single-shot drive
- Grid, brightness or RGB histogram, electronic level, zoom and image review
- Built-in playback, image information, share and erase
- Rear/front camera switching when the device provides more than one camera

## Features

| Area | Details |
|---|---|
| Exposure | A+, P, Tv, Fv, M; exposure compensation; AE lock |
| Focus | One-Shot AF, Servo AF, manual focus; MF peaking |
| AF area | 1-point, whole area, face + tracking |
| Image quality | JPEG L/M/S; RAW+JPEG (DNG); 4:3, 3:2, 16:9, 1:1 |
| Color | AWB and preset modes; Kelvin WB; Standard, Landscape, Neutral and Monochrome styles |
| Drive | Single, continuous burst, 2 s timer, 10 s timer |
| Metering | Evaluative, center-weighted, spot |
| Display | Grid, histogram, electronic level, four live-view layouts |
| Playback | Thumbnail/large preview, EXIF summary, share and erase |
| Languages | English and French |

## Requirements

| Requirement | Supported |
|---|---|
| Android | 7.0 (API 24) or newer |
| iPhone | iOS 15 or newer (experimental, see below) |
| Camera | Any camera device; a rear camera is required |
| Orientation | Landscape, including a right-hand grip and controls |
| Permissions | Camera; storage read/write on Android 7–9 |

Camera capabilities vary by device and are detected at runtime. Unsupported options are shown as unavailable.
There is no fixed-aperture `Av` mode. Manual shutter speed, manual ISO, Kelvin WB and RAW require a compatible
sensor and remain unavailable on devices that do not expose those controls.

## Installation

1. Download `Aube-<version>.apk` from the [latest release](https://github.com/ahhj93/aube-camera/releases/latest).
2. Open the APK on the phone and allow installation from unknown sources if Android asks.
3. Grant camera access. On Android 7–9, also grant storage access.
4. Use the in-app help and menu screens to inspect device capabilities.

Photos and RAW files are saved as `IMG_0001.JPG` and `IMG_0001.DNG` in `DCIM/Aube`.

### iPhone

The iPhone app is experimental and not on the App Store. An iPhone only opens it once it is signed with your own Apple
account:

- **From a release (1.2.0 or later):** download `Aube-<version>-unsigned.ipa`, then sign and install it with a tool such
  as Sideloadly or AltStore, from a Windows PC or a Mac.
- **From the source:** on a Mac, open `ios/Aube.xcodeproj` in Xcode 26, choose your Apple account under
  **Signing & Capabilities**, and run it on the phone.

With a free Apple account, the app must be installed again every 7 days. Photos go to the iPhone's photo library.

Picture Styles are not available on iPhone yet, and manual focus shows a relative scale instead of distances.

## Controls

| Gesture or control | Action |
|---|---|
| Press the shutter | Focus (half-press) |
| Release the shutter | Take the photo; slide away to cancel |
| Hold the shutter in burst mode | Take images until release |
| Volume keys or camera button | Shutter |
| `AF-ON` | Focus, or return to live view |
| `MODE` | Open or close shooting modes |
| `Q / SET` | Open the Q screen or confirm a menu item |
| `MENU / PLAY` | Open the menus or playback |
| Main dial | Shutter speed in Tv/M/Fv, or exposure compensation in P |
| Rear dial | ISO in M, or exposure compensation in Tv/Fv/P |
| Rear dial edges | Move up, down, left or right |
| Tap the image | Move the AF point and focus |
| Tap a live-view value | Open its ruler or option menu |
| Pinch | Zoom |
| `*` | AE lock |
| `INFO` | Full, histogram + level, minimal or image-only view |
| Trash | Re-center the AF point in live view |

## Development

Requirements:

- JDK 17 or later
- Android SDK Platform 35
- `ANDROID_HOME` pointing to the Android SDK

Open the repository in Android Studio or build from the command line:

```bash
./gradlew :app:assembleDebug
```

Build and verification commands:

```bash
./gradlew :app:assembleDebug :app:assembleRelease
./gradlew :shared:jvmTest
./gradlew :app:lintDebug
./gradlew :shared:compileKotlinIosArm64   # type-checks the iPhone code, on any system
```

The release build is written to `app/build/outputs/apk/release/app-release.apk`. Local release builds use the Android
debug keystore and will need to replace an existing installation signed with another key.

See [CONTRIBUTING.md](CONTRIBUTING.md) for the commit and pull-request workflow.

## Architecture

| Module or file | Role |
|---|---|
| `shared/` | Everything both apps have in common, in plain Kotlin |
| `Firmware.kt` | Ties camera, settings and screens together |
| `Platform.kt` | What each platform must provide: camera, photos, timers, permissions |
| `Exposure.kt`, `Analyzer.kt` | Semi-automatic exposure and light metering |
| `ColorMath.kt`, `Geometry.kt` | Kelvin, tone curves, rotations |
| `Model.kt`, `Catalog.kt` | Shooting modes and scales; settings shown by the Q screen and the menus |
| `Strings.kt` | Every text, in English and French |
| `shared/.../ui/` | Screens drawn on a small `Canvas` interface |
| `app/` | Android app: Camera2 (`CameraController.kt`, `Camera2Caps.kt`), storage, native views |
| `shared/src/iosMain/` | iPhone app: AVFoundation (`IosCamera.kt`), photo library, Core Graphics |
| `ios/` | Xcode project and the few lines of Swift that start the iPhone app |

## Testing status

The project has been tested on Android 7 and Android 9 emulator configurations. RAW capture, Kelvin white balance,
flash, face detection and storage behavior on Android 10 and later have not yet been verified on physical devices.

On iPhone, live view, photos, M mode, focus and RAW+JPEG have been confirmed on an iPhone 15. Other models have not been
tried yet.

Device reports are welcome. Include the phone model, Android or iOS version, and
**Menu → Set up → page 2** capabilities.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). Repository-specific agent instructions are in [AGENTS.md](AGENTS.md).

## AI contributions

These totals count commits that explicitly credit an AI in a `Co-authored-by` trailer, plus all lines changed in
those commits. They describe the recorded commits and do not estimate how much of the work was written by an AI.

<!-- AI-CONTRIBUTIONS:START -->
| AI co-author | Commits | Lines added | Lines removed |
|---|---:|---:|---:|
| Claude Opus 5.6 | 42 | 15,093 | 5,385 |
| copilot-swe-agent[bot] | 1 | 97 | 49 |
| Gemini Helium | 2 | 27 | 7 |
| GPT-6 Luna | 15 | 1,020 | 100 |
| mistral-5-0-nano | 1 | 37 | 1 |
<!-- AI-CONTRIBUTIONS:END -->

GitHub Actions refreshes the table after each push to `main`. Run `python .github/scripts/ai-contributions.py`
to print the current totals locally.

## License

Created by [@ahhj93](https://github.com/ahhj93). The code is released under the [MIT license](LICENSE), and the
documentation in `docs/` (text and images) under [CC BY 4.0](LICENSE-docs).
