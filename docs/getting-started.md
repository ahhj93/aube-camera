# Get started

Aube runs on Android and, as an experimental preview, on iPhone. Both apps share the same interface, in English and
French.

## Android

You need Android 7.0 (API 24) or newer and a rear camera.

1. Download the latest `Aube-<version>.apk` from the [GitHub releases page](https://github.com/ahhj93/aube-camera/releases/latest).
2. Open the APK on your phone. If Android asks, allow installs from that source.
3. Grant camera access. On Android 7–9, grant storage access as well: Aube needs it to save and manage photos.

Photos are saved in `DCIM/Aube` with names such as `IMG_0001.JPG`. RAW files use the matching `.DNG` name.

To update, install the newer APK over the old one. Your settings and photos stay.

## iPhone

You need iOS 15 or newer.

!!! warning "Experimental"

    The iPhone app has only run in the iPhone simulator, with a simulated camera. Its real camera code has never been
    tried on a phone, so expect problems. [Reports are welcome](https://github.com/ahhj93/aube-camera/issues).

The app is not on the App Store. An iPhone only opens it once it is signed with your own Apple account.

**From a release (1.2.0 or later), with a Windows PC or a Mac:**

1. Download `Aube-<version>-unsigned.ipa` from the
   [GitHub releases page](https://github.com/ahhj93/aube-camera/releases/latest).
2. Sign and install it with a tool such as Sideloadly or AltStore.
3. Allow access to the camera and to the photo library.

**From the source, with a Mac and Xcode 26:**

1. Open `ios/Aube.xcodeproj`.
2. Under **Signing & Capabilities**, choose your Apple account and change the bundle identifier to one of your own.
3. Connect the iPhone, select it, and press **Run**.
4. Allow access to the camera and to the photo library.

With a free Apple account, iOS stops opening the app after 7 days; install it again to renew it.

Photos are saved in the iPhone's photo library.

## First shot

1. Turn the mode dial to **A+** for automatic shooting.
2. Frame the scene in live view.
3. Press the shutter and keep your finger on it: the camera focuses.
4. Release the shutter to take the photo. Slide away from it before releasing to cancel.
5. Press **MENU / PLAY** to review the saved photo.

For exposure controls, see [Shooting modes](shooting-modes.md). The [Controls](controls.md) page lists the buttons,
dials, and touch gestures.

## If something is unavailable

Camera capabilities vary from one phone, and one lens, to another. Aube checks them when it opens the camera, and leaves
unsupported options visible but unavailable. Open **Menu → Set up → page 2** to see what it detected, and read
[Camera support](camera-support.md) for more detail.
