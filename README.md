# Camera ISP (Android) v1.0.0

Kotlin/Android version of [webcam-viewer](https://github.com/asvkarthick/webcam-viewer): live camera
preview with camera, resolution and frame-rate selection, mirror, PNG snapshots, live statistics and
camera capabilities. Built so that image processing (GPU) and computer vision (CPU) steps can be added.

Full details, architecture and extension guide: [docs/camera-isp-details.html](docs/camera-isp-details.html)

## Requirements

- Android phone with Android 10 (API 29) or later and OpenGL ES 3.0
- Android Studio Narwhal (2025.1) or later, or JDK 17+ and the Android SDK (platform 36)
- Internet access for the first build (Gradle downloads itself and its plugins)

## Run with Android Studio

1. Unzip, then **File > Open** and choose the `camera-isp-android` folder. Wait for the Gradle sync.
   Accept the installation of SDK Platform 36 if asked. Keep the Gradle plugin version if Studio offers an upgrade.
2. On the phone: **Settings > About phone**, tap **Build number** 7 times, then turn on
   **Settings > System > Developer options > USB debugging**. Connect the USB cable and allow the computer.
3. Select the phone in the toolbar and press **Run**.
4. In the app tap **Start camera** and allow camera access.

## Run from the command line (Linux/macOS; on Windows use `gradlew.bat`)

```bash
cd camera-isp-android
export ANDROID_HOME=$HOME/Android/Sdk            # macOS: $HOME/Library/Android/sdk
yes | $ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager --licenses
chmod +x gradlew
./gradlew testDebugUnitTest                      # 19 unit tests, no phone needed
./gradlew installDebug                           # build and install on the connected phone
adb shell am start -n io.github.asvkarthick.cameraisp/.MainActivity
adb logcat -s CameraISP CameraController PreviewRenderer   # app log
```

The APK is `app/build/outputs/apk/debug/app-debug.apk`. The included GitHub Actions workflow builds
the same APK on every push.

## Versioning

Raise `versionCode` and `versionName` in `app/build.gradle.kts` on every change. The version is shown
in the app's title.
