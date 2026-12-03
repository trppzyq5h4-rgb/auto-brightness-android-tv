# Auto Brightness for Android TV

[Русский](README.md) · **English** · [Українська](README.uk.md) · [Türkçe](README.tr.md)

Auto brightness for Android TV panels **without a light sensor**: a regular USB camera (UVC) works as the light sensor and drives the panel backlight.

The screen stops blinding you at night and stops running at full brightness during the day — it follows the light in the room.

![Main screen](docs/screen-main-en.png)

## Why

Budget TV panels have no ambient light sensor: the backlight is either always at maximum (blinding at night, panel heats up) or always dim. This app takes a cheap USB camera and turns it into a sensor: it reads the frame brightness and sets the backlight through the system key `picture_backlight`.

## How it works

```
USB camera (UVC, 320×240, YUYV)
        │  only Y bytes (luma) are read, the image is never decoded
        ▼
median brightness of the central area
        ▼
smoothing (EMA) + dead zone
        ▼
mapping "dark frame → bright frame" onto "min brightness → max brightness"
        ▼
Settings.Global "picture_backlight" (0…100)
```

The camera **does not take pictures**: no image is assembled, decoded or stored. Only luma bytes are read from the raw frame — that is why a weak SoC handles it at 5% of a single core.

## Requirements

* Android TV 7.0+ (API 24) with USB host support
* UVC camera (MJPEG or YUYV), connected permanently
* firmware with a vendor backlight key — check on the TV:
  ```bash
  adb shell settings get global picture_backlight
  ```
  A number means the key exists and the app will work. `null` means your panel uses another key — set it in `GlobalBacklight.KEY`.
* adb for the one-time permissions

## Installation

1. Download `auto-brightness-tv-*.apk` from the [releases page](../../releases).
2. Install and grant permissions (without them the backlight cannot be written):
   ```bash
   adb install -r auto-brightness-tv-1.2.apk
   adb shell pm grant com.user.autobrightness android.permission.WRITE_SECURE_SETTINGS
   adb shell appops set com.user.autobrightness android:write_settings allow
   adb shell pm grant com.user.autobrightness android.permission.CAMERA
   ```
3. Open the app, press **Start**, confirm camera access once.

With `Autostart: on` the service starts by itself when the TV boots.

### Verifying the file

The APK is signed with a debug key and the checksum is published in the release. SHA-256 of `auto-brightness-tv-1.2.apk`:

```
c8ae9b081edad2586571999965ef54e7832c2b84d325c6aa4c16970d1d06f4e0
```

```bash
shasum -a 256 auto-brightness-tv-1.2.apk        # macOS / Linux
certutil -hashfile auto-brightness-tv-1.2.apk SHA256   # Windows
```

The hash is also shipped as `SHA256SUMS.txt` next to the APK. A build from source will have a different hash (non-reproducible build: own signing key and JDK version) — the checksum applies to the release file only.

## Language

The app is translated into Russian, English, Ukrainian and Turkish. Language is switched with the **Language** button at the bottom of the screen; "System default" follows the TV locale.

## Settings

A hint appears by itself after 3 seconds if you leave the focus on a setting.

![Hint](docs/screen-hint-en.png)

| Setting | What it does |
|---|---|
| **Minimum brightness, %** | Lower limit of the backlight. Higher — the screen never goes darker than this even in complete darkness. Lower — it can go almost to zero |
| **Maximum brightness, %** | Upper limit. Higher — brighter screen in bright light. Lower — no glare, less heat |
| **Dark frame (threshold), %** | Frame brightness at which the backlight drops to minimum. Higher — the room counts as dark sooner |
| **Bright frame (threshold), %** | Frame brightness at which the backlight reaches maximum. Lower — reaches full brightness sooner |
| **Reaction speed, %** | How fast the backlight follows changes. Higher — sharper, lower — smoother but delayed |
| **Smoothing (dead zone), %** | How much the light must change to move the backlight. Higher — fewer jumps and system writes |
| **Camera wake-up** | How often the camera wakes up: `continuous`, 5–45 s, 1–30 min |

![Settings](docs/screen-bottom-en.png)
Below the sliders there is a **Grant camera access** button: it shows the system USB permission dialog manually, in case you accidentally pressed "deny" or the system forgot the grant after a reboot.

## Resource usage

Measured on a real TV (4-core MediaTek, 2 GB RAM, Android 14):

| Mode | CPU | Memory (PSS) |
|---|---|---|
| Continuous stream, 320×240 YUYV | 20% of one core | 43 MB |
| Polling every 10 seconds | **5%** of one core | 42 MB |
| Screen off | 0% | no growth |

Memory was sampled seven times over three minutes — a plateau, no leaks. Reaction to light changes: up to 11 seconds when polling every 10 s.

### Camera modes that were tested

In MJPEG mode every frame is decoded, so YUYV without decoding turned out to be the cheapest:

| Mode | CPU | Memory |
|---|---|---|
| **320×240 YUYV 20 fps** | **20%** | 43 MB |
| 320×240 MJPEG 20 fps | 25% | 43 MB |
| 640×480 YUYV 20 fps | 32% | 47 MB |
| 800×600 YUYV 10 fps | 28% | 50 MB |
| 1280×720 YUYV 3 fps | 39% | 60 MB |
| 1920×1080 YUYV 5 fps | 47% | 84 MB |
| 1280×720 MJPEG 20 fps | 110% | 62 MB |

The mode can be overridden without rebuilding:

```bash
adb shell run-as com.user.autobrightness sh -c 'echo "640x480 YUYV 20" > files/uvc_mode.txt'
```

## Limitations

* `picture_backlight` is a vendor key; other firmware may name it differently.
* Some cameras (e.g. DEXP M100 R1) ignore the requested frame rate at 320×240 — only 30/25/20 fps are available.
* In polling mode the **camera LED blinks** on every measurement — that is expected.
* The app confirms the USB dialog through an Accessibility service (`UsbPermissionAccessibility`). With it disabled you have to confirm access with the remote after every boot.
* `WRITE_SECURE_SETTINGS` cannot be granted without adb.

## Building from source

```bash
cd auto-brightness-android-tv
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Stack: Kotlin, `minSdk 24`, `targetSdk 34`, AGP 9.4.1, libuvc via `AndroidUSBCamera`.

## Contributing

Issues and pull requests are welcome: backlight keys for other firmware, support for other cameras, optimizations. If it works on your panel — mention the model in an issue and I will add it to the compatibility list.

## License

MIT — see [LICENSE](LICENSE).
