# QIDK — Complete Overview for AQI Estimation Project

Everything you need to know about the Qualcomm Innovators Development Kit (QIDK) for your camera-based AQI estimation project, explained in detail.

---

## 1. What is QIDK?

**QIDK** stands for **Qualcomm Innovators Development Kit**. It is a hardware + software platform that Qualcomm provides so developers can build, test, and run AI models directly on Snapdragon-powered devices.

Think of it like this: you train your AI model (CNN or Transformer) on your laptop/PC using PyTorch, but that model is too slow and power-hungry to run on a phone or a camera. QIDK gives you both the **hardware board** (with a real Snapdragon chip inside) and the **software tools** to convert and optimize your model so it runs fast, efficient, and on-device — without needing cloud or internet.

### In Simple Words
| What | Description |
|------|-------------|
| **Hardware** | A physical development board with a Snapdragon SoC (System on Chip) inside — the same chip that powers flagship phones |
| **Software** | A collection of SDKs, tools, and sample apps to convert, optimize, and run AI models on the board |
| **Purpose** | Lets you prototype and deploy edge AI applications — models that run ON the device, not in the cloud |
| **Operating System** | Runs Android on the board (you develop on a Linux/Ubuntu host PC) |

### Why is it called "Innovators" Development Kit?
Qualcomm provides these kits to students, researchers, and developers who want to innovate using their AI hardware. Your college (IIIT Hyderabad) received QIDK boards specifically for the ESW course projects.

---

## 2. What Hardware is Inside QIDK?

The QIDK board has a **Snapdragon SoC** — this is a "System on a Chip" where multiple processors are packed into a single chip. This is the exact same chip used in flagship Android phones.

### 2.1 The Snapdragon SoC — A Heterogeneous Processor

"Heterogeneous" means the chip has **multiple different types of processors**, each designed for a specific job. Unlike a regular laptop CPU (which does everything), Snapdragon splits the work across specialized hardware:

```mermaid
graph TB
    SoC["🔲 Snapdragon SoC<br/>(System on Chip)"]
    SoC --> CPU["🧠 CPU<br/>Qualcomm Oryon/Kryo<br/>General-purpose tasks"]
    SoC --> GPU["🎮 GPU<br/>Qualcomm Adreno<br/>Graphics & parallel compute"]
    SoC --> NPU["⭐ NPU (Hexagon)<br/>AI & ML Acceleration<br/>Neural network inference"]
    SoC --> ISP["📷 ISP<br/>Qualcomm Spectra<br/>Camera & image processing"]
    SoC --> SENSE["📡 Sensing Hub<br/>Always-on sensors<br/>Low-power awareness"]
    SoC --> CONN["📶 Connectivity<br/>5G, Wi-Fi, Bluetooth"]
    
    style NPU fill:#1E40AF,color:#fff,stroke:#fff
    style SoC fill:#1A1A2E,color:#fff,stroke:#fff
```

### 2.2 Each Processor Explained

#### 🧠 CPU — Qualcomm Oryon/Kryo Cores
- **What it does:** General-purpose computing — runs the Android OS, manages apps, handles control logic
- **Architecture:** ARM-based, typically 8 cores in 3 clusters:
  - 1 "Prime" core (highest performance, ~3.0 GHz)
  - 3 "Performance" cores (~2.5 GHz)
  - 4 "Efficiency" cores (~1.8 GHz, low power)
- **For your project:** The CPU manages the overall app, feeds images to the AI model, and handles pre/post-processing logic

#### 🎮 GPU — Qualcomm Adreno
- **What it does:** Graphics rendering and parallel computation
- **Capabilities:** Vulkan, OpenGL ES, hardware ray tracing
- **For your project:** Can also run AI models (slower than NPU, but more flexible). Good for debugging

#### ⭐ NPU — Qualcomm Hexagon (MOST IMPORTANT)
- **What it does:** This is the dedicated **AI accelerator** — a processor built specifically to run neural networks fast and with low power
- **Architecture:** Fused accelerator that combines:
  - **Tensor Accelerator (HTP):** Does the heavy matrix multiplications and convolutions
  - **Vector Accelerator:** Handles complex math operations
  - **Scalar Accelerator:** Handles branching and control flow
- **Why it matters:** When your CNN or Transformer model runs on the NPU, it runs **much faster** and uses **much less battery** compared to running on the CPU or GPU
- **Performance:** Up to 27+ TOPS (Trillions of Operations Per Second) on newer Snapdragon chips
- **For your project:** ⭐ **This is where your AQI models will run.** The whole point of deploying on QIDK is to use this NPU

#### 📷 ISP — Qualcomm Spectra
- **What it does:** Processes raw camera images — demosaicing, noise reduction, auto-exposure, HDR
- **For your project:** When you capture images from the camera for AQI estimation, the ISP processes the raw sensor data before your model sees it

#### 📡 Sensing Hub
- **What it does:** Low-power always-on processing for sensors (accelerometer, gyroscope, pressure, etc.)
- **For your project:** Not directly used for AQI, but the QIDK sensor expansion card has these sensors available

### 2.3 QIDK Expansion Cards

The QIDK board has modular expansion cards that you can attach:

| Card | What it Provides | Relevant? |
|------|------------------|-----------|
| **Camera Card** | Rear-facing camera sensor (MIPI CSI interface) | ⭐ Yes — your input source for AQI images |
| **Sensor Card** | Pressure, hall, proximity, magnetometer, accelerometer, gyroscope | Maybe — for additional environmental context |
| **Display Card** | FHD+ LCD screen | Yes — to display AQI results on-device |
| **Audio & Controls** | Audio I/O, buttons | Not needed |

### 2.4 Verified Snapdragon Platforms on QIDK

| Platform | Generation | Status |
|----------|-----------|--------|
| Snapdragon 8 Gen 2 | 2023 | ✅ Verified |
| Snapdragon 8 Gen 3 | 2024 | ✅ Verified |
| Snapdragon 8 Elite | 2025 | ✅ Verified |
| Snapdragon 8 Elite Gen 5 | 2026 | ✅ Verified |

---

## 3. How Does QIDK Work? — The Big Picture

Here's the full journey of your model, from training to running on the QIDK board:

```
┌──────────────────────────────────────────────────────────────────┐
│                    YOUR LAPTOP / PC (HOST)                       │
│                                                                  │
│  1. TRAIN your CNN/Transformer model in PyTorch                  │
│         ↓                                                        │
│  2. EXPORT to ONNX format (.onnx file)                          │
│         ↓                                                        │
│  3. CONVERT ONNX → DLC using SNPE tools                         │
│     (snpe-onnx-to-dlc → produces .dlc file)                     │
│         ↓                                                        │
│  4. QUANTIZE the DLC (FP32 → FP16 → INT8)                      │
│     (snpe-dlc-quant → smaller, faster model)                    │
│         ↓                                                        │
│  5. BUILD Android app with the .dlc model embedded              │
│         ↓                                                        │
│  6. PUSH the app to QIDK board via USB (adb install)            │
│                                                                  │
└──────────────────────────────────────────────────────────────────┘
                           ↓
┌──────────────────────────────────────────────────────────────────┐
│                     QIDK BOARD (TARGET)                          │
│                                                                  │
│  7. App LOADS the .dlc model                                     │
│  8. Camera captures image                                        │
│  9. SNPE runtime sends model to NPU (Hexagon)                   │
│  10. NPU runs inference → outputs AQI prediction                │
│  11. Display shows the AQI result on screen                     │
│                                                                  │
│  ⏱️ All of this happens in milliseconds, ON the device!          │
└──────────────────────────────────────────────────────────────────┘
```

---

## 4. The Software Stack — What Tools Do You Use?

### 4.1 QAIRT (Qualcomm AI Runtime)

This is the umbrella name for all of Qualcomm's AI deployment software. It includes three paths:

#### SNPE (Snapdragon Neural Processing Engine) — ⭐ YOUR PRIMARY TOOL

| Aspect | Details |
|--------|---------|
| **What it is** | A high-level SDK to convert, quantize, and run neural networks on Snapdragon |
| **Model format** | `.dlc` (Deep Learning Container) — this is the Qualcomm-specific model format |
| **Key tools** | `snpe-onnx-to-dlc` (convert), `snpe-dlc-quant` (quantize), `snpe-net-run` (test), `snpe-dlc-viewer` (inspect) |
| **Why use it** | Easiest way to deploy models. Abstracts away hardware complexity. You just give it an ONNX model and it handles the rest |
| **Runtimes** | Can target CPU, GPU, or DSP/NPU — you choose at runtime |

#### QNN (Qualcomm Neural Network) — ADVANCED OPTION

| Aspect | Details |
|--------|---------|
| **What it is** | Lower-level SDK that gives direct control over Hexagon hardware |
| **When to use** | If SNPE doesn't give good enough performance, or if you need custom operators |
| **Key tools** | `qnn-onnx-converter`, `qnn-context-binary-generator`, `qnn-net-run` |
| **Difference from SNPE** | More control = more complexity. Think of SNPE as "automatic car" and QNN as "manual car" |

#### Genie (Generative AI Engine) — NOT FOR YOUR PROJECT
- For LLMs and text generation only. Not relevant to AQI estimation.

### 4.2 AIMET (AI Model Efficiency Toolkit) — ⭐⭐ CRITICAL

| Aspect | Details |
|--------|---------|
| **What it is** | An open-source Python library for model optimization and quantization |
| **Why you need it** | When you convert your model from FP32 to INT8, the accuracy drops. AIMET recovers that lost accuracy |
| **Key capabilities** | Post-Training Quantization (PTQ), Quantization-Aware Training (QAT), Cross-Layer Equalization, AdaRound, Mixed Precision |
| **Why especially for Transformers** | Transformer attention layers (softmax, layer norm) are very sensitive to quantization. AIMET lets you keep those layers in FP16 while quantizing the rest to INT8 |
| **GitHub** | https://github.com/quic/aimet |

### 4.3 Qualcomm AI Hub — CLOUD PROFILING

| Aspect | Details |
|--------|---------|
| **What it is** | A cloud platform where you can upload your model and test it on real Snapdragon devices hosted by Qualcomm |
| **Why use it** | You don't always have the physical QIDK board available. AI Hub lets you profile latency, memory, and throughput on 50+ device types from your browser |
| **300+ pre-optimized models** | Browse models like ResNet-50, MobileNet-V3, ViT that are already optimized for Snapdragon |
| **Free account** | Sign up at https://workbench.aihub.qualcomm.com/signup |

---

## 5. The DLC Format — What is it?

**DLC** stands for **Deep Learning Container**. It's Qualcomm's proprietary model format, specifically designed for their hardware.

### Why Not Just Use ONNX or PyTorch Directly?
Your PyTorch model is designed to run on NVIDIA GPUs or regular CPUs. The Snapdragon NPU has a completely different architecture. The DLC format contains:

- The model's neural network graph optimized for Snapdragon
- Quantization parameters (if quantized)
- Hardware-specific instructions that the Hexagon NPU can understand
- Memory layout optimized for the chip's internal cache

### The Conversion Chain

```
PyTorch (.pt/.pth)
    │
    ▼  torch.onnx.export()
ONNX (.onnx)
    │
    ▼  snpe-onnx-to-dlc
DLC - Float (.dlc, FP32)
    │
    ▼  snpe-dlc-quant
DLC - Quantized (.dlc, INT8)
    │
    ▼  Deploy to QIDK
Running on Hexagon NPU 🚀
```

---

## 6. Quantization — Why and How?

### Why Quantize?

| Precision | Bits per Weight | Model Size | Speed | Accuracy |
|-----------|----------------|------------|-------|----------|
| **FP32** (Float) | 32 bits | 100% (baseline) | Slowest | Highest |
| **FP16** (Half) | 16 bits | ~50% smaller | Faster | Very close to FP32 |
| **INT8** (Integer) | 8 bits | ~25% of FP32 | Fastest | Slight drop (recoverable) |

- A ResNet-50 model is ~100 MB in FP32. In INT8, it's ~25 MB
- INT8 runs 2-4x faster on the Hexagon NPU because the tensor accelerator is optimized for integer math
- The NPU hardware is literally designed to process INT8 operations — FP32 operations are slower on it

### How Quantization Works

1. **Calibration:** You feed 100-200 sample images through the model to understand the range of values at each layer
2. **Mapping:** The tool maps the floating-point range (e.g., -3.5 to +7.2) to an integer range (0 to 255 for INT8)
3. **Encoding:** Each layer gets its own scaling factor and zero-point
4. **Problem:** Some layers (especially softmax and layer-norm in Transformers) are very sensitive — small rounding errors cause big accuracy drops
5. **Solution (AIMET):** Keep sensitive layers in FP16, quantize the rest to INT8 (this is called "mixed precision")

### Quantization Commands

```bash
# Step 1: Convert ONNX to DLC (floating point)
snpe-onnx-to-dlc \
  --input_network model.onnx \
  --output_path model_float.dlc \
  --input_dim input 1,3,224,224

# Step 2: Create a list of calibration images (raw format)
ls /path/to/calibration_images/*.raw > data.txt

# Step 3: Quantize
snpe-dlc-quant \
  --input_dlc model_float.dlc \
  --input_list data.txt \
  --output_dlc model_quantized.dlc

# Step 4: Run inference test
snpe-net-run \
  --container model_quantized.dlc \
  --input_list test_data.txt \
  --use_dsp   # ← This tells SNPE to use the Hexagon NPU
```

---

## 7. The Hexagon NPU — How It Actually Runs Your Model

This is the heart of why QIDK matters. Here's how the Hexagon NPU processes your CNN/Transformer:

### 7.1 Micro-Tile Inferencing

The Hexagon NPU doesn't load your entire model into memory at once. Instead:

1. It breaks the model into small **tiles** (chunks of data)
2. Each tile fits in the NPU's **tightly coupled memory** (VTCM — fast on-chip memory)
3. The tile is processed entirely inside the NPU without going to external RAM
4. This saves massive amounts of power (memory access is the #1 power drain in AI)

### 7.2 Fused Architecture

Traditional processors would do: "Run tensor op → move result to memory → load into vector unit → run vector op → move result..."

Hexagon does: "Run tensor op → directly pass result to vector unit → directly pass to scalar unit" — all within the same hardware pipeline, no memory trips in between.

### 7.3 Fixed-Point Math (INT8/INT16)

The tensor accelerator is purpose-built for INT8 and INT16 multiply-accumulate operations. This means:
- **INT8:** Each operation uses 4x less energy than FP32
- **Throughput:** Can do billions of integer multiply-accumulate operations per second
- **This is why quantization matters:** Your model needs to be in INT8 format to take full advantage of the NPU hardware

### 7.4 Runtime Selection

When you deploy your app on QIDK, you choose which processor runs the model:

| Runtime | Hardware | When to Use | Performance |
|---------|----------|-------------|-------------|
| `cpu` | Oryon/Kryo cores | Debugging, reference | Baseline (1x) |
| `gpu` | Adreno GPU | When model has unsupported NPU ops | ~2-3x faster |
| `dsp` / `htp` | Hexagon NPU | Production deployment | ⭐ ~5-10x faster, lowest power |

---

## 8. Why Are We Using QIDK? — Advantages

### 8.1 For the Project Specifically

| Reason | Explanation |
|--------|-------------|
| **Edge AI evaluation** | The whole project is about comparing CNN vs Transformer on edge hardware — QIDK IS that edge hardware |
| **Real-world deployment** | Instead of just training models on a laptop, you prove they work on actual Snapdragon hardware |
| **Fair comparison** | Both CNN and Transformer run on the same hardware → fair benchmarking of latency, memory, power |
| **Quantization analysis** | You can test FP32 vs FP16 vs INT8 on real hardware and see the actual speed/accuracy tradeoffs |
| **Industry relevance** | Snapdragon powers billions of devices — skills learned here directly apply to real industry work |

### 8.2 General Advantages of QIDK

| Advantage | Details |
|-----------|---------|
| **Real hardware testing** | Unlike simulators, QIDK gives you actual Snapdragon silicon — the numbers you get are real |
| **Heterogeneous compute** | Test your model on CPU, GPU, AND NPU — see which gives best tradeoff |
| **Low power** | Snapdragon is designed for phones (battery-powered) → inherently power-efficient for AI |
| **Camera integration** | Built-in camera card means you can build end-to-end: capture image → run model → show result |
| **Qualcomm ecosystem** | Access to SNPE, QNN, AIMET, AI Hub, 300+ pre-optimized models, free courses |
| **Android-based** | Easy to build demo apps — everyone knows how Android apps work |
| **Docker support** | Ready-to-use Docker container with all tools pre-installed |
| **Pre-optimized models** | Qualcomm AI Hub has ResNet, MobileNet, ViT already optimized for Snapdragon |

### 8.3 Why Not Just Use a Regular GPU?

| Aspect | Regular GPU (NVIDIA) | QIDK (Snapdragon NPU) |
|--------|---------------------|----------------------|
| **Power consumption** | 150-350W | 5-10W |
| **Size** | Desktop/server | Phone-sized chip |
| **Cost per device** | $500-$2000+ | $100-300 (in a phone) |
| **Where it runs** | Data center / your desk | In your pocket / any camera |
| **Internet needed?** | Often yes (cloud inference) | No — everything runs locally |
| **Privacy** | Data leaves the device | Data stays on device |
| **Scalability** | Need expensive servers | Deploy on any Snapdragon device |

This is exactly why camera-based AQI matters: you can put a Snapdragon device (even a phone) anywhere, and it estimates air quality without needing expensive sensor stations or cloud servers.

---

## 9. The Complete Model Onboarding Pipeline (7 Steps)

This is the detailed workflow you'll follow to take your model from PyTorch to running on QIDK:

### Step 1: Architecture Feasibility Check
- **What:** Verify your model's layers are supported by the Hexagon NPU
- **Why:** Some operations (custom attention, certain activations) may not have NPU support
- **Tools:** `qnn-architecture-checker`, `snpe-platform-validator`
- **What to check:** Unsupported operators, memory limits (VTCM), activation tensor sizes

### Step 2: Model Conversion
- **What:** Convert your PyTorch model → ONNX → DLC
- **Key tool:** `snpe-onnx-to-dlc`
- **If some layers aren't supported:** Use User Defined Operations (UDOs) or replace the layer with a supported alternative
- **Tip:** Use [Netron](https://netron.app/) to visually inspect your ONNX file and verify layer names

### Step 3: Quantization & Accuracy Recovery (5 Sub-stages)

| Stage | What | Tool |
|-------|------|------|
| 3a | Run float model on CPU to verify conversion didn't break anything | `snpe-net-run` |
| 3b | Post-Training Quantization (FP32 → INT8) using calibration images | `snpe-dlc-quant` |
| 3c | Compare float vs quantized outputs layer-by-layer | `snpe-accuracy-debugger` |
| 3d | Sweep different quantization strategies automatically | `qairt-accuracy-evaluator` |
| 3e | Advanced recovery with AIMET (QAT, mixed precision) | AIMET Python API |

**Key metrics to check:**
- **Cosine Similarity (CS):** How similar are float and quantized outputs? CS < 0.9 = something broke
- **Mean Average Error (MAE):** Average difference between float and quantized
- **SQNR:** Signal-to-Quantization-Noise Ratio — higher is better

### Step 4: Compilation
- **What:** Pre-compile the DLC into hardware-specific binaries for instant loading
- **Tool:** `snpe-dlc-graph-prepare`
- **Why:** Avoids compilation delay when the app starts

### Step 5: Performance Profiling
- **What:** Measure latency, memory, throughput on the host machine (simulation) or cloud (AI Hub)
- **Tools:** `snpe-net-run`, `qnn-throughput-net-run`, `qnn-profile-viewer`

### Step 6: Runtime Integration
- **What:** Run the model on the actual QIDK device via USB (`adb push`)
- **Tool:** `snpe-net-run` on-device

### Step 7: Final Deployment
- **What:** Build an Android app (C++/Java), embed the DLC model, deploy to QIDK
- **Test:** Task accuracy, thermal stability, power consumption, sustained inference speed

---

## 10. Setup & Environment

### What You Need
| Requirement | Details |
|-------------|---------|
| **Host OS** | Ubuntu 22.04 |
| **Disk Space** | At least 18 GB free (for Docker + SDK) |
| **QAIRT SDK** | v2.47.0 (includes SNPE + QNN + tools) |
| **Android Studio** | Panda 4 Version 2025.3.4 |
| **Python** | 3.8+ with venv |
| **Connection** | USB cable from PC to QIDK board |

### Quickest Setup — Docker (Recommended)

```bash
# Clone the QIDK repo
git clone https://github.com/quic/qidk.git
cd qidk/Tools/qairt_docker

# Run the setup script (first time: ~30 min download)
./run_qairt_docker.sh

# Inside the Docker container, everything is ready:
echo $QAIRT_SDK_ROOT     # ← Path to QAIRT SDK
qnn-net-run --version     # ← Verify tools are working
snpe-onnx-to-dlc --help   # ← Your main conversion tool
```

### Deploying to QIDK Board

```bash
# Connect QIDK via USB, then:
adb disable-verity && adb reboot    # One-time setup
adb root && adb remount
adb shell setenforce 0              # Required for NPU access (every reboot)

# Push and run model
adb push model_quantized.dlc /data/local/tmp/
adb shell "cd /data/local/tmp && snpe-net-run --container model_quantized.dlc --use_dsp"

# Or install full Android app
adb install -r app-debug.apk
```

---

## 11. What Benchmarks Will You Run on QIDK?

For your project, you'll compare CNN vs Transformer on these metrics:

| Metric | What it Measures | How to Get It | Why it Matters |
|--------|-----------------|---------------|----------------|
| **Inference Latency** | Time to process one image (ms) | `snpe-net-run` timing | Lower = faster real-time response |
| **Throughput** | Images processed per second | `qnn-throughput-net-run` | Higher = more efficient |
| **Model Size** | Size of .dlc file (MB) | `ls -la model.dlc` | Smaller = fits on more devices |
| **Peak Memory** | RAM used during inference (MB) | Profiler / AI Hub | Limited on mobile devices |
| **Power Consumption** | Watts used during inference | Snapdragon Profiler | Critical for battery-powered devices |
| **Accuracy (MAE/RMSE)** | AQI prediction error | Compare predictions vs ground truth | Must remain acceptable after quantization |
| **Quantization Impact** | Accuracy change from FP32 → INT8 | Run both, compare | Shows how robust each model is |

---

## 12. Common Troubleshooting

| Problem | Solution |
|---------|----------|
| NPU/DSP not working | Run `adb shell setenforce 0` after every reboot |
| FastRPC errors | Check `adb logcat \| grep -i "fastrpc\|dsp\|htp"` |
| Missing .dlc files in app | Verify they exist in `app/src/main/assets/` |
| SDK version mismatch | Ensure `QAIRT_SDK_ROOT` points to v2.47.0+ |
| Quantization accuracy drops too much | Use AIMET mixed precision — keep attention layers in FP16 |
| Model conversion fails | Check for unsupported ops with `qnn-architecture-checker` |
| Netron can't open DLC | Use `snpe-dlc-viewer` instead for DLC files |

---

## 13. Learning Resources

| Resource | Link | Priority |
|----------|------|----------|
| **"AI on QIDK" Free Course** | https://academy.qualcomm.com/course-catalog/AI-on-QIDK | ⭐⭐⭐ Do this first |
| QIDK Documentation Portal | https://qualcomm.github.io/qidk | ⭐⭐ |
| QAIRT SDK Documentation | https://docs.qualcomm.com/doc/80-63442-10/ | ⭐⭐ |
| AIMET Documentation | https://quic.github.io/aimet-pages/releases/latest/ | ⭐⭐ |
| QIDK Unboxing Video | https://www.youtube.com/watch?v=59kN40__apo | ⭐ |
| AI Hub (300+ pre-optimized models) | https://aihub.qualcomm.com/models | ⭐⭐ |
| QIDK GitHub Repository | https://github.com/qualcomm/qidk | ⭐⭐ |
| IIIT Hyderabad ESW QIDK Projects | https://pl-git.iiit.ac.in/spcrc/iiith-esw-m2025-qidk | ⭐⭐ |

---

## 14. Summary — Key Takeaways

> [!IMPORTANT]
> **QIDK = Snapdragon board + AI software tools. You train on your laptop, convert to DLC format, quantize for efficiency, and deploy on the QIDK board. Your model runs on the Hexagon NPU, which is purpose-built for AI and gives 5-10x speedup over CPU at a fraction of the power.**

### The 5 Most Important Things to Remember

1. **QIDK is real Snapdragon hardware** — same chip as in flagship phones. Your benchmarks are real-world numbers, not simulations.

2. **The Hexagon NPU is the star** — it's a dedicated AI processor with tensor/vector/scalar accelerators fused together. Your models should target this for best performance.

3. **The pipeline is: PyTorch → ONNX → DLC → Quantize → Deploy** — learn SNPE tools (`snpe-onnx-to-dlc`, `snpe-dlc-quant`, `snpe-net-run`).

4. **Quantization is critical** — INT8 models run 2-4x faster on NPU. But Transformer attention layers need special handling (AIMET mixed precision).

5. **This is edge AI** — the whole point is running models ON the device, without cloud/internet. That's why model size, latency, memory, and power matter so much.
