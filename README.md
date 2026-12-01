# Evaluation of AQI Estimation Algorithms

### Team Details
- Team Number: 8
- Team Name: PrimeTeam
- Members: Parv Jain, Sanath Hegde, Garvit Agrawal, Pranay Mehtta
- Course/Module: Embedded Systems Workshop (ESW), IIIT Hyderabad
- Guide: Prof. Sachin Chaudhari · Teaching Assistant: Ansh Shah

---

## What this project is about

Hyderabad has only a handful of air-quality monitoring stations, and each one costs ₹40 lakh to ₹1.6 crore. But traffic
pollution changes every few hundred metres. Almost every bus already carries a dashcam, so we asked: **can a dashcam
on a bus tell us the air quality, street by street?**

We built a model that looks at the **front and rear dashcam photos**, together with **temperature, humidity, season
and day/night**, and predicts the official **CPCB AQI class**: Good, Satisfactory, Moderate, Poor, Very Poor or
Severe. The whole thing runs **on the vehicle**, on the Hexagon NPU of a Qualcomm QIDK (Snapdragon 8 Gen 3). A small
laptop server then joins the readings from many buses into a live map of 100 m blocks.

## What we built

| Part | What it does | Where |
|---|---|---|
| **The final QIDK app** | Model testing on the 1,977-pair test set, a live Drive mode on our own drive, and a 15-bus Fleet demo, all on the NPU | [`Code/Aqi app`](<Code/Aqi app>) |
| **City AQI server + website** | Receives every bus's readings and draws the live city map | [`Code/City AQI Server`](<Code/City AQI Server>) |
| Earlier work | Training code for the CNN, MobileNetV3 and Transformer models, the first AQI app, the Dog Breed Finder warm-up app | other folders in [`Code/`](Code) |

## How it works, in short

1. **Model.** AQIFormer reads both camera views and the weather together, through a transformer. On top, 1,800
   XGBoost trees on the CPU read 58 numbers from the network. The final answer is 40% network and 60% trees.
2. **On the NPU.** The model is converted to INT8 with Qualcomm's QNN tools. One reading looks at 4 versions of each
   photo (original, middle band, contrast boost, light blur) and averages them.
3. **On the CPU.** Loader threads prepare the next photos while the NPU works. A jump guard keeps the shown class
   steady, and an auto power mode switches between Burst and Power saver around a temperature limit you set.
4. **On a moving vehicle.** How often to look is a dynamic rule: f(v) = floor + (ceiling − floor) × headroom × need,
   with the Nyquist rate as the floor. Each second takes ⌈f(v)⌉ readings.
5. **City map.** Every bus sends its class, GPS, time and the age of the reading. The server keeps one estimate per
   100 m block and blends buses by how sure and how fresh each reading is.

## Results

| What | Result |
|---|---|
| Accuracy on the TRAQID test set (1,977 pairs), on the QIDK NPU | **77.8%** (1,538 right) |
| Offline, the same model in FP32 on a PC | 73.0% |
| Speed on the NPU, full reading (4 views + trees) | **43 samples / s** |
| One AQIFormer sample: CPU / GPU / NPU | 110 ms / 50 ms / **7 ms** |
| CPU loaders feeding the NPU | +28% samples per second |
| Jump guard | 42% fewer false big jumps, accuracy kept |
| Our own drive (19 Nov 2026, phone videos), the 3-minute Drive mode segment | 88.9% exact |

More numbers, charts and the reasoning behind every choice are in the presentation.

## Repository structure

- [`Code/`](Code): all source code, with a README in every project folder and a step-by-step
  [`setup.md`](<Code/Aqi app/setup.md>) for the final app.
- [`Demos/`](Demos): screenshots of the app and the city map, and links to the demo videos.
- [`Presentation/`](Presentation): the final end-evaluation deck (PDF).
- [`Resources/`](Resources): papers and dataset links.

## Run it yourself

Everything is in [`Code/Aqi app/setup.md`](<Code/Aqi app/setup.md>). In short:

```bash
cd "Code/Aqi app"
export QNN_SDK_ROOT=/path/to/qairt/2.47.0.260601
./get_dependencies.sh                   # OpenCV, Qualcomm SDK files, our models (from the "final-app" release)
./gradlew :app:assembleDebug && adb install -r app/build/outputs/apk/debug/app-debug.apk
./tools/push_data_to_qidk.sh             # our drive + the 15-bus fleet onto the QIDK
python3 "../City AQI Server/server.py"    # the city map, on the laptop
```

Large files (compiled models, drive videos) are not in git because of GitHub's file-size limit. They are attached
to the repository's **Releases** page under the tag `final-app`, and the scripts above download them.

## Assumptions and constraints

- Built and tested on the QIDK (Snapdragon 8 Gen 3, SM8650, Hexagon HTP v75) with QAIRT / QNN SDK 2.47.
- Weather inputs come from our Air Node sensor and the TRAQID data.
- The Fleet demo runs 15 buses on one QIDK, each reading its own part of our real drive.
- We show CPCB classes only, never raw AQI numbers.

## AI usage
