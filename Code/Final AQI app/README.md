# Final AQI app (QIDK)

This is the Android app that runs on our Qualcomm QIDK in the final demo. It predicts the CPCB air-quality class from
two dashcam photos plus the weather, on the Hexagon NPU, and it can do that live on a moving vehicle.

**To build and run it, follow [`setup.md`](setup.md).** The main [project README](../../README.md) explains the final modes, results, and laptop connection.

**Models: [Google Drive — Trained Models](https://drive.google.com/drive/folders/1Tde61SaITnDiSVzcqi9VKrKyjehBsaCA?usp=sharing).** Download `AQI_app_models.zip`, and use matching final post-processing assets, including `trees_weather.bin`. See the setup guide for the local-package and split-package routes.

![The app's pages](../../Demos/images/app_home.jpg)

## What the app does

The home page shows the idea as a tree: the city server at the top, buses under it, this QIDK as bus 4, and the
model-testing machine under it. Three pages hang off it:

**Model Testing (Benchmark).**
- Pick a model: Transformer + ML (the final one), the single-view model, the Transformer alone, ResNet-50 or
  MobileNetV3.
- Run one photo, or the whole 1,977-pair test set, on the NPU, GPU or CPU.
- It shows accuracy, accuracy per class, photos per second and time per photo.
- It also shows the chip: a temperature dial where you drag the power-saver limit, temperature and NPU-load graphs,
  and where the time of one photo goes.
- Final model on the NPU: **77.8%** at about **43 photos/s**.

**Drive mode.**
- Plays our own 19 Nov 2026 drive (front and rear phone videos, in real time), the best 3 minutes.
- The NPU reads it live.
- How often it looks comes from the speed rule f(v), rounded up to whole readings each second.
- The answer passes the jump guard before it's shown.
- The page compares it, second by second, with our Air Node sensor.

**Fleet demo.**
- 15 buses, each replaying its own 2-minute part of our drive, all read for real on this one NPU.
- Each bus has its own f(v) and jump guard. All buses share the device's thermal state and NPU power profile.
- Every reading goes to the laptop server, which shows the city map. The class on each bus matches the server.

## How a reading works

1. **4 views of each photo:** original, middle band, CLAHE contrast and light blur.
2. **NPU:** AQIFormer INT8 runs on each view, and the results are averaged.
3. **CPU:** 58 numbers go to 1,800 XGBoost trees. The final answer is 0.4 × network + 0.6 × trees.
4. **Jump guard:** a jump of 2+ classes is shown only if the next reading agrees.
5. **Auto power:** Burst until the NPU reaches your limit, then Power saver until it is under 95% of it.

## Where the code is

| Path | What |
|---|---|
| `app/src/main/java/com/qcom/aistack_objdetect/` | All app code (Java). |
| ↳ `AppHomeActivity` | The home page and its tree. |
| ↳ `BenchmarkActivity`, `BenchmarkPipeline` | Model testing: loader threads → 8-slot queue → NPU → trees → scorer. |
| ↳ `OurDriveActivity`, `DriveBatchPlan`, `DynamicRate` | Drive mode, the one-second look windows and the f(v) rule. |
| ↳ `DemoActivity`, `LiveFleet`, `FleetLink` | The 15-bus fleet and its link to the server. |
| ↳ `QNNHelper`, `AqiPostProcessor`, `AqiSmoother` | NPU inference with 4 views, the trees and blend, and the jump guard. |
| ↳ `QidkPanel`, `ThermoGauge`, `LiveChart`, `FvView`, `JumpGuardView` | The device panels and charts. |
| `app/src/main/cpp/` | Native code: loading and running the QNN models (`src/`, `include/`). |
| `app/src/main/assets/` | Tree models, post-processing settings, the test split and map pictures (the big QNN model files are downloaded). |
| `patches/IOTensor.cpp.patch` | Our one change to Qualcomm's sample code: float32 / float16 input tensors. |
| `get_dependencies.sh` | Downloads or copies everything not stored in git. |
| `tools/push_data_to_qidk.sh`, `tools/drive_data/` | Puts our 19 Nov drive and the 15-bus fleet on the QIDK. |

## Dependencies and files outside git

| What | From |
|---|---|
| OpenCV 4.13.0 Android SDK | SourceForge, through the dependency script |
| QNN runtime libraries and SDK sample sources | Your installed Qualcomm QAIRT 2.47 SDK |
| Compiled models | The Google Drive link above or supplied split model packages |
| Drive videos and fleet package | Supplied local files; the data script also supports the `final-app` release if available |

You need your own installation of QAIRT 2.47. A source clone alone does not include every model, test photo, and video needed for the demonstration.
