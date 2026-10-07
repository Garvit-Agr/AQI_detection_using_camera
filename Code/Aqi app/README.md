# AQI Estimation App for QIDK

Welcome to the AQI Estimation App! This Android application uses the Qualcomm AI Runtime (QAIRT) to perform real-time Air Quality Index (AQI) classification. It runs locally on Qualcomm Innovators Development Kit (QIDK) hardware (like Snapdragon 8 Gen 2 / Gen 3), taking in camera feeds and ambient sensor data (temperature, humidity) to predict AQI categories using a custom dual-input model (Vision + Tabular).

## Pre-requisites

* Android Studio (Panda 4 Version 2025.3.4 or newer) to build the project.
* A Qualcomm Innovators Development Kit (QIDK) or an Android device running Android 6.0 or higher.
* To compile the app, you will need the `.bin` and `.so` files for the neural network models. Due to GitHub's file size limits, these large compiled files are not included in this repository and must be generated or copied locally.

## Steps to Replicate and Run on QIDK

Follow these steps to build and run the app directly on your QIDK board:

### 1. Download or Clone the Repository
Clone this repository to your local machine:
```bash
git clone https://github.com/ESW-M26/esw-m26-8_primeteam.git
cd "esw-m26-8_primeteam/Code/Aqi app"
```

### 2. Add the Missing Model Binaries
Because GitHub limits file sizes to 100MB, the compiled Qualcomm Neural Network binaries (which are >100MB) were excluded from the commit. You need to supply them to compile the app successfully. 

Place your compiled `.so` and `.bin` model files in their respective directories:
- **Model Assets (.bin):** Drop them into `app/src/main/assets/`
- **Native Libraries (.so):** Drop them into `app/src/main/jniLibs/arm64-v8a/`

### 3. Open and Sync in Android Studio
1. Launch **Android Studio**.
2. Click **Open** and navigate to the `Code/Aqi app` directory.
3. Let Gradle sync the project and download all necessary dependencies (including the OpenCV SDK).

### 4. Prepare the QIDK Board
To ensure the DSP/GPU runtimes work without permission issues, you need to set the SELinux policy to permissive on your QIDK board. Connect your board via USB and run these commands in your terminal:

```bash
adb disable-verity
adb reboot
adb root
adb remount
adb shell setenforce 0
```

### 5. Build and Install
1. Click the **Run 'app'** button in Android Studio (or run `./gradlew assembleDebug` in the terminal).
2. If building manually from the terminal, install the generated APK using:
   ```bash
   adb install -r -t app/build/outputs/apk/debug/app-debug.apk
   ```

### 6. Using the App
1. Launch the app on your QIDK device.
2. Grant the required Camera permissions when prompted.
3. Input the current Temperature and Humidity (the app includes validation to ensure the inputs match our dataset's boundaries).
4. Select your desired runtime (CPU, GPU, or DSP). *Note: The Adreno GPU provides the best inference speed for our model.*
5. Tap **Start AQI Prediction**. The model will load, process the inputs, and display real-time AQI predictions categorized with beautiful color overlays!
