[![Final evaluation presentation and demo video — open Google Drive](Demos/images/final_evaluation_banner.svg)](https://drive.google.com/drive/folders/1FjdTpMGe1MSCraR38Dk70s321sVTyl4p)

**[View the final presentation on GitHub (PDF)](https://github.com/ESW-M26/esw-m26-8_primeteam/blob/main/Presentation/PrimeTeam_End_Evaluation_Final.pdf)**

<div align="center">

# Air quality from traffic video

### Final AQI app · Qualcomm QIDK · PrimeTeam

**A camera on the vehicle. A CPCB category on the device. A shared map on the laptop.**

[Run the app](#run-the-final-app) · [See the demo](#the-final-app) · [Results](#results) · [PDF](Presentation/PrimeTeam_End_Evaluation_Final.pdf) · [PowerPoint presentation](Presentation/PrimeTeam_End_Evaluation_Final.pptx)

</div>

## Quick links

| What you need | Links |
|---|---|
| Final app | [Source code](<Code/Final AQI app>) · [App guide](<Code/Final AQI app/README.md>) · [Setup and installation](<Code/Final AQI app/setup.md>) |
| Laptop server and website | [Source code](<Code/City AQI Server>) · [Server setup](<Code/City AQI Server/README.md>) · [Connection guide](#connect-the-laptop-map) |
| AQI model downloads | [Google Drive: Trained Models](https://drive.google.com/drive/folders/1Tde61SaITnDiSVzcqi9VKrKyjehBsaCA?usp=sharing) · [Model installation](#3-download-the-aqi-models) |
| Dataset and drive | [Dataset links](Resources/dataset_links.txt) · [19 November data ZIP](Resources/19Nov2026_Drive_Data.zip) · [Recorded-drive tables](<Code/Final AQI app/tools/drive_data>) · [Data guide](#our-drive-and-the-data-behind-it) |
| Our AI chats | [Shared Gemini conversation](https://share.gemini.google/AGJGYElBN3WS) · [Gemini chat PDF](Resources/gemini-AI-chat.pdf) · [AI usage disclosure](#ai-usage-and-transparency) |
| All source code | [Code directory](Code) · [Code overview](Code/README.md) · [Final-app code map](#code-map-and-useful-commands) |
| CNN baseline | [Source code](<Code/CNN model training>) · [Run guide](#cnn-baseline) |
| ResNet-50 | [Source code](Code/CNN_ResNet50) · [Run guide](#resnet-and-mobilenet) |
| MobileNetV3 | [Source code](Code/CNN_MobileNetV3) · [Run guide](#resnet-and-mobilenet) |
| Earlier Transformer | [Source code](Code/Transformer_Model) · [Run guide](#earlier-transformer) |
| Cleaned-data models | [Transformer](<Code/New Dataset Model Training/Transformer_Model>) · [ResNet-50](<Code/New Dataset Model Training/RESNET50_NEW>) · [MobileNet](<Code/New Dataset Model Training/MobileNet>) · [Run guides](#cleaned-data-experiments) |
| First QIDK deployment | [Dog Breed Finder source](<Code/Dog Breed Finder app>) · [Setup guide](<Code/Dog Breed Finder app/Part1_AI_Model_Generation/QIDK_Setup_and_Baseline_Deployment.md>) · [Android project](<Code/Dog Breed Finder app/Part2_Android_Deployment/image-classifiers>) |
| Demos | [Screenshots and walkthrough](Demos/README.md) · [All demo images](Demos/images) · [Try the final demo](#try-the-demonstration) |
| Presentations | [Final PDF](Presentation/PrimeTeam_End_Evaluation_Final.pdf) · [PowerPoint presentation](Presentation/PrimeTeam_End_Evaluation_Final.pptx) · [Earlier evaluation material](Presentation/README.md) |
| References and support | [Resources](Resources/README.md) · [Research papers](<Resources/Research Papers>) · [Troubleshooting](#troubleshooting) |

![The laptop website showing bus nodes, their categories, and the blocks they have visited](Demos/images/city_map_website.jpg)

We built an Android application that predicts a **CPCB air-quality category** from front and rear traffic images, together with temperature, humidity, season, and day/night information. Inference runs locally on the Qualcomm QIDK. A laptop server combines observations from vehicles into a map of **100 m × 100 m blocks**.

The final app brings our experiments into three places: **Model Testing**, **Drive mode**, and **Fleet demo**. This README starts with that finished system. The earlier training experiments and their run guides are [at the end](#earlier-work-and-how-to-run-it).

| Test-set accuracy | Final benchmark speed | Own-drive collection | Fleet demonstration |
|:---:|:---:|:---:|:---:|
| **77.8%** | **About 43 samples/s** | **11 km · about 1 hour** | **15 bus streams** |
| 1,538 / 1,977 test pairs | Transformer + ML, NPU, Burst | 19 November 2026 | Real inference on one shared QIDK |

The output is a category: **Good · Satisfactory · Moderate · Poor · Very Poor · Severe**. This is image-based classification, not a direct measurement of pollutant concentration or a calibrated numerical AQI sensor.

## Contents

1. [Why this project](#why-this-project)
2. [The final app](#the-final-app)
3. [How one reading works](#how-one-reading-works)
4. [Results](#results)
5. [Our drive and the data behind it](#our-drive-and-the-data-behind-it)
6. [Dynamic sampling: f(v)](#dynamic-sampling-fv)
7. [Jump Guard and temperature control](#jump-guard-and-temperature-control)
8. [The fleet and its two stages of memory](#the-fleet-and-its-two-stages-of-memory)
9. [Run the final app](#run-the-final-app)
10. [Connect the laptop map](#connect-the-laptop-map)
11. [Try the demonstration](#try-the-demonstration)
12. [Code map and useful commands](#code-map-and-useful-commands)
13. [Troubleshooting](#troubleshooting)
14. [What is demonstrated and what comes next](#what-is-demonstrated-and-what-comes-next)
15. [Presentations, references, and team](#presentations-references-and-team)
16. [Earlier work and how to run it](#earlier-work-and-how-to-run-it)
17. [AI usage and our chats](#ai-usage-and-transparency)

## Why this project

Air-quality stations provide measurements at fixed locations. A journey across Hyderabad passes through different streets, junctions, and traffic conditions. We wanted to explore whether images from moving vehicles could help describe those changes along the route.

Getting a model to run was only the first part. For a vehicle, the answer also needs to remain usable over time. We had to decide when to take another reading, handle sudden changes, manage sustained NPU work, and combine observations without replacing the map every time a bus reported something different.

Our proposed deployment is a network of public vehicles that process their own camera feeds and send compact observations to a central server. The implementation here demonstrates that flow with recorded footage, actual on-device inference, and a live laptop website.

## The final app

The source is in **[`Code/Final AQI app`](<Code/Final AQI app>)**. It is the application used in our final demonstration.

### Start from the home screen

<p align="center">
  <img src="Demos/images/final_app_home.png" alt="The final app home screen captured from the connected QIDK, with the Server, Drive mode, and Model Testing controls" width="350">
</p>

The home screen follows the system itself:

| Tap | Opens |
|---|---|
| **Server** | The fleet and laptop connection |
| **Highlighted bus 4 / Drive mode** | Our recorded drive, evaluated on the device |
| **Model Testing** | Image inference, random test pairs, and the benchmark |
| **Three-dot menu** | Live camera entry |

The Hyderabad image at the top illustrates the city-wide deployment idea. It is not a measured map of the whole city.

### Three modes, one inference system

<table>
  <tr>
    <th>Model Testing</th>
    <th>Drive mode</th>
    <th>Fleet demo</th>
  </tr>
  <tr>
    <td width="33%"><img src="Demos/images/model_testing.jpg" alt="A completed 1,977-pair benchmark on the QIDK" width="270"></td>
    <td width="33%"><img src="Demos/images/drive_mode.jpg" alt="Front and rear drive video, the guarded category, and the Air Node comparison" width="270"></td>
    <td width="33%"><img src="Demos/images/fleet_demo.jpg" alt="The fleet page with its connection indicator and selectable bus nodes" width="270"></td>
  </tr>
  <tr>
    <td>Compare models and processors, test your own images, or evaluate the full test set.</td>
    <td>Replay our phone videos, infer at the chosen rate, and compare the shown category with the recorded reference.</td>
    <td>Evaluate 15 streams on the shared NPU, inspect any bus, and watch the map build on the laptop.</td>
  </tr>
</table>

The screenshots show individual runs. Temperatures, rates, confidence, and live scores change during execution.

## How one reading works

```mermaid
flowchart LR
    A[Front and rear frames] --> C[CPU: prepare four image views]
    B[Weather and time inputs] --> D[NPU: AQIFormer]
    C --> D
    D --> E[CPU: 58 features and 1,800 trees]
    E --> F[Blend class probabilities]
    F --> G[Jump Guard]
    G --> H[Reading shown]
    F --> I[Observation for area memory]
    G --> J[Bus status for the server]
```

### Images, weather, and the Transformer

![AQIFormer architecture: image branches, weather fusion, Transformer, and category outputs](Demos/images/architecture.png)

The final model uses front and rear images resized to **224 × 224**, plus temperature, humidity, season, and day/night. The visual branches extract features, and the Transformer combines the available information.

### Four views of the same scene

We use **test-time augmentation**, or TTA: evaluate several versions of the same image pair and combine the results. Our study considered 13 additional transforms and 1,093 combinations. The chosen set is:

| View | What changes |
|---|---|
| Original | The unmodified scene |
| Middle band | Keep 15%–75% of image height to focus on the road and distance |
| CLAHE | Adjust local brightness contrast |
| Light blur | Apply a 5 × 5 Gaussian blur to reduce sensitivity to fine noise |

This is four model evaluations per image-pair sample, not four different camera feeds.

### The CPU tree classifier

The network outputs become **58 features**: class probabilities and logits, season and time outputs, confidence descriptors, weather/physical features, 16 PCA components of the scene token, and 12 haze-related image features.

The CPU evaluates **1,800 XGBoost trees** and blends their probabilities with the network:

```text
final probabilities = 0.4 × network probabilities + 0.6 × tree probabilities
predicted category  = category with the highest final probability
```

Those weights describe the final dual-view Transformer + ML configuration. The single-view path has its own blend settings.

### Keeping the NPU fed

```text
CPU image loaders → prepared-input queue → NPU worker → CPU trees and blend → scorer
      4–6 threads          8 slots                              → application
```

The CPU prepares the next sample while the NPU processes the current one. The benchmark starts with four loaders and can add up to two more if the input queue keeps emptying. Android schedules the threads across the CPU cores; each loader is not permanently assigned to a named core.

## Results

### From the first NPU run to the final model

![Measured accuracy progression on the QIDK test set](Demos/images/accuracy_steps.png)

| Experiment stage | Test accuracy |
|---|---:|
| First INT8 NPU deployment | 64.4% |
| Correct NHWC input layout | 69.7% |
| Tree meta-classifier | 71.4% |
| Four-view TTA | 73.5% |
| Weather-tree configuration | 75.5% |
| Final haze-feature configuration | **77.8%** |

Our offline model milestone was **73.0%**. The final deployed system includes additional changes, so its higher result should not be read as a benefit of quantisation alone.

<details>
<summary>Final per-category results</summary>

| Category | Correct / test samples | Recall |
|---|---:|---:|
| Good | 31 / 52 | 59.6% |
| Satisfactory | 922 / 960 | 96.0% |
| Moderate | 409 / 562 | 72.8% |
| Poor | 48 / 166 | 28.9% |
| Very Poor | 92 / 169 | 54.4% |
| Severe | 36 / 68 | 52.9% |
| **Overall** | **1,538 / 1,977** | **77.8% accuracy** |

The test set is imbalanced. Satisfactory is common and performs well; Poor remains the weakest category. Overall accuracy alone does not describe every category equally well.

</details>

### Runtime

| Measurement | Result | What was measured |
|---|---:|---|
| CPU / GPU / NPU timing comparison | About 110 / 50 / 7 ms | AQIFormer model-call comparison |
| Final Transformer + ML benchmark | About **43 samples/s** | Completed four-view pipeline with trees, NPU Burst |
| CPU loader experiment | 41.0 → 52.6 samples/s | About **28% more throughput** in that experiment |
| NPU waiting in the loader experiment | 13.1 → 7.4 ms/sample | Less time waiting for prepared input |

These are different experiments. A network call, a four-view sample, and an end-to-end threaded benchmark have different timing boundaries. The benchmark speed is also different from the live reading rate requested by f(v).

## Our drive and the data behind it

### Training and test data

![A front/rear traffic-image pair from the TRAQID dataset](Demos/images/traqid_front_rear.jpg)

We used **TRAQID**, a Hyderabad traffic-image dataset with sensor and weather metadata. The original collection contains **26,678 image pairs**. Later experiments used a cleaned collection of **13,156 pairs**, with a stratified **70 / 15 / 15** train/validation/test split.

The deployed benchmark reads the checked-in [1,977-pair test manifest](<Code/Final AQI app/app/src/main/assets/test_split.csv>). The photos themselves must be installed separately. Stratification preserves class proportions; it does not remove the dependence between nearby frames from the same drive.

### Our 19 November 2026 collection

**[Download the drive-data ZIP](Resources/19Nov2026_Drive_Data.zip)** for GPS tracks, Air Node logs, timestamp tables, saved model scans, and processing scripts. Its README includes both video links; the large video files are hosted separately:

- [Front phone video — shared folder](https://iiithydstudents-my.sharepoint.com/:f:/g/personal/pranay_mehtta_students_iiit_ac_in/IgCnREdmOrJ-R7SvNqukx4FvAeEiJOhRdjGMky6S02CJlIk?e=XXq2vL)
- [Rear phone video](https://iiithydstudents-my.sharepoint.com/:v:/g/personal/garvit_agrawal_students_iiit_ac_in/IQBjC-ywuWuNRo6cQV4RpFlJAUPORsquOmJvlh18bCcnpMM?e=Q066AM)

These are the original recordings. They need timestamp-aligned preparation before use as the app's processed playback files.

![Route of our collected drive, coloured by measured category](Demos/images/first_drive_route.jpg)

We recorded approximately **11 km over an hour**, through dusk and night, using front/rear video, GPS, and an Air Node reference. The current replay uses the phone recordings, aligned with the same day's GPS and reference data.

| Input | Role |
|---|---|
| Front and rear phone videos | Frames evaluated by the model during replay |
| GPS | Position and speed aligned to the video clock |
| Air Node | Recorded weather and the reference category used for evaluation |
| `plan.csv` | One row per second connecting video time, location, weather, and reference |
| Model scan | Saved predictions at sampled positions for drive analysis |

Video second zero corresponds to **17:43:29 local time**. The current Drive demo plays a **three-minute window starting at 18:23:29**. The checked-in five-second scan matches **32 of 36 sampled positions, or 88.9%**, in that selected window. This is a selected-window scan result, not the accuracy of the whole journey or a guaranteed score for every replay.

The full tables are in [`tools/drive_data`](<Code/Final AQI app/tools/drive_data>). Fleet streams replay shorter segments described by their fleet package. They are not independent recordings from 15 physical buses.

## Dynamic sampling: f(v)

The vehicle does not need to infer at maximum benchmark speed throughout a ride. The app adjusts its requested rate using speed, uncertainty, map history, and thermal margin:

```text
target rate = floor + (ceiling − floor) × headroom × need
```

| Term | Plain meaning |
|---|---|
| **Floor** | The baseline sampling rate: `0.06 × local_scale + speed_kmh / 335` |
| **Ceiling** | Estimated capacity from camera FPS and measured reading time |
| **Headroom** | How much thermal/power margin is available, from 0 to 1 |
| **Need** | How useful another reading looks, from 0 to 1 |

The floor is inspired by the drive's observed time and distance scales. It is an empirical baseline, not a guarantee that every real change will be captured. The controller can also express its current rate as `f(v) = m × v + c`; the coefficients change with its state.

The rate is chosen once per second, then held for that second. The app schedules **whole readings by rounding up**:

| Calculated rate | Requested readings that second |
|---:|---:|
| 0.6 readings/s | 1 |
| 1.2 readings/s | 2 |
| 2.8 readings/s | 3 |

The scheduled readings are spread across the second. Achieved rates still depend on processing time and the shared fleet workload.

<details>
<summary>Headroom and need, with the actual calculation</summary>

Headroom takes the smallest CPU, NPU, and available power margin. For the NPU, the controller projects the positive smoothed temperature trend 30 seconds ahead:

```text
predicted NPU temperature = NPU temperature + positive temperature slope × 30 seconds
NPU margin               = clamp((NPU limit − predicted NPU temperature) / 20)
CPU margin               = clamp((95 − CPU temperature) / 20)
headroom                 = min(NPU margin, CPU margin, power margin)
```

`clamp` limits a value to 0–1. The current Drive/Fleet callers use the controller's external-power defaults for charging and battery.

Need is the strongest available reason to sample: model uncertainty, area uncertainty, or a scene-change signal. Area need considers the current location and recorded route position 10 seconds ahead; it does not read future reference labels. The current Drive/Fleet callers do not supply the scene-change input, so that term remains at its default.

The controller smooths changes, rising faster than it falls. It keeps the estimated ceiling at least as high as the floor, so requested work is not a guarantee of achievable throughput.

</details>

## Jump Guard and temperature control

### Memory for the reading shown

The Jump Guard accepts normal category changes and asks for more evidence before a large jump.

| New prediction | Action |
|---|---|
| First reading, same category, or one-category step | Show it |
| Jump of two or more categories | Keep the previous shown answer and remember the candidate |
| Next prediction is within one category of that candidate | Accept the new answer |
| At least two minutes, or 300 m travelled, since the previous reading | Treat the old answer as stale and accept the new prediction |

```text
Model:  Satisfactory → Satisfactory → Very Poor    → Satisfactory
Shown:  Satisfactory → Satisfactory → Satisfactory → Satisfactory
```

Each bus owns its own guard state. The guard reduces unsupported changes; it cannot fix a model that is consistently wrong.

### Temperature-aware NPU profiles

Model Testing offers **Adaptive**, **Full load**, and **Power saver**. Adaptive uses Burst until the configured NPU threshold is reached, then uses Power saver. It returns to Burst below **95% of the threshold**, rather than toggling continuously at one temperature.

Fleet mode sets its initial threshold approximately **10% above the NPU temperature at startup**, subject to the minimum. All bus streams share the same physical NPU and thermal state.

A threshold is a profile-switch point. It does not instantly cool the device or impose a hard hardware temperature cap. Sampling controls how much work is requested; power profiles control how the NPU performs it.

## The fleet and its two stages of memory

### A bus is a separate stream

The 15 streams are genuinely evaluated on the QIDK. Each has its own video/route offset, predicted category, Jump Guard, and sampling state. Selecting another bus changes the content on the same page. The map stays on the laptop.

### What crosses the network

FleetLink uploads roughly once per second, separately from the sampling rate. A message contains bus identity, GPS, speed, the shown category, confidence, rate/profile information, and observations collected since the previous upload. It sends **observations and telemetry, not video frames**.

Each observation has an `age_s` field. The server reconstructs its acquisition time from arrival time minus that age, capped at 120 seconds in the current handler. The bus's guarded answer is sent separately so the website can display the same category for that bus.

### Vehicle memory → area memory

```mermaid
flowchart TB
    A[Bus 1: model and Jump Guard] --> D[Server: memory for one 100 m block]
    B[Bus 2: model and Jump Guard] --> D
    C[Bus 3: model and Jump Guard] --> D
    D --> E[Block category and uncertainty]
    D --> F[Reading history in SQLite]
```

The **first memory** belongs to the vehicle and stabilises its displayed category. The **second memory** belongs to the location and combines observations over time. It is not a simple majority vote.

| Example | What the server does |
|---|---|
| Three buses report compatible Moderate observations | Update the estimate and generally reduce uncertainty |
| Two report Moderate and one reports Poor | Weight the observations using uncertainty and existing history |
| An established block gets a large unexpected change | Hold it if it exceeds the surprise threshold |
| A compatible surprise follows in the confirmation window | Treat the change as supported |
| A normal observation follows an isolated surprise | Drop the pending surprise |
| No bus returns | Grow uncertainty as the old estimate becomes less useful |

The filter uses a **3σ surprise gate after the first three direct readings**, a **600-second confirmation window**, and a nearby confirmation path within **250 m**. A confirming observation can come from the same bus. Neighbouring blocks receive weaker information up to **300 m** away. Its initial staleness time scale is **335 seconds**, with a separate assumed long-term forgetting behaviour over roughly 12 hours.

Internally the filter converts class probabilities into a numerical proxy with uncertainty. This is not a measured numerical AQI. The current map uses the probabilities before Jump Guard, while the bus list uses the guarded category. A bus label and a block's combined category can therefore differ without being the same display bug.

### The laptop website

![The final laptop map, bus list, and speed/confidence charts](Demos/images/city_map_website.jpg)

The website shows labelled bus pins, trails, visited road blocks, and a per-bus category list. The lower charts compare speed and confidence. Click a block for its category-versus-time history and contributing bus readings; use the fit control to return to the ride area.

Model confidence is a prediction score, not a measured probability of correctness. Map confidence comes from the filter's uncertainty and is a different quantity.

## Run the final app

The detailed app guide is [`Code/Final AQI app/setup.md`](<Code/Final AQI app/setup.md>). The full sequence is below.

### 1. Requirements

| Component | Project configuration |
|---|---|
| Board | Qualcomm QIDK, SM8650 / Snapdragon 8 Gen 3, Hexagon HTP v75 |
| Android SDK | SDK 34 |
| Native tools | NDK 26.1.10909125 and CMake 3.22 |
| Java | JDK 17 |
| Qualcomm SDK | QAIRT / QNN 2.47.0.260601 |
| Laptop tools | Git, `adb`, `curl`, `wget`, `unzip`, `patch` |
| Map server | Python 3.10+; no third-party Python dependencies |

Commands below assume Linux. Normal app changes can be built directly once these dependencies are installed; Docker Desktop is not needed for those builds.

### 2. Get the source

```bash
git clone https://github.com/ESW-M26/esw-m26-8_primeteam.git
cd "esw-m26-8_primeteam/Code/Final AQI app"
```

### 3. Download the AQI models

**[Download the AQI models from Google Drive — Trained Models](https://drive.google.com/drive/folders/1Tde61SaITnDiSVzcqi9VKrKyjehBsaCA?usp=sharing)**

The shared folder is separate from the TRAQID dataset link. The combined model archive is named **`AQI_app_models.zip`**. Compiled models are too large to keep in this source repository.

Prepare the Android/OpenCV/QNN dependencies using your local Qualcomm SDK:

```bash
export QNN_SDK_ROOT=/path/to/qairt/2.47.0.260601
./get_dependencies.sh --dependencies-only
```

Then extract the downloaded archive from the app directory:

```bash
unzip -o "/path/to/AQI_app_models.zip" -d app/src/main/
```

The archive should add `assets/qnn_*.bin` and model libraries under `jniLibs/arm64-v8a/`. Use the model and post-processing files matching the final application. In particular, the final runtime also needs **`trees_weather.bin`**; an older model archive without it is not a complete final-demo package. Obtain the current asset package from the team if it is missing.

The helper also supports the split packages `aqi_models_jnilibs.zip` and `aqi_models_assets.zip` in `downloads/`, using `./get_dependencies.sh` without the flag. Its automatic download expects the `final-app` GitHub release; if that release is unavailable, use supplied local packages. The Drive link above is the documented model-download location, not a promise that every later demo video or asset is in that folder.

### 4. Build and install

```bash
./gradlew :app:assembleDebug
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Unlock the QIDK and accept USB debugging. If more than one device is connected, set `ANDROID_SERIAL` to the intended device serial before using the scripts.

If the Android SDK is not found, create `local.properties` in the app directory with your own SDK location:

```properties
sdk.dir=/path/to/Android/Sdk
```

Set `JAVA_HOME` to a compatible JDK if necessary. You can also open **`Code/Final AQI app`** in Android Studio and build/run it there.

### 5. Install benchmark images

The test CSV is in the APK, but the paired PNGs are not. Obtain the prepared TRAQID image folders with names matching the manifest. After opening the installed debug app once, run this from the dataset directory containing `New_front` and `New_rear`:

```bash
cd "/path/to/prepared/TRAQID"
adb shell run-as com.qcom.aistack_objdetect mkdir -p files
tar -cf - New_front New_rear | adb shell run-as com.qcom.aistack_objdetect tar -xf - -C files
```

The benchmark expects `Image` IDs from `test_split.csv` as `.png` filenames. These files belong in private app storage; they are separate from the drive videos in external storage. `run-as` requires the debug build.

### 6. Install Drive and Fleet data

From **`Code/Final AQI app`**, place the matching video/fleet files in `tools/downloads/`:

| File | Used for |
|---|---|
| `drive_front.mp4` | Timestamp-aligned front phone video |
| `drive_rear.mp4` | Timestamp-aligned rear phone video |
| `qidk_fleet_demo.zip` | Fleet metadata and bus segment packages |

Then run:

```bash
./tools/push_data_to_qidk.sh
```

The script uses local files first and otherwise tries the `final-app` release. If the download is unavailable, the matching files must be supplied separately. Arbitrary videos will not match the checked-in GPS and reference timeline.

The installer puts the drive under `recorded/evening/` and the fleet under `demo/` inside:

```text
/sdcard/Android/data/com.qcom.aistack_objdetect/files/
```

## Connect the laptop map

From the repository root, use a terminal that stays open:

```bash
cd "Code/City AQI Server"
python3 server.py
```

Open **http://localhost:8765** in the laptop browser. The server uses Python's standard library and SQLite; no `pip`, `uv`, Node.js, or database service is required.

| Connection | Steps |
|---|---|
| USB | In another terminal, run `adb reverse tcp:8765 tcp:8765` |
| Wi-Fi | Put laptop and QIDK on the same network; the app discovers the server's broadcast |

Wi-Fi discovery uses UDP **8766** and HTTP uses TCP **8765**. Isolated campus/hotspot clients may not see each other; USB is useful in that case. Repeat `adb reverse` after unplugging and reconnecting the board.

Optional server arguments:

```bash
python3 server.py --port 8765 --db readings.sqlite --no-browser
```

Opening Fleet mode starts a fresh demo and clears the prior demo data. Ordinary server restarts reload stored readings. Use a separate `--db` file for a run you want to preserve, and stop the server with `Ctrl+C` when finished.

Map tiles come from OpenStreetMap and require internet access. The service is designed for a local demonstration and does not include authentication.

## Try the demonstration

### Model Testing

1. Tap **Model Testing** on the home screen.
2. Select **Transformer + ML** at the top.
3. Choose **Benchmark → NPU → Full load**, then start the run.
4. Inspect the completed accuracy, category breakdown, throughput, and temperature information.

The recorded final benchmark took about 46 seconds. Power profile, temperature, and background work affect runtime. The benchmark's readings-per-second graph is drawn when the run finishes.

For one prediction, choose **Run model**, add the required photo(s), and enter the weather. **Random image** selects a pair from the installed test data.

| Model Testing choice | Purpose |
|---|---|
| Transformer + ML | Final dual-view model with tree post-processing |
| Single view (Transformer+ML) | Front, Rear, or Both through the single-view path |
| Transformer | Transformer comparison |
| ResNet-50 | CNN comparison |
| MobileNetV3 | Lightweight CNN comparison |

The selector contains five entries; Single view is one of those five. Drive and Fleet use the final Transformer + ML configuration by default.

### Drive mode

Tap **bus 4 / Drive mode**. The front/rear videos play while the QIDK evaluates frames, calculates the rate, and applies Jump Guard. The shown category is compared with the timestamp-aligned Air Node reference.

A real deployed bus would not have a live accuracy score unless an independent reference sensor were also present. The reference in this mode belongs to our recorded evaluation.

### Fleet demo

Start the laptop server, establish USB/Wi-Fi connectivity, then tap **Server** on the home screen. Select a bus to inspect it, and watch the matching bus label and its visited blocks on the laptop. Click a block to inspect contributions over time.

<details>
<summary>Additional demo images and earlier layouts</summary>

The final screenshots above are the main guide. The images below preserve earlier layouts and experiments; controls and metrics may differ from the current build.

![Earlier home-screen capture](Demos/images/app_home.jpg)

![Earlier application screens and performance graphs](Demos/images/app_screens.jpg)

![Earlier map-memory and fleet demonstration](Demos/images/city_map_demo.jpg)

</details>

## Code map and useful commands

```text
Code/
├── Final AQI app/                Final Android application
│   ├── setup.md                  Step-by-step setup
│   ├── get_dependencies.sh       OpenCV, QNN files, model-package setup
│   ├── app/src/main/java/        Screens, scheduling, memory, inference control
│   ├── app/src/main/cpp/         JNI and QNN native integration
│   ├── app/src/main/assets/      Test manifest and post-processing assets
│   ├── patches/                  Native tensor-handling patch
│   └── tools/                    Drive tables and data installer
└── City AQI Server/
    ├── server.py                 HTTP, SQLite, fleet ingestion, discovery
    ├── cellmap.py                Per-block memory and uncertainty
    ├── drive_tool.py             Recorded-drive analysis
    └── web/                      Website HTML, CSS, and JavaScript
```

| To change | Start with |
|---|---|
| Home | `AppHomeActivity.java` |
| Model Testing | `BenchmarkActivity.java`, `BenchmarkPipeline.java` |
| Drive replay | `OurDriveActivity.java`, `DriveTimelineView.java` |
| Sampling | `DynamicRate.java`, `DriveBatchPlan.java` |
| Per-bus memory | `AqiSmoother.java` |
| Fleet inference and page | `LiveFleet.java`, `DemoActivity.java` |
| Server connection | `FleetLink.java` |
| Model/TTA/tree processing | `QNNHelper.java`, `TestTimeAugmentation.java`, `AqiPostProcessor.java` |
| Map filtering | `cellmap.py` |
| Website | `web/index.html`, `web/app.js`, `web/style.css` |

Java files are under `app/src/main/java/com/qcom/aistack_objdetect/` in the final app. After an app change, rebuild and install the APK. Restart the server for Python changes; refresh the browser for website changes.

<details>
<summary>Device commands, logs, and server endpoints</summary>

Start the final benchmark from the laptop:

```bash
adb shell am start -n com.qcom.aistack_objdetect/.BenchmarkActivity --ez autostart true --ei model 0 --ei processor 0 --ei power 1
```

Copy completed benchmark logs:

```bash
adb pull /sdcard/Android/data/com.qcom.aistack_objdetect/files/bench_logs/ ./bench_logs/
```

The run summary is `benchmark_runs.csv`. A whole-drive scan can be started separately; it evaluates sampled positions and can take time:

```bash
adb shell am start -n com.qcom.aistack_objdetect/.OurDriveActivity --ez scan true
```

| Endpoint | Purpose |
|---|---|
| `GET /api/stats` | Health/statistics |
| `GET /api/live` | Website state |
| `GET /api/map`, `/api/cell`, `/api/buses`, `/api/params` | Map, block, bus, and parameter data |
| `POST /api/fleet` | Fleet messages |
| `POST /api/readings` | Direct observations |
| `POST /api/demo/start`, `/api/demo/stop` | Demo lifecycle |
| `POST /api/reset` | Clear the map |

Query details are defined in [server.py](<Code/City AQI Server/server.py>).

</details>

## Troubleshooting

| Problem | What to check |
|---|---|
| `adb` shows `unauthorized` | Unlock the QIDK and accept USB debugging |
| Several devices are attached | Set `ANDROID_SERIAL` or use `adb -s SERIAL` |
| SDK / Java error | Check `local.properties`, `JAVA_HOME`, SDK 34, and the NDK version |
| Model file not found | Extract the correct model package; check both model libraries and parameter assets |
| Missing `trees_weather.bin` | The older combined archive is incomplete for the final runtime; obtain matching final assets |
| Automatic model download fails | Use the Google Drive model link and local package route above |
| Benchmark cannot find a photo | Install the PNGs matching `test_split.csv` in private app storage |
| Drive or Fleet is empty | Install the matching phone-video/fleet package and plan files |
| Website waits for the QIDK | Open Fleet mode; check discovery or repeat `adb reverse` |
| Server address is already in use | Stop the older server before starting another on port 8765 |
| Background map is missing | Check access to OpenStreetMap tiles |
| NPU is hotter than the selected threshold | The threshold changes profile, not temperature instantly; allow cooling time |
| Bus category differs from block colour | The bus shows its guarded answer; the block combines area history |
| Server stops when the terminal closes | Keep that terminal running for the demonstration |

## What is demonstrated and what comes next

We have a working local inference application, a recorded-drive evaluation flow, 15 replay streams sharing the QIDK, and a laptop map that receives their observations. We have not deployed this system on all buses in Hyderabad.

The model remains sensitive to camera and lighting changes. The test set is imbalanced; the selected Drive window is easier than an unrestricted field evaluation; agreeing buses may still share correlated model errors. Confidence scores are not independently calibrated guarantees.

The next deployment step is to put the software on physical public vehicles, validate independent routes and camera setups, and measure actual coverage and accuracy across the city. The current map demonstrates the data flow and memory rules for that deployment idea.

## Presentations, references, and team

- [Final evaluation PDF](Presentation/PrimeTeam_End_Evaluation_Final.pdf)
- [PowerPoint presentation](Presentation/PrimeTeam_End_Evaluation_Final.pptx)
- [Demo gallery](Demos/README.md)
- [Dataset links](Resources/dataset_links.txt)
- [Research papers and software credits](Resources/README.md)

The implementation uses Qualcomm QAIRT/QNN and sample sources, PyTorch, torchvision, ONNX, XGBoost, OpenCV, AndroidUSBCamera, and OpenStreetMap. Their licences and access terms apply to the corresponding code, data, and assets.

| | |
|---|---|
| Team | **8 · PrimeTeam** |
| Members | Parv Jain · Sanath Hegde · Garvit Agrawal · Pranay Mehtta |
| Course | Embedded Systems Workshop, IIIT Hyderabad |
| Faculty guide | Prof. Sachin Chaudhari |
| Teaching assistant | Ansh Shah |

---

## Earlier work and how to run it

The final app is the recommended starting point. These folders preserve the experiments that led to it, including the initial deployment exercise and earlier CNN/Transformer training.

### Earlier-project contents

| Project | Folder | Run guide |
|---|---|---|
| First dual-view CNN | [`CNN model training`](<Code/CNN model training>) | [CNN baseline](#cnn-baseline) |
| ResNet-50 | [`CNN_ResNet50`](Code/CNN_ResNet50) | [ResNet and MobileNet](#resnet-and-mobilenet) |
| MobileNetV3 | [`CNN_MobileNetV3`](Code/CNN_MobileNetV3) | [ResNet and MobileNet](#resnet-and-mobilenet) |
| Earlier AQIFormer | [`Transformer_Model`](Code/Transformer_Model) | [Earlier Transformer](#earlier-transformer) |
| Cleaned-data training | [`New Dataset Model Training`](<Code/New Dataset Model Training>) | [Cleaned-data experiments](#cleaned-data-experiments) |
| Dog Breed Finder | [`Dog Breed Finder app`](<Code/Dog Breed Finder app>) | [First QIDK deployment](#first-qidk-deployment) |
| Earlier evaluation decks | [`Presentation`](Presentation/README.md) | `SlideDeck.pptx` and `DemoforEval.pdf` |

### Training prerequisites

Use a separate Python environment for training. These dependencies are not needed by the laptop map server:

```bash
python3 -m venv .venv-training
source .venv-training/bin/activate
pip install torch torchvision pandas numpy scikit-learn matplotlib pillow tqdm opencv-python
```

Choose a PyTorch build matching your training machine if you need CUDA. Optional interpretation scripts also use the `grad-cam` package.

Get the dataset from [the TRAQID references](Resources/dataset_links.txt). Read the selected folder's `dataset.py` before arranging files: the experiments use different schemas and image-folder names. Change hard-coded metadata/image paths in the training script to your local files.

Commands below each start from the repository root, after activating the training environment.

### CNN baseline

```bash
cd "Code/CNN model training"
python3 train.py
```

This folder also contains `prepare_data.py`, `evaluate.py`, `verify_model.py`, and `test_inference.py`. Inspect their dataset and checkpoint paths before running them against your own files.

### ResNet and MobileNet

Run either experiment from its own folder:

```bash
cd Code/CNN_ResNet50
python3 train.py
```

```bash
cd Code/CNN_MobileNetV3
python3 train.py
```

Each folder contains its model, dataset loader, training, and interpretation code. `MOBILENET.ipynb` preserves the notebook experiment.

### Earlier Transformer

```bash
cd Code/Transformer_Model
python3 train.py
```

Update the `CSV_PATH` near the end of `train.py`; the original configuration uses a Colab Drive path. Image paths in its prepared metadata must resolve in your environment.

### Cleaned-data experiments

Choose one folder and update its `CSV_FILE` and `IMG_DIR` before training:

```bash
cd "Code/New Dataset Model Training/Transformer_Model"
python3 train.py
```

```bash
cd "Code/New Dataset Model Training/RESNET50_NEW"
python3 train.py
```

```bash
cd "Code/New Dataset Model Training/MobileNet"
python3 train.py
```

The saved training checkpoint is not directly installable in the Android app. Deployment requires compatible ONNX export, QNN conversion/calibration, target model libraries/parameters, and matching post-processing assets. Training scripts here do not form a single command that recreates every final deployment file.

### First QIDK deployment

The Dog Breed Finder app was our warm-up for model conversion and Android deployment. Its own guide covers the earlier SNPE/DLC flow and Docker-based tool environment:

**[QIDK setup and baseline deployment guide](<Code/Dog Breed Finder app/Part1_AI_Model_Generation/QIDK_Setup_and_Baseline_Deployment.md>)**

The Android project is in [`Part2_Android_Deployment/image-classifiers`](<Code/Dog Breed Finder app/Part2_Android_Deployment/image-classifiers>). Follow that project's dependencies rather than substituting the final AQI app's QNN files.

## AI usage and transparency

**Our AI chats:** [Shared Gemini conversation](https://share.gemini.google/AGJGYElBN3WS) · [Download the Gemini chat PDF](Resources/gemini-AI-chat.pdf).

We used AI assistants (LLM-based chat and coding tools) during this project. This is where and how:

| Where | How we used it |
|---|---|
| **Idea generation** | Brainstorming ways to improve accuracy (test-time augmentation, tree meta-classifier, haze features), the memory idea, and scaling the system to a city map with buses. |
| **Research** | Exploring the research already done in this field (image-based air quality estimation, traffic and pollution studies), and understanding QNN / Hexagon NPU documentation and errors. |
| **Code creation** | Writing a large part of the Java code for the Android AQI app (pages, drive mode, benchmark pipeline, sensor link, maps and graphs), plus helper Python scripts for the server and data tools. |
| **Learning** | Learning ML concepts we had not used before: transformers and attention, quantisation (INT8 vs FP16), gradient-boosted trees, Kalman filters, the Nyquist sampling idea, and how to evaluate models fairly. |
