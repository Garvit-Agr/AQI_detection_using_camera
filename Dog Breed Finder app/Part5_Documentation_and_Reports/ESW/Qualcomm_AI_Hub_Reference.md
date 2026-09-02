# Qualcomm AI Hub — Comprehensive Reference for ESW AQI Estimation Project

**Source:** https://aihub.qualcomm.com/  
**Prepared for:** ESW Project 12 — Evaluation of AQI Estimation Algorithms  
**Date:** August 2026  

---

## Table of Contents

1. [What is Qualcomm AI Hub?](#1-what-is-qualcomm-ai-hub)
2. [Platform Products & Components](#2-platform-products--components)
3. [Supported Qualcomm Chipsets & Devices](#3-supported-qualcomm-chipsets--devices)
4. [Model Categories on AI Hub](#4-model-categories-on-ai-hub)
5. [Pre-Optimized Models Available (Project-Relevant)](#5-pre-optimized-models-available-project-relevant)
6. [AI Hub Workbench — Model Optimization Pipeline](#6-ai-hub-workbench--model-optimization-pipeline)
7. [Account Setup & Getting Started](#7-account-setup--getting-started)
8. [Supported Runtimes & Frameworks](#8-supported-runtimes--frameworks)
9. [Industry Verticals on AI Hub](#9-industry-verticals-on-ai-hub)
10. [Key Ecosystem Partners & Collaborators](#10-key-ecosystem-partners--collaborators)
11. [How AI Hub Connects to the AQI Project](#11-how-ai-hub-connects-to-the-aqi-project)
12. [Important Links & Resources](#12-important-links--resources)

---

## 1. What is Qualcomm AI Hub?

Qualcomm AI Hub is Qualcomm's **cloud-based platform for on-device AI development**. It provides the tools and infrastructure to **optimize, validate, and deploy** AI models on Qualcomm-powered devices — all with just a few lines of code.

### Core Value Proposition
- **Optimize** any trained PyTorch or ONNX model for on-device performance
- **Validate** model performance on **real Qualcomm hardware** hosted in the cloud (50+ device types)
- **Deploy** models directly to Qualcomm chipsets across mobile, IoT, automotive, and compute platforms
- **Browse 300+ pre-optimized models** that have already been validated by Qualcomm

### Why This Matters for the AQI Project
Your project requires deploying CNN and Vision Transformer models on the QIDK hardware (Snapdragon platform). Qualcomm AI Hub provides:
- Pre-optimized versions of models like **ResNet-50**, **MobileNet-V3**, **EfficientNet**, and **Vision Transformers** already validated on Snapdragon chipsets
- A **Workbench** to convert your custom-trained AQI models from PyTorch to on-device runtimes
- Cloud-based **profiling** to benchmark inference latency, memory, and throughput before deploying to your physical QIDK board

---

## 2. Platform Products & Components

Qualcomm AI Hub consists of **four main products** that can be used independently or together:

### 2.1 GenieX (Generative AI)
- **Purpose:** Run frontier language and vision-language models locally on Hexagon NPU, Adreno GPU, or CPU
- **Technology:** Uses llama.cpp or QAIRT plugin for deployment
- **Relevance:** Less directly relevant to AQI estimation, but useful if the project scope expands to include generative interpretability

### 2.2 AI Hub Models
- **Purpose:** Browse and download pre-optimized models covering vision, speech, audio, and text applications
- **Key Feature:** All models are validated on Qualcomm chipsets — you know they work before downloading
- **Model Count:** 300+ models available
- **Also available on:** Hugging Face (https://huggingface.co/qualcomm)
- **Relevance:** ⭐ **HIGH** — You can find pre-optimized versions of:
  - Image Classification models (ResNet, MobileNet, EfficientNet)
  - Vision Transformers
  - These can serve as starting points for your AQI models

### 2.3 AI Hub Apps
- **Purpose:** Clone and customize sample application code for bundling a model to deploy on-device
- **Domains Available:**
  - Audio (Audio Classification, Audio Generation, Speech Recognition)
  - Computer Vision (Object Detection, Image Classification, Semantic Segmentation, Pose Estimation, Super Resolution, Depth Estimation, etc.)
  - Generative AI (Image Generation, Text Generation)
- **Relevance:** ⭐ **MEDIUM** — Computer Vision sample apps show the end-to-end on-device deployment pattern

### 2.4 AI Hub Workbench
- **Purpose:** Optimize your custom trained model for a target runtime
- **Key Capabilities:**
  - **Convert** trained PyTorch or ONNX models to any on-device runtime: LiteRT, ONNX Runtime, or Qualcomm AI Runtime
  - **Quantize** and fine-tune for accuracy (FP32 → FP16 → INT8)
  - **Profile** and run inference on 50+ types of Qualcomm devices hosted in the cloud
- **Relevance:** ⭐⭐ **CRITICAL** — This is how you will:
  1. Convert your trained CNN/Transformer from PyTorch to ONNX to .dlc
  2. Quantize models to FP16 and INT8
  3. Profile on simulated Snapdragon hardware before deploying to your QIDK board

---

## 3. Supported Qualcomm Chipsets & Devices

AI Hub supports profiling and deployment on a wide range of Qualcomm chipsets:

### Mobile Platforms
| Chipset | Relevance to Project |
|---------|---------------------|
| Snapdragon 8 Elite Gen 5 | ✅ Verified on QIDK |
| Snapdragon 8 Elite | ✅ Verified on QIDK |
| Snapdragon 8 Gen 3 | ✅ Verified on QIDK |
| Snapdragon 8 Gen 2 | ✅ Verified on QIDK |
| Snapdragon 8 Gen 1 | Supported |
| Snapdragon 888 | Supported |
| Snapdragon 7 Gen 4 | Supported |

### Compute Platforms
| Chipset | Notes |
|---------|-------|
| Snapdragon X Elite | For Windows-on-ARM devices |
| Snapdragon X Plus 8-Core | For Windows-on-ARM devices |
| Snapdragon X2 Elite | Latest compute platform |

### IoT & Automotive Platforms
| Chipset Category | Examples |
|-----------------|----------|
| Dragonwing IoT | QCS6490, QCS8275, QCS8550, Q-8750, IQ-9075 |
| Automotive | SA7255P, SA8255P, SA8295P, SA8650P, SA8775P |

### Why This Matters
Your QIDK board uses one of the Snapdragon 8 series platforms. When using AI Hub Workbench, you can select the **exact chipset** matching your QIDK to get accurate performance profiles (latency, memory, power) before deploying.

---

## 4. Model Categories on AI Hub

AI Hub organizes models by **Domain/Use Case** and **Tags**:

### Domain Categories Relevant to AQI Project

| Domain | Subcategories | Relevance |
|--------|--------------|-----------|
| **Computer Vision** | Image Classification, Object Detection, Semantic Segmentation, Depth Estimation, Super Resolution, Pose Estimation, Image Editing | ⭐⭐ HIGH — Image Classification is the closest domain to AQI regression |
| **Multimodal** | Image Classification, Image to Text, Robotics, Text Generation | ⭐ MEDIUM — VLMs could be used for image-based AQI reasoning |

### Model Tags / Categories

| Tag | Description | Relevance |
|-----|-------------|-----------|
| **Backbone** | Designed to extract task-agnostic representations from specific data modalities (e.g., images, text, speech). Can be fine-tuned for specialized tasks. | ⭐⭐ HIGH — CNN and ViT backbones for feature extraction |
| **Real-time** | Can achieve 5-60 predictions per second (latency ≤ 200 ms per prediction) | ⭐⭐ HIGH — Target for edge deployment |
| **Foundation** | Versatile models designed for multi-task capabilities without fine-tuning | ⭐ MEDIUM |
| **Generative AI** | Models for generating text, images, or other data | Low |
| **LLM** | Large language models for text generation | Low |
| **VLM** | Vision-language models that understand images alongside text | ⭐ MEDIUM — Could enable image-based AQI reasoning |
| **MoE** | Mixture-of-experts models | Low |
| **Model Providers** | Models from third-party ecosystem partners, optimized for Qualcomm | ⭐ MEDIUM |

---

## 5. Pre-Optimized Models Available (Project-Relevant)

These models available on AI Hub are directly or indirectly relevant to your AQI estimation project:

### Image Classification Models (Use as CNN Backbone)
These are pre-optimized and validated on Snapdragon:
- **ResNet-50** — Your primary CNN backbone for AQI regression
- **MobileNet-V3** — Lightweight alternative for edge deployment comparison
- **EfficientNet** variants — Accuracy-focused alternative
- **MobileNet-V2** — Another lightweight option

### Vision Transformer Models (Use as Transformer Backbone)
- **ViT (Vision Transformer)** — Your primary Transformer backbone
- **Swin Transformer** — Window-based alternative if ViT overfits
- **DeiT** — Data-efficient variant

### How to Use These
1. Train your model in PyTorch using pre-trained weights from `torchvision` or `timm`
2. Export to ONNX format
3. Use AI Hub Workbench to convert to Qualcomm runtime format
4. Profile performance on the target Snapdragon chipset
5. Download the optimized model and deploy to QIDK

---

## 6. AI Hub Workbench — Model Optimization Pipeline

The Workbench is the most project-critical component of AI Hub. Here's the detailed workflow:

### Step-by-Step Workflow

```
Your Trained PyTorch Model
    ↓
[Export to ONNX]
    ↓
[Upload to AI Hub Workbench]
    ↓
[Select Target Runtime]
  ├── LiteRT (TensorFlow Lite)
  ├── ONNX Runtime
  └── Qualcomm AI Runtime (QAIRT) ← Recommended for QIDK
    ↓
[Select Target Device]
  └── Choose your Snapdragon chipset (e.g., Snapdragon 8 Gen 2)
    ↓
[Optimize & Quantize]
  ├── FP32 (baseline)
  ├── FP16 (half precision)
  └── INT8 (full quantization)
    ↓
[Profile on Cloud Device]
  ├── Inference Latency (ms)
  ├── Memory Footprint (MB)
  ├── Peak Memory (MB)
  └── Throughput (inferences/sec)
    ↓
[Run Inference]
  └── Validate output correctness on cloud device
    ↓
[Download Optimized Model]
  └── Deploy to physical QIDK board
```

### Key Workbench Commands (Python SDK)

```python
# Install the AI Hub package
pip3 install qai-hub

# Configure your API token
qai-hub configure --api_token API_TOKEN

# List supported devices
qai-hub list-devices

# Submit a model for compilation
import qai_hub as hub
model = hub.upload_model("my_aqi_cnn.onnx")
compile_job = hub.submit_compile_job(
    model=model,
    device=hub.Device("Snapdragon 8 Gen 2"),
    options="--target_runtime qairt"
)

# Profile the model
profile_job = hub.submit_profile_job(
    model=compile_job.get_target_model(),
    device=hub.Device("Snapdragon 8 Gen 2")
)

# Get results
profile_result = profile_job.download_profile()
print(f"Inference time: {profile_result['inference_time_ms']} ms")
print(f"Peak memory: {profile_result['peak_memory_mb']} MB")
```

---

## 7. Account Setup & Getting Started

### Creating an Account
1. Navigate to https://workbench.aihub.qualcomm.com/signup
2. Create a Qualcomm ID (fill in information, verify email, choose work location)
3. You will be directed to your Qualcomm ID Profile page

### Authentication
```bash
# 1. Install the qai-hub package
pip3 install qai-hub

# 2. Configure with your API token (found on Settings page)
qai-hub configure --api_token YOUR_API_TOKEN

# 3. Verify setup
qai-hub list-devices
```

### Important Note
- Account is **free** for community use
- You get access to **cloud-hosted Qualcomm devices** for profiling
- No physical hardware needed to start testing model performance

---

## 8. Supported Runtimes & Frameworks

### Input Frameworks (What You Train With)
| Framework | Format | Support |
|-----------|--------|---------|
| PyTorch | `.pt`, `.pth` | ✅ Full support (export via ONNX) |
| TensorFlow | `.pb`, SavedModel | ✅ Full support |
| ONNX | `.onnx` | ✅ Native support |

### Target Runtimes (What Runs on Device)
| Runtime | Description | Relevance |
|---------|-------------|-----------|
| **Qualcomm AI Runtime (QAIRT)** | Native Qualcomm runtime, best performance | ⭐⭐ PRIMARY for QIDK |
| LiteRT (TensorFlow Lite) | Cross-platform runtime | Alternative option |
| ONNX Runtime | Cross-platform runtime | Alternative option |

### Compute Backends on Snapdragon
| Backend | Hardware | Best For |
|---------|----------|----------|
| **CPU** | Qualcomm Oryon/Kryo cores | Baseline, general compute |
| **GPU** | Qualcomm Adreno GPU | Graphics-adjacent workloads |
| **NPU (HTP/DSP)** | Qualcomm Hexagon NPU | ⭐⭐ AI inference — best latency & power efficiency |

---

## 9. Industry Verticals on AI Hub

AI Hub organizes content by industry vertical. The most relevant for your project:

| Vertical | Description | Relevance |
|----------|-------------|-----------|
| **IoT** | Deploy Real-Time AI to various devices providing next-generation user experiences | ⭐⭐ HIGH — QIDK is an IoT development platform |
| **Mobile** | Enabling intelligent connections and personalized applications across devices | ⭐ MEDIUM — Same Snapdragon chipsets |
| **Automotive** | Unlocking a new era of mobility | Low |
| **Compute** | Endless possibilities on a powerful device built for AI | Low |

---

## 10. Key Ecosystem Partners & Collaborators

These ecosystem integrations may be useful at various project stages:

| Partner | Integration | Project Relevance |
|---------|-------------|-------------------|
| **Hugging Face** | All AI Hub models available on Hugging Face | ⭐ Easy model discovery |
| **Amazon SageMaker** | Train, fine-tune, and deploy models on edge devices | ⭐ Cloud training option |
| **Roboflow** | Computer vision solutions | ⭐ Data annotation support |
| **ONNX Runtime** | Submit model to AI Hub using ONNX Runtime | ⭐ Model export pathway |
| **LiteRT** | Submit model to AI Hub using LiteRT | Alternative runtime |

---

## 11. How AI Hub Connects to the AQI Project

### Direct Connections to Project Workflow

| Project Phase | AI Hub Component | How to Use |
|---------------|-----------------|------------|
| **Week 2: ONNX Export** | Workbench | Test ONNX export pipeline with AI Hub |
| **Week 3-4: CNN/ViT Training** | Models | Use pre-optimized backbone models as reference |
| **Week 5: Model Optimization** | Workbench | Profile model variants on cloud Snapdragon devices |
| **Week 5: ONNX → DLC Conversion** | Workbench | Convert models to QAIRT format |
| **Week 6: Quantization** | Workbench | Quantize to FP16 and INT8, validate accuracy |
| **Week 7: Benchmarking** | Workbench + Cloud Profiling | Get latency/memory/throughput before on-device testing |

### Specific Actions for Each Team Member

| Member | Action with AI Hub |
|--------|-------------------|
| **Member 2 (CNN)** | Browse pre-optimized ResNet/MobileNet/EfficientNet models to understand expected on-device performance |
| **Member 3 (Transformer)** | Check ViT/Swin performance profiles on Snapdragon to set realistic expectations |
| **Member 4 (Deployment)** | Use Workbench to convert and profile models BEFORE deploying to physical QIDK board |
| **Member 1 (Evaluation)** | Use cloud profiling results as comparison data alongside on-device benchmarks |

---

## 12. Important Links & Resources

| Resource | URL |
|----------|-----|
| AI Hub Homepage | https://aihub.qualcomm.com/ |
| AI Hub Models (Browse 300+) | https://aihub.qualcomm.com/models |
| AI Hub Apps (Sample Code) | https://aihub.qualcomm.com/apps |
| AI Hub Workbench (Optimize) | https://workbench.aihub.qualcomm.com |
| Getting Started Guide | https://aihub.qualcomm.com/get-started |
| API Documentation | https://workbench.aihub.qualcomm.com/docs |
| Models on Hugging Face | https://huggingface.co/qualcomm |
| Computer Vision Apps | https://aihub.qualcomm.com/apps?domain=Computer+Vision |
| IoT Models | https://aihub.qualcomm.com/iot/models |
| Knowledge Base | https://aihub.qualcomm.com/resources |
| Slack Community | https://aihub.qualcomm.com/community/slack |
| Deployment Video Walkthrough | https://www.youtube.com/watch?v=NJq40oWjovs |
| Sign Up (Free Account) | https://workbench.aihub.qualcomm.com/signup |

---

*This document was compiled from the Qualcomm AI Hub platform (https://aihub.qualcomm.com/) and its sub-pages. All information is sourced from official Qualcomm documentation as of August 2026.*
