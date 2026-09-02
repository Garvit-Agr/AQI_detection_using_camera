# MASTER AI CONTEXT: AQI Estimation on QIDK Project

## 1. Project Overview
**Title:** Project 12: Evaluation of AQI Estimation Algorithms
**Goal:** Implement and compare CNN-based (ResNet-18/MobileNet) and Vision Transformer-based AQI (Air Quality Index) Estimation Frameworks running entirely offline on edge hardware (Qualcomm Innovators Development Kit - QIDK).
**Team:** 4 Members (Parv Jain is Member 2: CNN Model Developer).

## 2. What We Actually Built (The Implementation)
We took a standard ML model and transformed it into a fully standalone, edge-computing Android application deployed natively on a QIDK board. The project is structured into 5 parts:

### Part 1: Setup & Model Conversion
- **Environment:** Used Qualcomm's official Docker container (`qairt_docker`) which has all SDK tools.
- **Pipeline:** PyTorch Model -> exported to ONNX (`generate_baseline_model.py`) -> compiled to Qualcomm DLC (Deep Learning Container) using `snpe-onnx-to-dlc`.
- **Quantization:** We experimented with INT8 quantization using `snpe-dlc-quant` for the NPU, but found accuracy drops, so we maintained FP32 targeting the Snapdragon CPU for maximum reliability.

### Part 2: On-Device Command-Line Inference
- Verified model execution on QIDK via ADB before building the app.
- **Script (`test_real_image_on_qidk.py`):** Downloads a test image -> Preprocesses it (resizes to 224x224, normalizes, converts to raw tensor) -> Pushes to board via ADB -> Runs `snpe-net-run` on the CPU -> Pulls raw output -> Decodes 1000-class output using Softmax to get percentages.

### Part 3: Android App Development
- Migrated a legacy Qualcomm SDK sample app into a modern, consumer-grade "One-Page" application.
- **Upgrades:** Upgraded Android Gradle Plugin from 4.2.2 to 7.4.2.
- **Offline Functionality:** Bundled the `.dlc` model and ImageNet labels inside the APK (`res/raw`) to ensure 100% offline functionality.
- **UI Overhaul:** Gutted the engineering dashboard (dropdowns, metrics) and replaced it with a single "TAKE PHOTO FROM GALLERY" button. Added a 500ms silent background model load on startup.
- **Squashed 4 Critical Bugs:**
  1. **4K Image Crash (Segfault):** SNPE requires exact tensor dimensions. Feeding high-res gallery photos crashed the C++ backend. Fix: Implemented dynamic resizing (`Bitmap.createScaledBitmap` to 224x224).
  2. **Android Lifecycle Memory Leak:** Opening the Gallery triggered `onStop()`, which originally called `mNeuralNetwork.release()`, destroying the model. Fix: Removed model destruction from `onStop` so AI persists in background memory.
  3. **Auto-Reload UI Wipe:** Returning from the gallery triggered `onStart()`, re-running the auto-boot and wiping the screen. Fix: Added a boolean flag (`mHasAutoLoaded`) to ensure the AI only initializes once on cold-start.
  4. **Hidden Spinner Crash (Null Target):** Hiding UI dropdowns caused the app to pass a `NULL` hardware target. Fix: Hardcoded `mRuntime = NeuralNetwork.Runtime.CPU` deep inside `ModelOverviewFragmentController.java`.

### Part 4: Visualization Dashboard
- Built a premium HTML/CSS glassmorphism dashboard (`index.html`) generated dynamically by the inference script.
- Shows input image, execution hardware, total pipeline latency, and top-5 predictions with animated confidence bars (using Softmax).
- Displayed natively on the QIDK board's screen using `adb reverse` port tunneling.

### Part 5: Documentation
- Comprehensive Markdown reports, timelines, and auto-generated PPTX files.

## 3. Hardware & Platform Details (Qualcomm Context)
- **QIDK (Qualcomm Innovators Development Kit):** A hardware board powered by Snapdragon SoC (e.g., Snapdragon 8 Gen 2/3).
- **Heterogeneous Compute:** The Snapdragon chip has CPU (Oryon/Kryo), GPU (Adreno), and NPU (Hexagon DSP).
- **Hexagon NPU:** Purpose-built AI accelerator. It breaks models into micro-tiles to fit in tightly coupled memory (VTCM). Runs INT8 math 5-10x faster and with much less power than CPU.
- **Qualcomm AI Hub:** Cloud platform used for profiling model variants (latency, memory footprint) on simulated hardware before physical deployment. Also hosts 300+ pre-optimized models.
- **QAIRT / SNPE:** The Snapdragon Neural Processing Engine SDK used to convert and run models.

## 4. How to Use This Context
If the user asks you to:
- **Make a PPTX:** Use the facts about the 4 squashed Android bugs, the PyTorch->ONNX->DLC pipeline, and the QIDK hardware advantages (NPU vs CPU).
- **Write a Report:** Emphasize edge AI constraints (latency vs accuracy trade-offs, quantization impacts) and how the team overcame memory lifecycle issues on Android.
- **Generate Code:** Base any Android solutions on `ModelOverviewFragmentController.java` and PyTorch solutions on `timm` or `torchvision` exports to ONNX.

This document contains 100% of the project's historical context and implementation details.
