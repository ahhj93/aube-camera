# Camera support

Aube checks what the camera can do at runtime, through Camera2 on Android and AVFoundation on iPhone. A feature can be
available on one phone and unavailable on another, even when both run the same system version.

Unsupported settings are shown as unavailable in the Q screen and menus. A+ mode remains available even when manual
exposure is not supported.

## Android

| Feature | What the camera must provide |
|---|---|
| Manual shutter speed and ISO | Manual sensor controls and usable exposure metadata. |
| RAW+JPEG (DNG) | A RAW sensor output stream. |
| Kelvin white balance | Manual white-balance processing and sensor calibration data. |
| Face + tracking AF | Face-detection results from the camera. |
| Autofocus and flash options | The corresponding AF or flash modes. |
| Front-camera switching | More than one camera exposed by the device. |

Some Android 7 devices report a **LEGACY** camera. These often have no manual exposure controls and may return no
exposure metadata. Camera drivers also differ in how they implement Camera2: a camera may advertise a feature that does
not work reliably.

## iPhone

iPhone lenses normally offer manual shutter speed, ISO and Kelvin white balance. Differences from Android:

- RAW+JPEG needs Aube 1.2.1 or newer, and a lens that provides plain sensor data. Both files are kept as one item in the photo library.
- Manual focus uses a relative scale, from infinity to 100, because iOS does not report distances.
- iOS tells when the lens has stopped moving, not whether the result is sharp. A green AF frame only means that focusing
  is over.
- RAW is skipped when digital zoom is used: iOS does not allow both. Aube then says that only the JPEG was saved.
- Picture Styles are not available yet.
- The shutter sound belongs to iOS and cannot be turned off.

## Known limitations

- There is no Av mode because Aube does not control aperture.
- RAW, Kelvin white balance, flash, face detection, and saving behavior on Android 10 and later have not yet been
  verified on physical Android devices.
- On iPhone, only an iPhone 15 has been tried. Lenses and features vary between models.

## Testing status

The project has been tested with Android 7 and Android 9 emulator configurations. Device behavior can still differ
from an emulator, especially for manual controls and RAW capture. On iPhone, live view,
photos, M mode, focus and RAW+JPEG have been confirmed on an iPhone 15.

When reporting a problem, include the phone model, Android or iOS version, and the capabilities shown in **Menu → Set up →
page 2**. Reports are welcome in the [GitHub issue tracker](https://github.com/ahhj93/aube-camera/issues).
