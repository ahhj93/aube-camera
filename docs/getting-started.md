# Get started

## Requirements

- Android 7.0 (API 24) or newer.
- A rear camera.
- Camera permission. Android 7–9 also needs storage permission to save and manage photos.

Camera capabilities vary by device. Aube checks them when it opens the camera and marks unavailable settings in the
Q screen and menus.

## Install

1. Download the latest `Aube-<version>.apk` from the [GitHub releases page](https://github.com/ahhj93/aube-camera/releases/latest).
2. Open the APK on your phone. If Android asks, allow installs from that source.
3. Grant camera access. On Android 7–9, grant storage access as well.
4. Open **Menu → Set up → page 2** to see the capabilities detected for the current camera.

Photos are saved in `DCIM/Aube` with names such as `IMG_0001.JPG`. RAW files use the matching `.DNG` name.

## iPhone

The iPhone app needs iOS 15 or newer. It is experimental: it shares the Android app's interface, but has only run in
the simulator so far. It is not on the App Store: an iPhone only opens it once it is signed with your own Apple account.

From a release (1.2.0 or later), with a Windows PC or a Mac:

1. Download `Aube-<version>-unsigned.ipa` from the
   [GitHub releases page](https://github.com/ahhj93/aube-camera/releases/latest).
2. Sign and install it with a tool such as Sideloadly or AltStore.
3. Allow access to the camera and to the photo library.

From the source, with a Mac and Xcode 26:

1. Open `ios/Aube.xcodeproj`.
2. Under **Signing & Capabilities**, choose your Apple account and change the bundle identifier to one of your own.
3. Connect the iPhone, select it, and press **Run**.
4. Allow access to the camera and to the photo library.

With a free Apple account, iOS stops opening the app after 7 days; install it again to renew it.

## First shot

1. Turn the mode dial to **A+** for automatic shooting.
2. Frame the scene in live view.
3. Press the shutter halfway to focus.
4. Release the shutter to take the photo. Slide away from the shutter before releasing to cancel.
5. Press **MENU / PLAY** to review the saved photo.

For exposure controls, see [Shooting modes](shooting-modes.md). The [Controls](controls.md) page lists the buttons,
dials, and touch gestures.

## If something is unavailable

The phone's camera module may not expose that feature through Camera2. Aube leaves unsupported options visible but
unavailable so you can see what the device cannot do. Read [Camera support](camera-support.md) for more detail.
