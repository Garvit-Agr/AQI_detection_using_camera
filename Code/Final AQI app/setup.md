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
cd "esw-m26-8_primeteam/Code/Final AQI app"
```

## 2. Fetch dependencies and download the models

Download the compiled models from **[Google Drive: Trained Models](https://drive.google.com/drive/folders/1Tde61SaITnDiSVzcqi9VKrKyjehBsaCA?usp=sharing)**. The combined archive is named `AQI_app_models.zip`.

First prepare OpenCV and the Qualcomm runtime/native sources, using your installed QAIRT SDK:

```bash
export QNN_SDK_ROOT=/path/to/qairt/2.47.0.260601
./get_dependencies.sh --dependencies-only
unzip -o "/path/to/AQI_app_models.zip" -d app/src/main/
```

This puts in place:
- the OpenCV SDK (`sdk/`)
- the Qualcomm sample sources the native code compiles with, plus our one patch (`app/src/main/cpp/`)
- the QNN runtime libraries (`app/src/main/jniLibs/arm64-v8a/`)
- the compiled models from the downloaded archive

Check that the package matches the final app. It needs the model `.so` libraries, `qnn_*.bin` assets and matching post-processing files, including `trees_weather.bin`. An older archive without that file needs the current final asset package from the team.

Alternatively, place `aqi_models_jnilibs.zip` and `aqi_models_assets.zip` in `downloads/` and run `./get_dependencies.sh` without the flag. That route uses existing local archives first and otherwise tries the `final-app` release.

If a GitHub release download fails or the release is unavailable, use supplied local packages. The Drive link above is the model location; it does not guarantee availability of later drive videos and fleet packages.

## 3. Build and install

```bash
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

You can also open this folder in Android Studio and press **Run**. If Gradle can't find the Android SDK, create
`local.properties` with one line: `sdk.dir=/path/to/Android/Sdk`.

## 4. Install the benchmark images

The test manifest is included in the app, but the PNGs must be installed separately. After opening the installed debug app once, run this from the prepared dataset directory containing `New_front` and `New_rear`:

```bash
cd "/path/to/prepared/TRAQID"
adb shell run-as com.qcom.aistack_objdetect mkdir -p files
tar -cf - New_front New_rear | adb shell run-as com.qcom.aistack_objdetect tar -xf - -C files
```

Filenames must match the `Image` IDs in `app/src/main/assets/test_split.csv`. This private storage is separate from the recorded-video location. Return to `Code/Final AQI app` before the next step.

## 5. Put our drive on the QIDK (Drive mode and Fleet demo)

Supply `drive_front.mp4`, `drive_rear.mp4` and `qidk_fleet_demo.zip` in `tools/downloads/`, then run:

```bash
./tools/push_data_to_qidk.sh
```

This uses those local files first and tries the release if they are absent. It copies the videos and fleet data, with the drive's per-second table, into the app's folder on the QIDK. If the release is unavailable, obtain matching files from the team. Unrelated videos will not align with the plan.

## 6. Start the city map on the laptop

```bash
cd "../City AQI Server"
python3 server.py
```

- **Over USB,** run this in another terminal: `adb reverse tcp:8765 tcp:8765`.
- **On Wi-Fi,** put the QIDK and the laptop on the same network. The QIDK finds the server by itself.

The map opens at `http://localhost:8765`.

## 7. Use it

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
