# OpenZipgrab

Android APK wrapper for [zipgrab.py](zipgrab.py) ("paste links, get one zip"), built with [Chaquopy](https://chaquo.com/chaquopy/) (Python 3.12) and `yt-dlp`.

## Prebuilt APKs

Both APKs support Android 7.0+ (`minSdk 24`, `targetSdk 35`) on `arm64-v8a` and `x86_64`:

- **Release APK (signed):** [`apks/zipgrab-release.apk`](https://github.com/hassaanUK/OpenZipgrab/raw/main/apks/zipgrab-release.apk) (29 MB)
- **Debug APK:** [`apks/zipgrab-debug.apk`](https://github.com/hassaanUK/OpenZipgrab/raw/main/apks/zipgrab-debug.apk) (30 MB)

## Features

- Runs the ZipGrab local HTTP server inside the Android app process via Chaquopy Python 3.12 + `yt-dlp[default]`.
- Hosts the ZipGrab UI in a native Android `WebView` with Android `ACTION_SEND` share-target support (share links directly from other apps into ZipGrab).
- Saves finished `.zip` archives straight to your device's public **Downloads** folder using `MediaStore.Downloads` (Android 10+) or `Environment.DIRECTORY_DOWNLOADS` (Android 7–9), plus a **Share zip** action.
- Uses a `dataSync` foreground service while downloading so transfers continue smoothly if you switch apps.

## Building from Source

Requirements:
- Java 17+
- Android SDK (`compileSdk 35`, `minSdk 24`, `targetSdk 35`)
- Python 3.12 on `PATH` (for Chaquopy `buildPython`)
- Gradle 8.8+

```bash
gradle assembleDebug
```

To build a signed release APK, create `keystore.properties` in the repository root:

```properties
storeFile=your-release-keystore.jks
storePassword=...
keyAlias=...
keyPassword=...
```

Then run:

```bash
gradle assembleRelease
```

## Notes

- `ffmpeg` is not bundled in the APK, so `yt-dlp` falls back to its single-stream `"b"` format selector (matching `zipgrab.py` when `ffmpeg` is absent).
