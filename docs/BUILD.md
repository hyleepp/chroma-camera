# Build Chroma

The development APK and the unsigned release APK use the same Java sources, native code and assets. No Gradle installation or production signing key is needed. The shell scripts target macOS and x86-64 Linux. Version 0.57 was checked on macOS with JDK 17, Android SDK 35, Build Tools 35.0.0 and NDK r27d.

## Toolchain

Install JDK 17, Python 3.9 or later, Bash, zip, unzip, and the Android SDK command-line tools. Set `JAVA_HOME` and `ANDROID_HOME` to the installed JDK and SDK directories. Using [sdkmanager](https://developer.android.com/tools/sdkmanager), install the following packages.

```sh
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" \
  "platform-tools" "platforms;android-35" "build-tools;35.0.0" "ndk;27.3.13750724"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/build-tools/35.0.0:$PATH"
```

The default NDK directory is `$ANDROID_HOME/ndk/27.3.13750724`. For a standalone r27d installation set `ANDROID_NDK_HOME`. Before compilation the build verifies the model, AARs, LibRaw source archive, sample images and XMP examples against third_party/SHA256SUMS. The build does not fetch dependencies.

## Local development

```sh
git clone https://github.com/hyleepp/chroma-camera.git
cd chroma-camera
./build.sh
./tests/run.sh
adb install -r build/debug/Chroma-debug.apk
adb shell am start -n dev.local.fieldcamera.debug/dev.local.fieldcamera.CameraActivity
```

The debug build generates a test key in the ignored `build/debug/` directory. Keep that key to install future debug updates over the same test installation. This key is for local builds only. Release and debug builds have separate settings and private files.

The LUT test checks 30,000 channel permutations, domain clipping, combined 1D and 3D transforms, and invalid input. For camera and device checks see the [manual test plan](../CONTRIBUTING.md).

## Compare a release

```sh
./build.sh unsigned
curl -fLO https://github.com/hyleepp/chroma-camera/releases/download/v0.57/Chroma-0.57.apk
curl -fLO https://github.com/hyleepp/chroma-camera/releases/download/v0.57/SHA256SUMS
shasum -a 256 -c SHA256SUMS
apksigner verify --verbose --print-certs Chroma-0.57.apk
python3 tests/compare_apk.py build/unsigned/Chroma-unsigned.apk Chroma-0.57.apk
```

On Linux, `sha256sum -c SHA256SUMS` can replace the shasum command. For this comparison use the source at Git tag `v0.57`. The unsigned build keeps the release package ID `dev.local.fieldcamera`. Its contents can be compared without publishing the private signing key.

The 0.57 signer certificate SHA-256 is `8232312f794ff248a00e9d247512e766744f64ec709e44def08fb91ff8cba245`. The original local certificate identifies itself as `CN=Ring Probe Local Build`.

The comparison script checks the names and uncompressed bytes of payload files. It skips JAR signature records, APK signing blocks and container metadata. Verify the downloaded APK's signature and digest separately. A different compiler, SDK or host can change native libraries or resource ordering. See [Android APK signing](https://developer.android.com/tools/apksigner).

## Native and artwork sources

- `native/build.py` builds libchromaraw.so for arm64-v8a, armeabi-v7a, x86_64 and x86. It checks the LibRaw archive before extracting it into the ignored build directory.
- `python3 artwork/draw_iris.py` regenerates the logo vectors, the watermark and the aperture animation geometry. Generated Android resources are already checked in.
- After changing the NDK, native compiler options or LibRaw sources, rebuild from a fresh checkout or clean the generated native object directory. Avoid deleting your debug signing key.
