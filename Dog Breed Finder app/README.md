# QIDK Edge AI Deployment Project

An end-to-end pipeline for deploying a deep learning vision model (ResNet-18 / Inception V3) onto the **Qualcomm Innovation Development Kit (QIDK)**, running entirely on-device with zero cloud dependencies.

---

## Project Structure

```
AQI Project/
├── README.md
├── Part1_Setup_and_Model_Conversion/    # Environment + ONNX → DLC pipeline
├── Part2_OnDevice_CLI_Inference/        # Running AI on the board via terminal
├── Part3_Android_App/                   # Standalone Android AI app
├── Part4_Visualization_Dashboard/       # Web-based results display
└── Part5_Documentation_and_Reports/     # All docs, reports, and references
```

---

## Part 1 — Environment Setup & Model Conversion

**What we did:**
We set up the entire development environment using Qualcomm's official Docker container (`qairt_docker`), which comes pre-installed with all the AI conversion tools. Then we took a standard PyTorch model and converted it into a format the QIDK board can understand.

**Key steps:**
1. Cloned the QIDK repo and launched the QAIRT Docker container.
2. Exported a pre-trained PyTorch model (MobileNetV2 / ResNet-18) to **ONNX** format.
3. Used `snpe-onnx-to-dlc` to compile the ONNX model into Qualcomm's proprietary **DLC** (Deep Learning Container) format.
4. Experimented with INT8 quantization for NPU — found accuracy drops, so kept **FP32** for reliability.

**Files:**
- `QIDK_Setup_and_Baseline_Deployment.md` — Step-by-step setup guide
- `generate_baseline_model.py` — Python script to export a PyTorch model to ONNX
- `model_float.dlc` — The final compiled FP32 model ready for the board

---

## Part 2 — On-Device Command-Line Inference

**What we did:**
Before building any Android app, we first verified that the AI model actually works on the QIDK board by running inference directly from the terminal using ADB (Android Debug Bridge).

**Key steps:**
1. Connected the QIDK board via USB and configured root access + SELinux permissions.
2. Pushed the DLC model and SNPE runtime libraries onto the board.
3. Preprocessed a real test image (normalized, resized to 224×224, converted to raw tensor format).
4. Ran `snpe-net-run` on the board's **Snapdragon CPU** and pulled back the raw output.
5. Decoded the 1,000-class output tensor using Softmax to get human-readable predictions.

**Files:**
- `test_real_image_on_qidk.py` — Full end-to-end script: preprocess → push → infer → pull → decode → serve dashboard
- `test.jpg` — The test image fed to the neural network
- `board_results/` — Raw inference outputs and SNPE diagnostic logs from the board

---

## Part 3 — Android App Development

**What we did:**
We took Qualcomm's outdated sample app and completely transformed it into a clean, one-page AI application that a normal person could use — no engineering knowledge required.

**Key steps:**
1. **Gradle Migration** — Upgraded Android Gradle Plugin from legacy 4.2.2 → 7.4.2 to compile on modern Android Studio.
2. **Offline Bundling** — Packed the `.dlc` model + ImageNet labels inside the APK itself so the app works 100% offline.
3. **UI Overhaul** — Stripped out the ugly engineering dashboard (dropdowns, latency meters, hardware toggles) and replaced it with a single "Pick Photo" button + result display.
4. **Gallery Integration** — Hooked into Android's native `Intent.ACTION_PICK` so users can test real photos from their gallery.
5. **Auto-Boot** — Made the AI load silently on app startup instead of requiring manual model selection.
6. **Bug Fixes** — Squashed 4 critical bugs:
   - *4K Image Crash:* Gallery photos crashed the C++ backend → added dynamic 224×224 resizing.
   - *Null Processor Crash:* Hidden UI dropdowns sent NULL to SNPE → hardcoded CPU runtime.
   - *Memory Leak:* Opening Gallery triggered `onStop()` which destroyed the neural network → removed aggressive cleanup.
   - *500ms Screen Wipe:* Auto-boot code kept re-running on resume → added a one-shot boolean flag.

**Files:**
- `image-classifiers/` — Complete Android Studio project (Java, XML layouts, Gradle configs, SNPE SDK integration)

---

## Part 4 — Visualization Dashboard

**What we did:**
Built a premium web-based dashboard to visually present the AI's predictions. This runs directly on the QIDK board's screen via ADB port tunneling.

**Key steps:**
1. The inference script (`test_real_image_on_qidk.py`) automatically generates a beautiful HTML page with animated confidence bars.
2. A local HTTP server is spun up, and `adb reverse` tunnels it to the board so the QIDK's browser can display it.
3. Shows the input image, execution hardware (CPU/GPU/NPU), latency, and Top-5 predictions with Softmax confidence percentages.

**Files:**
- `index.html` — The generated AI Vision dashboard (glassmorphism design, animated bars)
- `phone_display.html` — Simpler board display showing inference results

---

## Part 5 — Documentation & Reports

**What we did:**
Created comprehensive technical documentation covering every phase of the project — from hardware architecture to bug fixes.

**Files:**
- `project_context.md` — Master technical log of all 4 development phases
- `recap.md` — Quick summary of everything accomplished
- `QIDK_Deployment_Report.pdf` — Formal deployment report (generated programmatically)
- `generate_pdf.py` — Python script that generates the PDF report
- `ESW/` — Lab reference materials, QIDK overview docs, and project timeline

---

## Hardware Targets

The QIDK board's Snapdragon SoC supports 3 compute engines for AI:

| Chip | Precision | Flag | Best For |
|------|-----------|------|----------|
| **CPU** | FP32 | `--runtime_order cpu` | Maximum accuracy (currently used) |
| **GPU** | FP16 | `--use_gpu` | Parallel workloads |
| **NPU (Hexagon DSP)** | INT8 | `--use_dsp` | Fastest speed, lowest power |

Switching between them is a single flag change in the run command.
