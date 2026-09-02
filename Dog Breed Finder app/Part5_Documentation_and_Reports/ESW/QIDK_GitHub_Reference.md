# Qualcomm Innovators Development Kit (QIDK) — GitHub Repository Reference

**Source:** https://github.com/qualcomm/qidk  
**Documentation:** https://qualcomm.github.io/qidk  
**Prepared for:** ESW Project 12 — Evaluation of AQI Estimation Algorithms  
**Date:** August 2026  

---

## 1. What is QIDK?

The Qualcomm Innovators Development Kit (QIDK) is a hardware+software platform that provides sample applications to demonstrate the capability of **Hardware Accelerators for AI** and the **Software AI stack** on Snapdragon mobile platforms. It empowers developers to build, test, and scale applications ranging from on-device AI workloads to low-level system exploration.

### Key Highlights
- Rapid transition from idea to prototype across Snapdragon-powered devices
- Edge AI development with **CPU, GPU, and NPU** support
- Hardware Expansion Cards: Camera Card (rear-facing sensor), Sensor Card (pressure, hall, proximity, magnetometer, accelerometer, gyroscope), Display Card (FHD+ LCD), Audio & Controls
- On-device deployment of modern AI models including CNNs, Transformers, LLMs, and diffusion models
- Easy onboarding of pre-optimized models from Qualcomm AI Hub

### Supported Platforms (Verified)
| Platform | Status |
|----------|--------|
| Snapdragon 8 Gen 2 | ✅ Verified |
| Snapdragon 8 Gen 3 | ✅ Verified |
| Snapdragon 8 Elite | ✅ Verified |
| Snapdragon 8 Elite Gen 5 | ✅ Verified |

**Operating System:** Android only (Linux is the host for development)

---

## 2. Snapdragon SoC Architecture

The Snapdragon processor is a **heterogeneous SoC** where CPU, GPU, NPU, ISP, and connectivity are tightly coupled through high-bandwidth interconnects.

### 2.1 Qualcomm Oryon CPU
- **Role:** General-purpose processing & system control
- Handles: Android framework/apps, system scheduling/OS control, control logic for camera, AI, graphics pipelines

### 2.2 Qualcomm Adreno GPU
- **Role:** Graphics rendering & parallel compute
- Handles: UI rendering, mobile gaming (Vulkan, OpenGL ES), GPU compute workloads, hardware-accelerated ray tracing

### 2.3 Qualcomm Hexagon NPU ⭐ (Most Important for Project)
- **Role:** AI & Machine Learning acceleration
- Optimized for: Neural network inference, on-device generative AI, computer vision, speech processing, sensor-driven AI
- **Architecture:** Combines tensor, vector, and scalar accelerators in a fused architecture
- **Key Advantage:** Efficient execution of AI models with **lower power consumption** compared to CPU or GPU execution
- **Project Relevance:** This is where your CNN and ViT models will execute for maximum performance

### 2.4 Qualcomm Spectra ISP
- **Role:** Camera & Imaging Processing
- Handles: Demosaicing, noise reduction, auto exposure/white balance/focus, multi-frame HDR, night vision, AI-assisted image enhancement (via Hexagon)
- **Project Relevance:** Processes camera images before your AQI model receives them

### 2.5 Qualcomm Sensing Hub
- **Role:** Low-power always-on contextual awareness & sensor processing
- Handles: Always-on sensor algorithms, audio processing, Always-Sensing Camera (ASC) workloads

### 2.6 Connectivity Subsystem
- Cellular (5G modem), Wi-Fi, Bluetooth, Ultra-Wideband (UWB)

---

## 3. Qualcomm AI Software Ecosystem

The AI software stack has two primary ecosystems:

### 3.1 QAIRT (Qualcomm AI Runtime)
The on-device execution software (C++/Java APIs) that runs neural networks on Snapdragon. It abstracts CPU, GPU, and NPU hardware complexities. QAIRT provides **three deployment paths**:

#### SNPE (Snapdragon Neural Processing Engine)
- **Purpose:** Highly abstracted, user-friendly interface for DL workloads
- **When to use:** Fast integration of standard vision/audio classifiers
- **Format:** Uses unified `.dlc` format
- **Key Advantage:** Requires significantly less low-level tuning
- **Project Relevance:** ⭐⭐ **PRIMARY path** — Use SNPE for your CNN and ViT model deployment

#### QNN (Qualcomm Neural Network)
- **Purpose:** Explicit, direct control over hardware (especially Hexagon HTP)
- **When to use:** Maximum performance, custom ops, multi-context execution, deep layer-by-layer profiling
- **Project Relevance:** ⭐ Use if SNPE doesn't meet performance requirements

#### Genie (Generative AI Inference Engine)
- **Purpose:** Specialized runtime for LLMs and Generative AI
- **When to use:** Text-generation and chat applications
- **Project Relevance:** Not directly relevant to AQI estimation

### 3.2 AIMET (AI Model Efficiency Toolkit) ⭐⭐
- **Purpose:** Open-source model optimization library for PyTorch/TensorFlow
- **Key Challenge It Solves:** Converting FP32 → INT8 often causes significant accuracy degradation. AIMET recovers this accuracy.
- **Capabilities:**
  - Restores accuracy lost during post-training quantization (PTQ)
  - Quantization-Aware Training (QAT)
  - AdaRound and Cross-Layer Equalization (CLE)
  - Layer sensitivity analysis to identify safely quantizable layers
  - Mixed-precision strategies (keep sensitive layers in FP16, rest in INT8)
- **Documentation:** https://quic.github.io/aimet-pages/releases/latest/overview/index.html
- **GitHub:** https://github.com/quic/aimet
- **Project Relevance:** ⭐⭐ **CRITICAL** for Week 6 quantization — especially for Transformer attention layers which are notoriously hard to quantize

---

## 4. Software Components & Dependencies

The QIDK repository uses these components:

| Component | Description | Download/Link |
|-----------|-------------|---------------|
| **QAIRT SDK v2.47.0** | Includes SNPE + QNN + AI Engine Direct | [Download](https://softwarecenter.qualcomm.com/api/download/software/sdks/Qualcomm_AI_Runtime_Community/All/2.47.0.260601/v2.47.0.260601.zip) |
| **AIMET** | Model optimization toolkit | https://github.com/quic/aimet |
| **AIMET Model Zoo** | Pre-optimized model collection | https://github.com/quic/aimet-model-zoo |
| **Android Studio** | IDE for building Android apps | Panda 4 Version 2025.3.4 recommended |
| **Android NDK r26c** | Native Development Kit | Auto-installed via Docker |

---

## 5. Model Onboarding Workflow (7 Steps)

This is the complete pipeline for taking a PyTorch model to optimized on-device execution:

### Step 1: Architecture Feasibility & Model Selection
- Verify model architecture compatibility with Hexagon HTP
- Check for unsupported operators, memory limits (VTCM), activation growth
- **Tools:** `qnn-architecture-checker`, `aimet_torch.architecture_checker`, `snpe-platform-validator`

### Step 2: Model Conversion & Custom Op Enablement
- Translate PyTorch/ONNX models to Qualcomm format
- Handle unsupported layers via User Defined Operations (UDOs) or layer replacement
- **Tools:**
  - `qnn-<fw>-converter` (for QNN artifacts)
  - `snpe-<fw>-to-dlc` (for SNPE .dlc format) ← **Your primary tool**
  - `qnn-op-package-generator` / `snpe-udo-package-generator` (for custom ops)
- **QIDK Examples:** UDO example, Layer replacement example

### Step 3: Quantization, Accuracy Analysis & Recovery
This step has **5 progressive stages:**

**Stage 1 — Float Baseline Validation**
- Run unquantized model on CPU to ensure conversion didn't break the graph
- Tools: `snpe-net-run`, `qnn-net-run`

**Stage 2 — Post-Training Quantization (PTQ)**
- Convert FP32 → INT8 using calibration data (100-200 representative images)
- Tools: `snpe-dlc-quantize --override_params`, `qnn-onnx-converter --quantization_overrides`

**Stage 3 — Accuracy Evaluation & Error Isolation**
- Compare float vs quantized model outputs layer-by-layer
- Metrics: Cosine Similarity (CS), Mean Average Error (MAE), Signal-to-Quantization-Noise Ratio (SQNR)
- **CS < 0.9:** Indicates calculation error — need layer-by-layer check
- **CS > 0.9 but below golden:** Indicates precision loss — fine-tune encodings
- Tools: `qnn-accuracy-debugger`, `snpe-accuracy-debugger`

**Stage 4 — Automated Tuning & Sweeping**
- Sweep different quantization strategies and policies automatically
- Tools: `qairt-accuracy-evaluator`

**Stage 5 — Advanced Recovery (AIMET QAT & Mixed Precision)**
- **Mixed Precision:** Keep sensitive layers (e.g., attention blocks) in FP16, rest in INT8
- **QAT:** Retrain model with simulated quantization noise
- Tools: AIMET `QuantAnalyzer API`, `AutoQuant API`
- **Critical for Transformers:** Attention layers (softmax, layer norm) often break during INT8 quantization

### Step 4: Compilation & Context Generation
- Pre-compile model to generate target-specific binaries for instant loading
- Tools: `qnn-context-binary-generator`, `snpe-dlc-graph-prepare`

### Step 5: Performance Profiling & Simulation
- Run on host-based x86 simulators to profile execution, verify memory, estimate latency
- Tools: `qnn-net-run`, `snpe-net-run`, `qnn-throughput-net-run`, `qnn-profile-viewer`, `snpe-dlc-viewer`

### Step 6: Runtime Integration
- Validate output using execution tools on device
- Tools: `qnn-net-run` (on device), `snpe-net-run` (on device)

### Step 7: Validation & Deployment
- Embed compiled artifacts into final C++/Java Android application
- Handle input/output buffer management and runtime library integration
- Test on physical silicon: task accuracy, thermal stability, power consumption, sustained concurrency
- **APIs:** QNN C++ APIs, SNPE C++/Java APIs, QAIRT Unified APIs

---

## 6. Repository Structure & Contents

### Directory Layout
```
qidk/
├── Examples/           # SDK feature examples
├── GenAI-Solutions/    # Generative AI end-to-end solutions
├── Model-Enablement/  # Model conversion & quantization debugging
├── Solutions/          # Vision & NLP end-to-end solutions
├── Tools/              # Workflow simplification tools
├── QHCI/               # Hardware-specific content
├── docs/               # Documentation source
└── images/             # Repository images
```

### 6.1 Examples
| Type | SDK | Details |
|------|-----|---------|
| Model | QAIRT | EnhancementGAN model example |
| Model | QAIRT | SESR (Super Resolution) model example |
| Android App | N/A | Python pre/post processing in Android App (wav2vec2) |

### 6.2 Model Enablement ⭐⭐ (Critical for Project)
| Type | Details | What You Learn |
|------|---------|---------------|
| Mixed Precision | Model-Accuracy-Mixed-Precision | How to debug quantization accuracy loss using mixed precision |
| Layer Replacement | Model-Conversion-Layer-Replacement | How to handle unsupported layers |
| Custom Ops (UDO) | Model-Conversion-UDO-SELU | How to create User Defined Operations for unsupported ops |

### 6.3 Solutions (End-to-End Ready-to-Run) ⭐
| Type | Solution | Model | SDK Version | API |
|------|----------|-------|-------------|-----|
| **Vision** | Object Detection (YoloNAS) | YoloNAS | v2.47.0 | Native API |
| **Vision** | Image Super Resolution | SESR XL | v2.47.0 | Java API |
| **Vision** | Image Enhancement | EnhancedGAN | v2.47.0 | Java API |
| **Vision** | Pose Estimation | YoloNAS + HRNet | v2.47.0 | Native API |
| **Vision** | Detection Transformer (DETR) | DETR | v2.47.0 | Native API |
| NLP | Question Answering | Electra-small | v2.47.0 | Native API |
| NLP | Sentiment Analysis | MobileBERT | v2.47.0 | Native API |
| NLP | ASR (Whisper) | Whisper | v2.47.0 | Native API |

### 6.4 GenAI Solutions
| Solution | Model | SDK Version |
|----------|-------|-------------|
| AI-Assistant | LLaMA | v2.40.0 |
| Speech to Image | ASR + SD-1.5 | v2.40.0 |
| ASR-LLM-TTS | ASR + LLM + TTS | v2.43.0 |

### 6.5 Tools
| Tool | Description |
|------|-------------|
| **PySNPE** | Python interface to SDK tools |
| **qairt_docker** | Docker container for SDK (ready-to-use environment) |
| **snpe-helper** | Python wrapper for C++ API |

---

## 7. Setup & Installation Guide

### Prerequisites
- Ubuntu 22.04 host machine
- Internet access
- At least 18 GB free disk space (for Docker)

### Quick Start (Docker-Based) ⭐ Recommended
```bash
# Step 1: Clone the repository
git clone https://github.com/quic/qidk.git
cd qidk/Tools/qairt_docker

# Step 2: Run the setup script (auto-builds Docker image)
./run_qairt_docker.sh
# First run: ~30 min (downloads QAIRT SDK v2.47.0 + Android NDK r26c)
# Subsequent runs: starts in seconds

# Step 3: Inside the container (auto-activated)
# - Python venv is active
# - QAIRT_SDK_ROOT → installed QAIRT SDK
# - ANDROID_NDK_ROOT → Android NDK r26c
# - All QAIRT tools on PATH

# Verify:
echo $QAIRT_SDK_ROOT
qnn-net-run --version
```

### Manual SDK Download
1. Download from: https://softwarecenter.qualcomm.com (search QAIRT)
2. Or visit qpm.qualcomm.com → download AI SDK for Linux
3. Follow SDK documentation for setup
4. Set `export QAIRT_SDK_ROOT=<path_to_sdk>`

### Building & Deploying Solutions on QIDK
```bash
# 1. Generate model files (inside Docker)
cd Solutions/<SolutionName>/Generate_models
jupyter notebook --ip=0.0.0.0 --no-browser --allow-root
# Run all cells → generates .dlc files → copies to app/src/main/assets/

# 2. Resolve Android project dependencies (on host)
export QAIRT_SDK_ROOT=/path/to/qairt/2.47.0.260601
cd Solutions/<SolutionName>
bash resolveDependencies.sh

# 3. Build APK in Android Studio
# File → Open → Solutions/<SolutionName>
# Build → Make Project

# 4. Prepare device
adb disable-verity && adb reboot
adb root && adb remount
adb shell setenforce 0  # Required for HTP/DSP runtime

# 5. Install and run
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
```

### Runtime Selection (In-App)
| Runtime | Hardware | Performance |
|---------|----------|-------------|
| **CPU** | Oryon/Kryo cores | Baseline |
| **GPU** | Adreno GPU | Faster than CPU |
| **DSP (HTP)** | Hexagon NPU | ⭐ Best performance & efficiency |

---

## 8. Learning Resources

| Resource | Link |
|----------|------|
| **QWA Free Course: "AI on QIDK"** | https://academy.qualcomm.com/course-catalog/AI-on-QIDK |
| AI Upskilling Certificate | https://academy.qualcomm.com/course-catalog/AI-Upskilling-Certificate-Technical-Foundations |
| QIDK Unboxing Video | https://www.youtube.com/watch?v=59kN40__apo |
| QAIRT SDK Documentation | https://docs.qualcomm.com/doc/80-63442-10/topic/general_overview.html |
| AIMET Documentation | https://quic.github.io/aimet-pages/releases/latest/overview/index.html |
| QIDK Documentation Portal | https://qualcomm.github.io/qidk |
| Vision Solutions on GitHub | https://github.com/qualcomm/qidk/tree/master/Solutions |
| GenAI Solutions on GitHub | https://github.com/qualcomm/qidk/tree/master/GenAI-Solutions |

### Community
- **IIIT Hyderabad ESW M2025 QIDK Projects:** https://pl-git.iiit.ac.in/spcrc/iiith-esw-m2025-qidk
- **GitHub Issues:** https://github.com/qualcomm/qidk/issues
- **Support Email:** qidk@qti.qualcomm.com
- **LinkedIn Tag:** #QIDK

---

## 9. Direct Mapping to AQI Project Timeline

| Week | Project Task | QIDK Resource to Use |
|------|------------|---------------------|
| **W1** | Read QIDK documentation | This document + https://qualcomm.github.io/qidk |
| **W2** | Test ONNX export pipeline | `snpe-onnx-to-dlc` converter in QAIRT SDK |
| **W3** | Profile model size/FLOPs | Use QIDK profiling scripts + `snpe-dlc-viewer` |
| **W4** | Study quantization workflow | Model-Enablement examples (Mixed Precision, Layer Replacement) |
| **W5** | Export CNN/ViT to .dlc | `snpe-<fw>-to-dlc`, `qnn-onnx-converter` |
| **W6** | Deploy quantized models on QIDK | Follow Solutions deployment pattern + AIMET for accuracy recovery |
| **W7** | Hardware profiling | `qnn-throughput-net-run`, `qnn-profile-viewer`, Snapdragon Profiler |
| **W8** | Video demo | Record models running on QIDK board |

---

## 10. Troubleshooting & FAQ

- **SELinux:** Must run `adb shell setenforce 0` after every reboot for HTP runtime
- **FastRPC errors:** Check with `adb logcat | grep -i "fastrpc\|dsp\|htp"`
- **Missing .dlc files:** Verify they exist in `app/src/main/assets/`
- **SDK version mismatch:** Ensure `QAIRT_SDK_ROOT` points to v2.47.0.260601+
- **Quantization accuracy loss:** Use AIMET mixed precision → keep attention layers in FP16

---

*This document was compiled from the QIDK GitHub repository (https://github.com/qualcomm/qidk) and its official documentation portal (https://qualcomm.github.io/qidk). All information is from official Qualcomm sources as of August 2026.*
