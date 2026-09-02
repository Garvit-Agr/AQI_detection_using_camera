# QIDK Edge AI — Dog Breed Finder

A project that deploys a **pre-trained ResNet-18** image classification model onto the **Qualcomm Innovation Development Kit (QIDK)** board, running entirely on-device with zero cloud dependencies.

---

## How This Project Was Built (The Story)

### Step 1: Found the Model
We needed a pre-trained image classification model. PyTorch provides several open-source models 
through `torchvision.models`. We picked **ResNet-18** because it is lightweight (only 44 MB) and 
well-suited for edge devices. We simply downloaded it from PyTorch Hub and exported it to ONNX format.

**→ See:** `Part1_Setup_and_Model_Conversion/generate_baseline_model.py`

### Step 2: Converted the Model for the QIDK Board
The QIDK board cannot run PyTorch models directly. Qualcomm provides a Docker-based SDK 
(QAIRT) that includes conversion tools. We used their `snpe-onnx-to-dlc` command-line tool 
to convert our `.onnx` file into Qualcomm's `.dlc` format — which is the only format the 
board understands.

**→ See:** `Part1_Setup_and_Model_Conversion/QIDK_Setup_and_Baseline_Deployment.md`

### Step 3: Built the App Around Qualcomm's Black Box
Qualcomm's QIDK GitHub repository (https://github.com/quic/qidk) provides several sample 
Android applications. We found their **Image Classifier** sample app, which already has all 
the SNPE (Snapdragon Neural Processing Engine) integration code built-in. We took this Java code 
as a complete "black box" and simply wrote a script to inject our ResNet-18 `.dlc` model into it.

**→ See:** `Part3_Android_App/image-classifiers/` (Qualcomm's black-box app, configured for our model)

---

## Project Structure

```
Dog Breed Finder app/
├── Part1_Setup_and_Model_Conversion/     # Download model + convert to DLC
│   ├── generate_baseline_model.py        # Downloads ResNet-18 from PyTorch Hub
│   ├── model_float.dlc                   # The converted model (ready for QIDK)
│   └── QIDK_Setup_and_Baseline_Deployment.md  # Setup instructions
│
└── Part3_Android_App/                    # Qualcomm's sample app (used as a black box)
    └── image-classifiers/                # Complete Android Studio project
```

---

## What We Used (Sources)

| Component | Source | What We Did With It |
|-----------|--------|---------------------|
| **ResNet-18 Model** | PyTorch Hub (`torchvision.models`) | Downloaded and exported to ONNX |
| **ONNX → DLC Conversion** | Qualcomm QAIRT Docker SDK | Used their CLI tool to convert |
| **Android App** | Qualcomm QIDK GitHub Sample | Injected our model without touching the core Java code |
| **On-Device Runtime** | Qualcomm SNPE SDK | Integrated implicitly inside the Android App |

---

## Hardware

| Processor | Precision | Status |
|-----------|-----------|--------|
| **Snapdragon CPU (Kryo)** | FP32 | ✅ Currently used |
| **Hexagon DSP (NPU)** | INT8 | 🔜 Future (requires model quantization) |
