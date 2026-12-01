# Setup: build and run the final app

These steps give you the same app, data and city map we showed in the end evaluation.

## What you need

| Tool | Version we used |
|---|---|
| Qualcomm QIDK board (Snapdragon 8 Gen 3, SM8650) | Android 14 |
| Qualcomm AI Runtime SDK (QAIRT / QNN) | **2.47.0.260601**, from the Qualcomm Package Manager / Software Center |
| Android Studio, or the command-line Android SDK | SDK 34, NDK **26.1.10909125**, CMake 3.22 |
| JDK | 17 (the one bundled with Android Studio is fine) |
| Python | 3.10+ (server and tools; the server needs nothing extra) |
| `adb`, `wget`, `curl`, `unzip`, `patch` | any recent version |

## 1. Get the code

```bash
git clone https://github.com/ESW-M26/esw-m26-8_primeteam.git
cd "esw-m26-8_primeteam/Code/Aqi app"
```

## 2. Fetch the dependencies

```bash
export QNN_SDK_ROOT=/path/to/qairt/2.47.0.260601
./get_dependencies.sh
```

This puts in place:
- the OpenCV SDK (`sdk/`)
- the Qualcomm sample sources the native code compiles with, plus our one patch (`app/src/main/cpp/`)
- the QNN runtime libraries (`app/src/main/jniLibs/arm64-v8a/`)
- our compiled models from the `final-app` release

If the download from GitHub fails, for example because you're not signed in to a private repository, open the
repository's **Releases** page, download `aqi_models_jnilibs.zip` and `aqi_models_assets.zip` into a `downloads/`
folder here, and run the script again.

## 3. Build and install

```bash
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

You can also open this folder in Android Studio and press **Run**. If Gradle can't find the Android SDK, create
`local.properties` with one line: `sdk.dir=/path/to/Android/Sdk`.

## 4. Put our drive on the QIDK (Drive mode and Fleet demo)

```bash
./tools/push_data_to_qidk.sh
```

This downloads `drive_front.mp4`, `drive_rear.mp4` and `qidk_fleet_demo.zip` from the release, if they aren't in
`tools/downloads/` yet, and copies them, with the drive's per-second table, into the app's folder on the QIDK.

## 5. Start the city map on the laptop

```bash
cd "../City AQI Server"
python3 server.py
```

- **Over USB,** run this in another terminal: `adb reverse tcp:8765 tcp:8765`.
- **On Wi-Fi,** put the QIDK and the laptop on the same network. The QIDK finds the server by itself.

The map opens at `http://localhost:8765`.

## 6. Use it

1. Open the app on the QIDK.
2. **Model Testing:** choose Transformer + ML, Benchmark, NPU, Full load, then Run. It takes about 45 s and should
   end at 77.8%.
3. **Drive mode** (tap the node marked 4): the phone videos play and are read live, next to the Air Node's class.
4. **Server box:** opens the Fleet demo. The 15 buses appear on the laptop map, and each bus shows the same class in
   the app and on the map.

## Useful commands

```bash
# run the full benchmark from the laptop (model 0 = Transformer + ML, power 1 = Burst)
adb shell am start -n com.qcom.aistack_objdetect/.BenchmarkActivity --ez autostart true --ei model 0 --ei power 1
# re-score the whole drive on the NPU (one reading every 5 s -> recorded/evening/model_scan_transformer_ml.csv)
adb shell am start -n com.qcom.aistack_objdetect/.OurDriveActivity --ez scan true
```

## Troubleshooting

- **"Could not start air quality readings":** the model files are missing. Check `app/src/main/jniLibs/arm64-v8a/libqnn_transformer_ml.so`
  and `app/src/main/assets/qnn_transformer_ml.bin`, then rebuild.
- **Drive page or Fleet is empty:** step 4 wasn't run, or the QIDK was unplugged during it. Run it again.
- **"Server not found" on the Fleet page:** run `adb reverse tcp:8765 tcp:8765` again after re-plugging the cable.
- **NPU errors on a different board:** the models are built for Hexagon HTP v75 (SM8650). Other chips need the
  models converted again with QAIRT for that chip.
