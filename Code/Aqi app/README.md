# QIDK AQI app

Android app for the QIDK (SM8650, Hexagon HTP V75). Package `com.qcom.aistack_objdetect`.

It classifies air quality into the 6 CPCB AQI classes (Good to Severe) from a front + rear traffic photo pair plus
temperature, humidity, season and day/night.

## Model

DualViewAQIModel: two ResNet-50 branches (front, rear), a weather-aware transformer (6 layers), and heads for AQI
class, season and time of day, running INT8 on the NPU. On the CPU, gradient-boosted trees use the weather inputs and
12 haze features from the photos; the final answer is 0.4 x network + 0.6 x trees. Each reading averages 4
test-time-augmentation views.

| | Accuracy (1,977 TRAQID test pairs) |
|---|---|
| Network + TTA | 73.5% |
| + weather trees | 75.5% |
| + haze features (final app) | 77.8% |
| Whole days held out | about 62% |

NPU time is about 1.5 ms per view, about 43 ms for a full reading.

## Folders

| Folder | What |
|---|---|
| `app/` | The Android app: Java, C++/JNI, resources, models (`assets/`), QNN libraries (`jniLibs/`) |
| `sdk/` | OpenCV for Android (arm64 only) |
| `tools/` | Scripts that make the on-device data and push it to a QIDK |
| `qidk-data/drive/` | Pre-recorded drive used by Drive mode |

Models and native libraries are stored with Git LFS (`git lfs install` before cloning).

## Requirements

- Android Studio or the command line with JDK 17
- Android SDK 34, NDK 26.1.10909125, CMake 3.18+
- Git LFS (models and native libraries)
- A QIDK with `adb` access

Create `local.properties` with your SDK path (`sdk.dir=/path/to/Android/Sdk`) if Android Studio does not do it.

## Build and install

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Then copy the run-time data (benchmark photos, drive video, optional demo fleet):

```bash
tools/push_qidk_data.sh /path/to/TRAQID [/path/to/demo_fleet_out]
```

## What is in the app

| Page | What it does |
|---|---|
| Home | Run the model on a test pair, or benchmark the 1,977 test pairs (accuracy, latency, FPS, temperatures). |
| Drive mode | A pre-recorded drive played as a live feed; look rate set by speed, power mode set by NPU temperature. |
| Live pipeline | Camera feed through every stage: frames, change watch, NPU, sensors, area map, look rate, dataset. |
| Project demo | 13 simulated buses building a city AQI map on one QIDK. |
| Recorded drive | Runs the model on a dashcam drive (front + rear clips + `plan.csv`) and writes `readings.csv`. |
| Latency test | Time per reading, split by stage. |

## Models

| File | Model |
|---|---|
| `assets/qnn_transformer_ml.bin`, `jniLibs/.../libqnn_transformer_ml.so` | Transformer + ML (default), INT8 |
| `jniLibs/.../libqnn_transformer_ml_fp16.so` | Same network in FP16 for the GPU |
| `assets/qnn_transformer.bin`, `libqnn_transformer.so` | Transformer only |
| `assets/qnn_resnet.bin`, `libqnn_resnet.so` | ResNet-50 baseline |
| `assets/qnn_mobilenet.bin`, `libqnn_mobilenet.so` | MobileNetV3 baseline |
| `assets/trees.bin`, `assets/postprocess.json` | Tree classifier and blend settings |

Only the QNN libraries this chip needs are included (CPU, GPU, HTP with the V75 stub/skel, System).

## adb shortcuts

```bash
adb shell am start -n com.qcom.aistack_objdetect/.DriveActivity --es source video --ez demo true
adb shell am start -n com.qcom.aistack_objdetect/.LivePipelineActivity --es source test --ez fake_sensor true
adb shell am start -n com.qcom.aistack_objdetect/.RecordedDriveActivity --es drive <name> --ez autorun true
adb shell am start -n com.qcom.aistack_objdetect/.LatencyTestActivity --ez autorun true --es power burst --ei runs 40
adb shell am start -n com.qcom.aistack_objdetect/.DemoActivity
```

Live pipeline extras: `--ez fake_sensor`, `--ez record`, `--es server http://<laptop>:8765`, `--es test_gps "lat,lon"`,
`--ez test_route true`, `--es source test|camera|usb|clips`.

## Sensor node

An ESP32 sensor node on the USB port is read at 115200 baud (CP210x, CH340 or CDC). Lines like
`AQ,<temp>,<hum>,<pm25>,<pm10>` and the Air Node's `[DATA] ...` lines are both understood.
