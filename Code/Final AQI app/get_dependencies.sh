#!/bin/bash
# Fetches everything the app needs that is not stored in git, so the build is identical to the app on our QIDK.
#
#   export QNN_SDK_ROOT=/path/to/qairt/2.47.0.260601      # Qualcomm AI Runtime (QAIRT / QNN) SDK 2.47
#   ./get_dependencies.sh [--dependencies-only]
#
# What it does:
#   1. OpenCV 4.13.0 Android SDK                      -> sdk/
#   2. Qualcomm SDK sources the app compiles with     -> app/src/main/cpp/{Log,PAL,Utils,QNN,include}
#      (plus our one change to Utils/IOTensor.cpp: float32 / float16 tensors, patches/IOTensor.cpp.patch)
#   3. QNN runtime libraries (CPU, GPU, HTP v66-v81)  -> app/src/main/jniLibs/arm64-v8a/
#   4. Our compiled models (8 .so + 4 .bin)           -> app/src/main/jniLibs/arm64-v8a/ and app/src/main/assets/
#      from the GitHub release "final-app" (or from files you put in downloads/ yourself)
set -e
cd "$(dirname "$0")"
DEPENDENCIES_ONLY=false
case "${1:-}" in
  "") ;;
  --dependencies-only) DEPENDENCIES_ONLY=true ;;
  *) echo "Usage: $0 [--dependencies-only]"; exit 1 ;;
esac
RELEASE=https://github.com/ESW-M26/esw-m26-8_primeteam/releases/download/final-app
JNI=app/src/main/jniLibs/arm64-v8a
CPP=app/src/main/cpp

[ -z "$QNN_SDK_ROOT" ] && { echo "Set QNN_SDK_ROOT to the QAIRT 2.47 SDK folder first (see setup.md)."; exit 1; }
echo "QNN SDK: $QNN_SDK_ROOT"

echo "== 1. OpenCV 4.13.0"
if [ ! -d sdk ]; then
  wget -q --show-progress -O opencv.zip https://sourceforge.net/projects/opencvlibrary/files/4.13.0/opencv-4.13.0-android-sdk.zip/download
  unzip -q opencv.zip && rm opencv.zip
  mkdir sdk && mv OpenCV-android-sdk/sdk/* sdk/ && rm -r OpenCV-android-sdk
fi

echo "== 2. Qualcomm SDK sources"
SA="$QNN_SDK_ROOT/examples/QNN/SampleApp/SampleApp/src"
rm -rf "$CPP/Log" "$CPP/PAL" "$CPP/Utils" "$CPP/QNN"
cp -R "$SA/Log" "$SA/PAL" "$SA/Utils" "$CPP/"
cp "$SA/QnnTypeMacros.hpp" "$CPP/include/"
mkdir -p "$CPP/QNN"
for x in "$QNN_SDK_ROOT"/include/QNN/*; do
  if [ -d "$x" ]; then cp -R "$x" "$CPP/QNN/"; else cp "$x" "$CPP/include/"; fi
done
(cd "$CPP" && patch -p0 -s < ../../../../patches/IOTensor.cpp.patch)

echo "== 3. QNN runtime libraries"
mkdir -p "$JNI"
cp "$QNN_SDK_ROOT"/lib/aarch64-android/*.so "$JNI/"
for v in 66 68 69 73 75 79 81; do                 # in this order: the newest copy of a shared name wins
  cp "$QNN_SDK_ROOT"/lib/hexagon-v$v/unsigned/*.so "$JNI/" 2>/dev/null || true
  cp "$QNN_SDK_ROOT"/lib/hexagon-v$v/unsigned/*.cat "$JNI/" 2>/dev/null || true
done

echo "== 4. Our models"
mkdir -p downloads app/src/main/assets
if [ "$DEPENDENCIES_ONLY" = true ]; then
  echo "Dependencies ready. Extract the model package into app/src/main/ before building (see setup.md)."
  exit 0
fi
for f in aqi_models_jnilibs.zip aqi_models_assets.zip; do
  [ -f "downloads/$f" ] || curl -fL -o "downloads/$f" "$RELEASE/$f" || {
    echo "Could not download $f. Get it from the repository's Releases page (tag final-app) into downloads/ and run again."
    exit 1; }
done
unzip -oq downloads/aqi_models_jnilibs.zip -d app/src/main
unzip -oq downloads/aqi_models_assets.zip -d app/src/main

echo "== done: $(ls "$JNI" | wc -l) native libraries, $(ls app/src/main/assets | wc -l) asset files."
echo "Build:  ./gradlew :app:assembleDebug     Install:  adb install -r app/build/outputs/apk/debug/app-debug.apk"
