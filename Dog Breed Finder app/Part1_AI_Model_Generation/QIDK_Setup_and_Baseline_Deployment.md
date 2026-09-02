# QIDK Setup and Baseline Deployment Guide

This guide covers the step-by-step instructions to set up your laptop for QIDK development and deploy a baseline image-based model (like a simple CNN or ResNet) to understand how the pipeline works.

The easiest and most reliable way to set up the software environment on your laptop is using the official Docker container, as it comes with all the Qualcomm tools pre-installed.

## Prerequisites (On Your Laptop)
*   **Host OS:** Ubuntu 22.04 (or WSL2 on Windows, though native Linux is preferred for USB/ADB stability).
*   **Storage:** At least 18 GB of free disk space.
*   **Tools:** `git`, `docker`, and `adb` (Android Debug Bridge) must be installed.

---

## Step 1: Set Up the Qualcomm AI SDK (QAIRT) via Docker
Instead of installing all dependencies manually, we will use the QIDK Docker image.

1. **Clone the QIDK Repository:**
   Open your terminal and run:
   ```bash
   git clone https://github.com/quic/qidk.git
   cd qidk/Tools/qairt_docker
   ```

2. **Run the Docker Setup Script:**
   This will download the SDK and build the Docker container. It may take around 30 minutes the first time.
   ```bash
   ./run_qairt_docker.sh
   ```

3. **Verify the Installation:**
   Once inside the Docker container, verify the tools are available:
   ```bash
   echo $QAIRT_SDK_ROOT      # Should output the path to the SDK
   snpe-onnx-to-dlc --help   # This is your main conversion tool
   ```

---

## Step 2: Prepare Your Baseline Model (Inside the Docker Container)
To test the pipeline, you need a baseline model (e.g., an ONNX file). Here is the standard conversion pipeline:

1. **Get an ONNX Model:**
   Assume you have a baseline PyTorch model exported to ONNX (`baseline_model.onnx`).

2. **Convert ONNX to Qualcomm's DLC Format:**
   DLC (Deep Learning Container) is the specific format the QIDK board understands.
   ```bash
   snpe-onnx-to-dlc \
     --input_network baseline_model.onnx \
     --output_path model_float.dlc \
     --input_dim input 1,3,224,224
   ```

3. **Quantize the Model (FP32 to INT8):**
   To make it run efficiently on the QIDK's NPU, you must quantize it. Create a `data.txt` file listing paths to some raw test images, then run:
   ```bash
   snpe-dlc-quant \
     --input_dlc model_float.dlc \
     --input_list data.txt \
     --output_dlc model_quantized.dlc
   ```

---

## Step 3: Prepare the QIDK Board (Physical Setup)
Now, you need to connect the physical board to your laptop and configure its permissions.

1. **Connect the Board:** Connect the QIDK board to your laptop using a USB-C cable.
2. **Open a New Terminal (Outside Docker):** Check if your laptop sees the board:
   ```bash
   adb devices
   ```
3. **Configure Board Permissions:**
   Run these commands to grant root access and allow the AI NPU to be used:
   ```bash
   # Only needed once to unlock the file system
   adb disable-verity 
   adb reboot    

   # Wait for reboot, then run:
   adb root 
   adb remount

   # REQUIRED EVERY REBOOT for the NPU (Hexagon) to work
   adb shell setenforce 0
   ```

---

## Step 4: Deploy and Run on the QIDK NPU
Now we push the converted model to the board and execute it using Qualcomm's runtime.

1. **Push the Model to the Board:**
   ```bash
   adb push model_quantized.dlc /data/local/tmp/
   adb push test_image.raw /data/local/tmp/
   ```

2. **Run Inference on the NPU:**
   Execute the model directly on the board's Hexagon NPU (`--use_dsp` flag):
   ```bash
   adb shell "cd /data/local/tmp && snpe-net-run --container model_quantized.dlc --input_list test_data_list.txt --use_dsp"
   ```

### Summary of What You Just Did:
By following these steps, you:
1. Created an isolated environment on your laptop with Qualcomm's conversion tools.
2. Translated a standard ONNX model into Qualcomm's proprietary, optimized `DLC` format.
3. Quantized it so it uses less power and runs faster.
4. Used `adb` to bypass Android restrictions and manually forced the NPU to execute your model.

This is the exact same workflow you will use for your AQI CNN and Transformer models later in the project!
