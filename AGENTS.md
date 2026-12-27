# AGENTS.md

Instructions for coding agents working on this repository. Humans: see [CONTRIBUTING.md](CONTRIBUTING.md).

## Project

Aube is a camera app for Android and iPhone with an EOS-style interface, written in Kotlin with no third-party runtime
dependencies.

- `shared`: Kotlin Multiplatform module. `commonMain` holds the interface and all the logic, `iosMain` the iPhone layer.
- `app`: Android app, Camera2. `minSdk` 24, `targetSdk` 35.
- `ios`: Xcode project, iOS 15 and later. One Swift file that starts the Kotlin code.

## Commands

```bash
./gradlew :app:assembleDebug        # build
./gradlew :shared:jvmTest           # unit tests
./gradlew :app:lintDebug            # Android Lint, includes API-level checks
./gradlew :shared:compileKotlinIosArm64   # type-checks the iPhone code, on any system
```

`ANDROID_HOME` must point to an SDK with platform 35. Run the four commands before you say a change is done. Only a Mac
can link and run the iPhone app; without one, the iOS workflow does it on a pushed `feat/ios*` branch.

## Rules

- **Commits:** follow [Conventional Commits](https://www.conventionalcommits.org/en/v1.0.0/), as detailed in
  `CONTRIBUTING.md`. One logical change per commit. Check with `.github/scripts/check-commits.sh origin/main..HEAD`.
- **Co-authoring:** always add a `Co-authored-by:` trailer using the exact model name (not a generic tool name) so
  `.github/scripts/ai-contributions.py` attributes commits accurately. If you do not know your exact model name, ask
  the user before committing.
- **Language:** English everywhere in the repository.
- **App text:** never hard-code it. Add each string to `Strings.kt`, in English and French.
  Camera markings (`ISO`, `AWB`, `SET`, `MENU`, `Tv`…) are not translated.
- **Dependencies:** do not add any at runtime without asking.
- **Both platforms:** interface and logic changes go to `commonMain`, never to one app only. No Android or iOS class there.
- **iOS 15:** guard newer APIs with `iosAtLeast`. Constants added after iOS 15 crash older phones at launch even when
  unused: copy their value instead.
- **Android 7:** do not raise `minSdk`. Guard newer APIs with `Build.VERSION.SDK_INT`.
- **Trademarks:** no Canon logo, name or artwork in the app. The README disclaimer stays.
- **Secrets:** never commit a keystore or `local.properties`.
- **Changelog:** describe every change that users notice in `CHANGELOG.md`, under `## Unreleased` or the version being
  prepared. The release copies it, and fails without a section for its version.
- **Releases:** the maintainer runs the Release workflow. Do not push `v*` tags, and do not change the signing key.

## Architecture

- `Firmware` owns the state, on the main thread. It turns `Settings` into an immutable `CamParams` for the
  `CameraDriver`, and fills `HudState` for `HudView`. Screens hold no camera logic.
- `Platform.kt` lists what each platform provides: `Host`, `CameraDriver`, `CameraCaps`, `PhotoLibrary`, `Store`.
- Screens extend `Panel` and draw on the `Canvas` interface, implemented by `AndroidCanvas` and `IosCanvas`.
- Android: `CameraController` runs on its own `camera` thread. Its private state is only touched there; every callback is
  posted to the main thread. Files are written on a separate `io` executor.
- iPhone: `IosCamera` uses a serial queue in the same way. The preview layer belongs to the main thread.
- `Catalog` declares each setting once: options, availability and the reason it is blocked. The Q screen and the
  menus both read it, so add new settings there.
- All screens use the unit `u` = 1/360 of the view height. Never use raw pixels.

## Pitfalls

- Camera2 has no shutter priority with auto ISO. When only one of the two is set, `Expo` drives the other from the
  preview luminance. Do not re-enable the phone's AE in those modes.
- Many Android 7 phones are `LEGACY`: no manual exposure, null exposure metadata. Check `CameraCaps` before using a
  feature, and gray it out rather than hide it (A+ mode is the exception).
- `TextureView.getBitmap()` ignores the view transform. Map coordinates with `Geometry.displayToNatural`.
- `TextureView` resets its buffer size when it is resized. Lay it out before opening the camera.
- Going from landscape to reverse landscape sends no configuration change. `followRotation()` handles it.
- Some camera drivers freeze silently. The watchdog in `CameraController` reopens them; keep it working.
- Placeholders (`{1}`) must match in both languages; a test checks it.
- iPhone: a Kotlin class cannot extend an iOS class and implement a Kotlin interface at the same time.
- iPhone: the photo library takes a RAW file only from a file URL. Passed as data, it refuses the JPEG as well.
- iPhone: Core Foundation objects are not garbage-collected. Release them, or lend them with `lend`.

## Testing on an emulator

- Default emulated camera on API 24: `LEGACY`. Reliable for photos, burst, playback and menus.
- `-prop qemu.sf.back_camera_hal=3` gives a `FULL` camera on API 24. Use it for the manual modes in live view: it
  ignores the requested exposure and does not deliver JPEGs.
- API 28 with the emulated camera takes photos with manual settings, visible in EXIF.
- iPhone simulator: it has no camera, so `SimulatedCamera` shows a coast that reacts to shutter speed and ISO. Launch
  arguments set the settings and open a screen, see `.github/scripts/ios-screenshots.sh`.
- Confirmed on an iPhone 15 by the maintainer: live view, photos, M mode, focus, RAW+JPEG. No other iPhone has been tried.
- Not verified on any Android device yet: RAW, Kelvin white balance, flash, face detection, saving on Android 10+.
