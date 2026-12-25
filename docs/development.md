# Development

## Requirements

- JDK 17 or later.
- Android SDK Platform 35.
- `ANDROID_HOME` pointing to the Android SDK.

Open the repository in Android Studio or use the Gradle wrapper:

```bash
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
```

## Architecture

`MainActivity` owns application state. It turns `Settings` into immutable camera parameters for `CameraController`
and fills `HudState` for the views.

| Component | Responsibility |
|---|---|
| `MainActivity.kt` | Connects camera state, settings, and screens. |
| `CameraController.kt` | Camera2 preview, autofocus, capture, burst, RAW, and recovery. |
| `CameraCaps.kt` | Reads the capabilities exposed by the active camera. |
| `Exposure.kt`, `Analyzer.kt` | Semi-automatic exposure and preview luminance measurement. |
| `ColorMath.kt`, `Geometry.kt` | Color calculations and coordinate transforms. |
| `Model.kt` | Shooting modes, settings, and exposure scales. |
| `Catalog.kt` | Declares settings, options, and availability for both Q and menus. |
| `PhotoStore.kt` | Saves photos and reads them back for playback. |
| `ui/` | Canvas-drawn screens and controls. |

Pure logic in `Exposure`, `ColorMath`, and `Geometry` stays free of Android classes. The app has no runtime
dependencies beyond the Android framework and Kotlin standard library.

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
