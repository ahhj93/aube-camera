# AGENTS.md

Instructions for coding agents working on this repository. Humans: see [CONTRIBUTING.md](CONTRIBUTING.md).

## Project

Aube is an Android camera app with an EOS-style interface. Single module (`app`), Kotlin, Camera2, views drawn on
a Canvas. `minSdk` 24, `targetSdk` 35, no runtime dependencies.

## Commands

```bash
./gradlew :app:assembleDebug        # build
./gradlew :app:testDebugUnitTest    # unit tests
./gradlew :app:lintDebug            # Android Lint, includes API-level and translation checks
```

`ANDROID_HOME` must point to an SDK with platform 35. Run the three commands before you say a change is done.

## Rules

- **Commits:** follow [Conventional Commits](https://www.conventionalcommits.org/en/v1.0.0/), as detailed in
  `CONTRIBUTING.md`. One logical change per commit. Check with `.github/scripts/check-commits.sh origin/main..HEAD`.
- **Co-authoring:** always add a `Co-authored-by:` trailer using the exact model name (not a generic tool name) so
  `.github/scripts/ai-contributions.py` attributes commits accurately. If you do not know your exact model name, ask
  the user before committing.
- **Language:** English everywhere in the repository.
- **App text:** never hard-code it. Add each string to both `values/strings.xml` and `values-fr/strings.xml`.
  Camera markings (`ISO`, `AWB`, `SET`, `MENU`, `Tv`…) are not translated.
- **Dependencies:** do not add any at runtime without asking.
- **Android 7:** do not raise `minSdk`. Guard newer APIs with `Build.VERSION.SDK_INT`.
- **Trademarks:** no Canon logo, name or artwork in the app. The README disclaimer stays.
- **Secrets:** never commit a keystore or `local.properties`.
- **Releases:** the maintainer runs the Release workflow. Do not push `v*` tags, and do not change the signing key.

## Architecture

- `MainActivity` owns the state. It turns `Settings` into an immutable `CamParams` for `CameraController`, and fills
  `HudState` for `HudView`. Views hold no camera logic.
- `CameraController` runs on its own `camera` thread. Its private state is only touched there; every `Listener`
  callback is posted to the main thread. Files are written on a separate `io` executor.
- `Catalog` declares each setting once: options, availability and the reason it is blocked. The Q screen and the
  menus both read it, so add new settings there.
- `Exposure`, `ColorMath` and `Geometry` are pure and unit-tested. Keep them free of Android classes.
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
- `getString` must be used with matching placeholders in both languages, or the app crashes in one of them.

## Testing on an emulator

- Default emulated camera on API 24: `LEGACY`. Reliable for photos, burst, playback and menus.
- `-prop qemu.sf.back_camera_hal=3` gives a `FULL` camera on API 24. Use it for the manual modes in live view: it
  ignores the requested exposure and does not deliver JPEGs.
- API 28 with the emulated camera takes photos with manual settings, visible in EXIF.
- Not verified on any device yet: RAW, Kelvin white balance, flash, face detection, saving on Android 10+.
