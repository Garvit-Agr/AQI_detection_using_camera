# Camera-Based AQI Estimation on the Qualcomm QIDK

**Team 8 – PrimeTeam** · Embedded Systems Workshop (ESW) 2026, IIIT Hyderabad

| | |
|---|---|
| Team | Garvit Agrawal, Sanath Hegde, Parv Jain, Pranay Mehtta |
| Guide | Prof. Sachin Chaudhari |
| Teaching Assistant | Ansh Shah |
| Hardware | Qualcomm Innovators Development Kit (Snapdragon 8 Gen 3, Hexagon NPU) |

---

## The problem

Air quality monitoring stations are expensive (₹40 lakh to ₹1.6 crore each), so a city like Hyderabad has only a
handful of them. Traffic pollution, on the other hand, changes every few hundred metres. Low-cost PM sensors help,
but they drift and need regular recalibration.

Almost every vehicle already has a camera. Haze, visibility and the colour of the sky say a lot about the air, so we
asked: **can a dashcam view tell us the AQI category, and can it run on an edge device in real time?**

Our goal was to classify air quality into the six CPCB categories (Good, Satisfactory, Moderate, Poor, Very Poor,
Severe) from a front and rear traffic image plus temperature and humidity, and to run the full model on the QIDK's NPU.

## How it works

<p align="center"><img src="Demos/images/traqid_front_rear.jpg" width="720" alt="Front and rear dashcam images from TRAQID"></p>
<p align="center"><em>One sample from TRAQID: front and rear camera images taken at the same moment.</em></p>

### Dataset

We used **TRAQID** (Traffic-Related Air Quality Image Dataset, IIIT Hyderabad): 26,678 front + rear image pairs from
Hyderabad roads, with PM2.5, PM10, temperature and humidity, across three seasons and both day and night. We cleaned
the sensor data (removed impossible temperature dropouts, fixed 1,336 rows where PM2.5 > PM10, aligned day/night
labels) and worked with a 13,156-pair balanced subset. The data is heavily skewed: Satisfactory alone is about half
the pairs.

### Model

<p align="center"><img src="Demos/images/architecture.png" width="900" alt="Model architecture"></p>

The final model (we call it **Transformer + ML**) has two parts:

1. **Network (runs on the NPU).** Two ResNet-50 branches, one per camera view, each followed by a small conv head.
   The 2 × 2048 image features and 4 weather inputs are projected into 10 tokens and passed through a 6-layer
   transformer with weather-aware attention. Besides the AQI class, it also predicts season and time of day, which
   helped it learn more general features. It is quantised to INT8.
2. **Trees (run on the CPU).** A gradient-boosted tree model looks at the weather inputs and 12 simple haze features
   measured from the photos (haze level, sky contrast, sharpness, colour saturation, brightness, sky blueness).

The final answer is `0.4 × network + 0.6 × trees`. Each reading also averages 4 versions of the input
(original, middle band of the image, CLAHE contrast, light blur), which is a form of test-time augmentation.

### Running it on the QIDK

We exported the trained PyTorch models through ONNX to Qualcomm's QNN format and run them with the QNN runtime from an
Android app (Java + C++/JNI). The network runs INT8 on the Hexagon NPU, the trees and image processing run on the CPU,
and loader threads prepare the next image while the NPU is busy.

<p align="center"><img src="Demos/images/app_screens.jpg" width="900" alt="App screens on the QIDK"></p>
<p align="center"><em>The app on the QIDK: home screen, benchmark, drive mode, and live graphs.</em></p>

The app has these main parts:

- **Benchmark:** runs all 1,977 test pairs and reports accuracy, latency, FPS, temperatures and per-processor load.
- **Drive mode:** plays a recorded drive as a live feed. How often it reads the air depends on vehicle speed,
  and an "Auto" power mode switches the NPU between Burst and Power saver to keep it under a temperature limit.
- **Live pipeline:** the camera feed going through every stage, including a USB link to an ESP32 sensor node.
- **Recorded drive / Latency test:** process our own dashcam drives and measure where the time goes.

### From one vehicle to a city map

The air changes slowly: in TRAQID, the category 10 seconds later is the same 90% of the time. So one reading should
not stand alone. We built three layers of memory:

- **On the vehicle:** a jump of two or more categories waits for a second reading before it is shown.
- **Area map:** Hyderabad is split into 100 m cells. Each cell keeps an estimate and how sure it is (a Kalman
  filter on log AQI). Old readings fade, nearby cells share a little, and a surprising reading waits for a second
  one to confirm it.
- **City server:** many vehicles (for example city buses) send readings to one server, which builds the map and
  sends it back, so each vehicle can read less often where the map is already sure.

We also worked out how often a vehicle needs to look: a speed rule (`0.1 + v/90` looks per second) and a slower
rule based on the Nyquist rate of real AQI changes along TRAQID roads (`0.06 + v/335`).

<p align="center"><img src="Demos/images/city_map_demo.jpg" width="900" alt="City map demo"></p>
<p align="center"><em>Project demo: 13 simulated buses (replaying real TRAQID drives) building a city map on one QIDK.</em></p>

## Results

<p align="center"><img src="Demos/images/accuracy_steps.png" width="800" alt="Accuracy improvements"></p>

| Step | Accuracy |
|---|---|
| First INT8 run on the NPU | 64.4% |
| Fixed the input image layout fed to the NPU | 69.7% |
| Added a tree meta-classifier | 71.4% |
| 4-view test-time augmentation | 73.5% |
| Tree model retrained on weather inputs | 75.5% |
| Added 12 haze features to the trees (**final**) | **77.8%** (1,538 / 1,977) |

| Measurement | Value |
|---|---|
| NPU compute per view | ~1.5 ms |
| One full reading in the app (4 views + trees) | ~43 ms |
| INT8 on NPU vs FP32 on laptop (network only) | 71.8% vs 71.3% |
| Accuracy on whole days the model never saw | **~62%** |

**An honest note on the 77.8%.** TRAQID photos are only 5–10 seconds apart and the standard split is random, so most
test photos have a near-identical neighbour in training. When we hold out entire days, accuracy drops to about 62%.
That gap is the main thing we want to close next, and the reason we started collecting our own data.

Other things we tried that did not help: combining with MobileNetV3 or ResNet-50, YOLO vehicle counts, green-cover
share, stacking, per-class offsets, and other precisions (W8A16, FP16). INT8 on the NPU already matched FP32.

## Data collection

To test on roads and days the model has never seen, we started collecting our own data around IIIT Hyderabad with:

- a DDPAI dual dashcam (front + rear video, with its own GPS),
- the lab's **Air Node** (ESP32 with SDS011 PM sensor, AHT10 temperature/humidity, NDIR CO₂, RTC and SD card),
  reflashed to log one reading per second.

<p align="center"><img src="Demos/images/first_drive_route.jpg" width="520" alt="First test drive route"></p>
<p align="center"><em>First test drive (19 Nov 2026): a 9.6 km loop around IIIT, coloured by the class measured by the Air Node.</em></p>

The `Recorded drive` page in the app and `Code/City AQI Server/drive_tool.py` line up the video, GPS and sensor
readings so every frame gets a true class.

## Repository structure

```
Code/
├── Aqi app/                     QIDK Android app (final): source, models, QNN libraries, OpenCV, tools
├── City AQI Server/             map server, website, fleet simulator, drive processing tool
├── CNN model training/          dual-view CNN baseline training
├── CNN_ResNet50/, CNN_MobileNetV3/
├── Transformer_Model/           AQIFormer training
├── New Dataset Model Training/  training on the cleaned 13k dataset
└── Dog Breed Finder app/        our first QIDK app, used to learn the deployment flow
Demos/                           images and demo material
Presentation/                    final slides (PDF + PPTX)
Resources/                       research papers and dataset links
```

## Setup and running

Full steps are in [`Code/Aqi app/README.md`](Code/Aqi%20app/README.md) and
[`Code/City AQI Server/README.md`](Code/City%20AQI%20Server/README.md). In short:

**Requirements:** Android SDK 34, NDK 26.1.10909125, JDK 17, Git LFS, a QIDK with `adb`, Python 3 for the server.

```bash
git lfs install
git clone https://github.com/ESW-M26/esw-m26-8_primeteam.git
cd "esw-m26-8_primeteam/Code/Aqi app"

./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
tools/push_qidk_data.sh /path/to/TRAQID          # benchmark photos + drive video
```

City map server:

```bash
cd "Code/City AQI Server"
python3 server.py                  # open http://localhost:8765
python3 simulate_fleet.py          # optional: simulated buses
```

## Assumptions and constraints

- The model predicts the **category**, not an exact AQI number, so the app never shows a numeric AQI.
- Ground truth comes from PM sensors, which flicker between neighbouring categories; this limits the best possible
  accuracy.
- The QIDK has only one camera, so the front + rear model is evaluated on recorded dual-camera footage. Live latency
  is measured with the QIDK camera feeding the same frame as both views.
- TRAQID has no GPS. In the city demo, bus routes are placed on real Hyderabad roads but are simulated; this is
  marked in the app.
- Weather input uses fixed scaling (mean 30.99 °C / 38.61 %RH) taken from the training data.
- Models and native libraries are large and are stored with Git LFS.

## Demos and presentation

- Demo material and screenshots: [`Demos/`](Demos/)
- Final presentation: [`Presentation/`](Presentation/)

## References

- TRAQID: Traffic-Related Air Quality Image Dataset, ICVGIP 2024 ([dataset](https://github.com/omkathalkar/TRAQID-Traffic-Related-Air-Quality-Image-Dataset))
- AQIFormer, ICVGIP 2025 (the transformer design our model builds on)
- AQI Estimation using Real-time Traffic Data, IEEE WF-IoT 2022
- Qualcomm AI Engine Direct (QNN) SDK documentation
- CPCB National Air Quality Index
- Papers and dataset links are in [`Resources/`](Resources/)

## AI usage and transparency

We used AI assistants (LLM-based chat and coding tools) during this project. This is where and how:

| Where | How we used it |
|---|---|
| **Idea generation** | Brainstorming ways to improve accuracy (test-time augmentation, tree meta-classifier, haze features), the memory idea, and scaling the system to a city map with buses. |
| **Research** | Exploring the research already done in this field (image-based air quality estimation, traffic and pollution studies), and understanding QNN / Hexagon NPU documentation and errors. |
| **Code creation** | Writing a large part of the Java code for the Android AQI app (pages, drive mode, benchmark pipeline, sensor link, maps and graphs), plus helper Python scripts for the server and data tools. |
| **Learning** | Learning ML concepts we had not used before: transformers and attention, quantisation (INT8 vs FP16), gradient-boosted trees, Kalman filters, the Nyquist sampling idea, and how to evaluate models fairly. |

Example prompts:

- *"Our AQI model runs on the QIDK NPU at INT8 but accuracy dropped from 73% to 64%. What could cause this?"*
- *"How do we run a QNN context binary on the Hexagon NPU from an Android app using JNI?"*
- *"Suggest ways to improve a 6-class AQI classifier without retraining the network."*
- *"What is test-time augmentation, and which image views make sense for hazy traffic photos?"*
- *"Write a Java class that reads ESP32 serial data over USB on Android at 115200 baud."*

**Role of AI:** it was an assistant for ideas, explanations and code drafts. We chose the approach, trained the
models, ran every experiment and measurement on the QIDK ourselves, tested the app on the device, collected the drive
data, and reviewed and debugged the generated code before using it. All results in this README come from our own runs.
