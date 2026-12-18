#!/usr/bin/env bash
# JDK 17, Android platform 35, Build Tools 35.0.0 and NDK r27d.
set -euo pipefail
cd "$(dirname "$0")"
flavor=${1:-debug}
case "$flavor" in
    debug|unsigned) ;;
    *) echo "Usage: ./build.sh [debug|unsigned]" >&2; exit 2 ;;
esac
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
: "${sdk:?Set ANDROID_HOME to the Android SDK directory}"
if [[ -n "${JAVA_HOME:-}" ]]; then export PATH="$JAVA_HOME/bin:$PATH"; fi
bt="$sdk/build-tools/${BUILD_TOOLS_VERSION:-35.0.0}"
platform="$sdk/platforms/android-35/android.jar"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$sdk/ndk/27.3.13750724}"
for tool in java javac jar keytool python3 zip unzip; do
    command -v "$tool" >/dev/null || { echo "Missing tool: $tool" >&2; exit 1; }
done
for path in "$platform" "$bt"/{aapt2,d8,apksigner,zipalign,core-lambda-stubs.jar} "$ANDROID_NDK_HOME/source.properties"; do
    [[ -f "$path" ]] || { echo "Missing SDK component: $path" >&2; exit 1; }
done
python3 tests/check_assets.py
python3 native/build.py
out="build/$flavor"
mkdir -p "$out"/{classes,dex,generated,litert}
find "$out/classes" "$out/generated" "$out/dex" -type f -delete
for name in litert-api litert; do
    unzip -p "third_party/litert/$name.aar" classes.jar > "$out/litert/$name.jar"
done
for abi in arm64-v8a armeabi-v7a x86 x86_64; do
    unzip -p third_party/litert/litert.aar "jni/$abi/libtensorflowlite_jni.so" > "build/lib/$abi/libtensorflowlite_jni.so"
done
# Keep Java/JNI names stable. Only the installed development package gets a suffix.
link=()
if [[ "$flavor" == debug ]]; then
    link+=(--rename-manifest-package dev.local.fieldcamera.debug)
fi
"$bt/aapt2" compile --dir res -o "$out/res.zip"
"$bt/aapt2" link -0 tflite --java "$out/generated" -I "$platform" -A assets \
    --manifest AndroidManifest.xml ${link[@]+"${link[@]}"} -o "$out/base.apk" "$out/res.zip"
javac -classpath "$out/litert/*" -encoding UTF-8 -source 8 -target 8 \
    -bootclasspath "$bt/core-lambda-stubs.jar:$platform" -d "$out/classes" \
    "$out/generated/dev/local/fieldcamera/R.java" src/dev/local/fieldcamera/*.java
jar cf "$out/code.jar" -C "$out/classes" .
"$bt/d8" --release --min-api 30 --lib "$platform" --output "$out/dex" "$out/code.jar" "$out"/litert/*.jar
cp "$out/base.apk" "$out/combined.apk"
(cd "$out/dex" && zip -q -0 ../combined.apk classes.dex)
(cd build && zip -q "$flavor/combined.apk" lib/*/libchromaraw.so lib/*/libtensorflowlite_jni.so)
"$bt/zipalign" -f 4 "$out/combined.apk" "$out/Chroma-unsigned.apk"
apk="$out/Chroma-unsigned.apk"
if [[ "$flavor" == debug ]]; then
    # Local test certificates only. The published signing key never enters this build.
    key="$out/debug.keystore"
    if [[ ! -f "$key" ]]; then
        keytool -genkeypair -keystore "$key" -alias androiddebugkey -keyalg RSA -keysize 2048 \
            -validity 10000 -dname "CN=Chroma Debug" -storepass android -keypass android
    fi
    apk="$out/Chroma-debug.apk"
    "$bt/apksigner" sign --v4-signing-enabled false --ks "$key" --ks-pass pass:android \
        --out "$apk" "$out/Chroma-unsigned.apk"
    "$bt/apksigner" verify --verbose "$apk"
fi
"$bt/zipalign" -c 4 "$apk"
echo "Built $apk"
