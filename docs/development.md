# Development

## Requirements

- JDK 17 or later.
- Android SDK Platform 35.
- `ANDROID_HOME` pointing to the Android SDK.
- For the iPhone app only: a Mac with Xcode 26.

Open the repository in Android Studio or use the Gradle wrapper:

```bash
./gradlew :app:assembleDebug
./gradlew :shared:jvmTest
./gradlew :app:lintDebug
```

## Architecture

Both apps share the `shared` module: plain Kotlin, compiled for the JVM and for iOS. Each platform provides a small
layer around it.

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

`Firmware` owns the state. It turns `Settings` into immutable camera parameters for the platform's `CameraDriver`, and
fills `HudState` for the live view. Code in `shared/src/commonMain` must not use any Android or iOS class.

Neither app has runtime dependencies beyond the system frameworks and the Kotlin standard library.

## iPhone app

The code in `shared/src/iosMain` can be written and type-checked on any system:

```bash
./gradlew :shared:compileKotlinIosArm64
```

Building the app takes a Mac with Xcode 26 and a JDK: open `ios/Aube.xcodeproj`. The iOS workflow on GitHub can also
build an unsigned app. To save macOS runners, it only runs for a release or by hand: open
**Actions → iOS → Run workflow**. Tick the box to also run the tests and take screenshots in the simulator, where a
simulated coast replaces the camera.

## Build this documentation

The documentation uses Zensical, separate from the Android app. It reads the repository's `mkdocs.yml`. From the
repository root:

```bash
python -m pip install -r requirements-docs.txt
zensical serve
```

Open the local address printed by MkDocs. To validate a production build, run:

```bash
zensical build --strict
```

See the [contributing guide](https://github.com/ahhj93/aube-camera/blob/main/CONTRIBUTING.md) for commit and pull
request conventions.
