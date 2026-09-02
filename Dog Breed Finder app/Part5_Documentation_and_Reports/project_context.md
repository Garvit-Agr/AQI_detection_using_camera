# QIDK Edge AI Deployment - Master Context Log

## Project Objective
Transforming a standard Machine Learning model (Inception V3 / ResNet-18) into a fully standalone, edge-computing Android application deployed natively on a Qualcomm Innovation Development Kit (QIDK) board.

## Phase 1: Machine Learning & Conversion Pipeline
Before any Android development could begin, the model had to be packaged for the Qualcomm Neural Processing Engine (SNPE):
1. **ONNX Export**: The original PyTorch/TensorFlow models were exported to the universal `.onnx` format.
2. **Qualcomm AI Engine Direct (QAIRT)**: We used the `qairt_docker` Linux container to process the ONNX file.
3. **DLC Compilation**: Executed `snpe-onnx-to-dlc` to compile the ONNX graph into a Qualcomm Deep Learning Container (`.dlc`).
4. **Precision Analysis**: Initially experimented with INT8 quantization, but discovered severe accuracy drops (producing garbage predictions). We transitioned back to FP32, strictly targeting the Snapdragon CPU for maximum inference reliability.

## Phase 2: Android Workspace Architecture
- **Gradle Migration**: The original Qualcomm sample app was severely outdated. We upgraded the Android Gradle Plugin (AGP) from `4.2.2` to `7.4.2` to compile correctly in modern Android Studio.
- **Offline Dependency Bundling**: Packed `model_float.dlc` and the 1,000-class ImageNet labels securely into the APK's `res/raw` directory. The app uses `ModelExtractionService` to dump these files into the device's internal storage on startup, guaranteeing 100% offline functionality without a laptop tether.

## Phase 3: Android UI Re-Engineering
The default SDK UI was an engineering dashboard full of latency metrics and hardware toggles. We rebuilt it into a consumer-grade "One-Page" application:
- **XML Teardown**: Ripped out the grid views, dropdowns, and diagnostic text. Replaced them with a single massive "TAKE PHOTO FROM GALLERY" button, an image preview, and a large result text view (`fragment_model.xml`).
- **Auto-Boot Injection**: Bypassed the app's `ModelCatalogueFragment` screen by intercepting the `displayModels` Java callback and automatically selecting `inception_v3`.
- **Silent Background Loading**: Injected a 500ms `postDelayed` Runnable into the fragment's `onStart()` lifecycle hook so the AI accelerator warms up silently before the user even interacts with the screen.

## Phase 4: Core Bug Fixes & Technical Implementations

### 1. The Gallery Intent & Image Sizing (Fatal Crash Fix)
- **Implementation**: Hooked into Android's native `Intent.ACTION_PICK` to allow the user to select real-world photos.
- **The Bug**: Feeding a 4K camera photo to the SNPE SDK caused an immediate C++ segmentation fault.
- **The Fix**: SNPE tensors require exact mathematical dimensions. We implemented `Bitmap.createScaledBitmap(bitmap, 224, 224, true)` to aggressively compress and reshape the user's photos into the strict `224x224x3` array required by the Inception model.

### 2. The Android Lifecycle Memory Leak
- **The Bug**: When the user opened the Gallery, the AI app lost focus, triggering Android's `onStop()` event. The Qualcomm backend was engineered to aggressively save memory and actively ran `mNeuralNetwork.release()` during this event, destroying the model.
- **The Fix**: Removed the destruction code from `ModelOverviewFragmentController.java` (`onViewDetached`), allowing the AI to persist securely in background memory while the user browsed their photos.

### 3. The Auto-Reload UI Wipe
- **The Bug**: Returning from the Gallery triggered `onStart()`, which re-ran our auto-boot Runnable. This caused the AI to wipe the screen and reboot itself 500ms after a prediction was made.
- **The Fix**: Implemented a boolean flag (`mHasAutoLoaded`) to guarantee the AI only initializes once during a cold-start.

### 4. The Hidden Spinner Crash (Null Target)
- **The Bug**: After hiding the UI dropdowns in XML, the Android UI thread failed to initialize the `Spinner` async callbacks, causing them to pass a `NULL` hardware target to the SNPE builder (`Runtime order can not be null`).
- **The Fix**: Stripped the Java UI listeners entirely from `ModelOverviewFragment.java` and hardcoded `mRuntime = NeuralNetwork.Runtime.CPU` deep inside the Controller backend to guarantee stable execution regardless of the frontend state.

## Conclusion
The application is now a bulletproof, optimized edge AI application. It harnesses Android Intents, dynamically formats image tensors, safely navigates the Android memory lifecycle, and executes heavy SNPE Deep Learning operations with zero user friction.
