from fpdf import FPDF

class PDF(FPDF):
    def header(self):
        self.set_font("helvetica", "B", 16)
        self.set_text_color(25, 60, 120)
        self.cell(0, 10, "QIDK Edge AI Deployment Project", border=False, align="C")
        self.ln(6)
        self.set_font("helvetica", "I", 10)
        self.set_text_color(80, 80, 80)
        self.cell(0, 10, "End-to-End On-Device AI Vision Application on Qualcomm Hardware", border=False, align="C")
        self.ln(12)
        # Separator line
        self.set_draw_color(25, 60, 120)
        self.set_line_width(0.5)
        self.line(10, self.get_y(), 200, self.get_y())
        self.ln(5)

    def footer(self):
        self.set_y(-15)
        self.set_font("helvetica", "I", 8)
        self.set_text_color(128, 128, 128)
        self.cell(0, 10, f"Page {self.page_no()}/{{nb}}", align="C")

    def section_title(self, title):
        self.set_font("helvetica", "B", 13)
        self.set_fill_color(25, 60, 120)
        self.set_text_color(255, 255, 255)
        self.cell(0, 9, f"  {title}", fill=True)
        self.ln(10)
        self.set_text_color(0, 0, 0)

    def sub_heading(self, text):
        self.set_font("helvetica", "B", 11)
        self.set_text_color(25, 60, 120)
        self.cell(0, 7, text)
        self.ln(7)
        self.set_text_color(0, 0, 0)

    def body(self, text):
        self.set_font("helvetica", "", 10)
        self.set_text_color(30, 30, 30)
        self.multi_cell(0, 5.5, text)
        self.ln(3)

    def bullet(self, text):
        self.set_font("helvetica", "", 10)
        self.set_text_color(30, 30, 30)
        self.cell(0, 5.5, "  -  " + text)
        self.ln(6)

    def key_value(self, key, value):
        self.set_font("helvetica", "B", 10)
        self.set_text_color(25, 60, 120)
        self.cell(0, 6, key + ":")
        self.ln(6)
        self.set_font("helvetica", "", 10)
        self.set_text_color(30, 30, 30)
        self.multi_cell(0, 5.5, value)
        self.ln(2)

    def callout_box(self, text):
        self.set_fill_color(240, 245, 255)
        self.set_draw_color(25, 60, 120)
        x = self.get_x()
        y = self.get_y()
        self.set_font("helvetica", "I", 10)
        self.set_text_color(50, 50, 50)
        # Draw left border accent
        self.set_line_width(1)
        self.line(x, y, x, y + 12)
        self.set_x(x + 4)
        self.multi_cell(0, 5.5, text, fill=True)
        self.ln(3)
        self.set_line_width(0.2)


pdf = PDF()
pdf.alias_nb_pages()
pdf.set_auto_page_break(auto=True, margin=20)


# =========================================================================
# PAGE 1: Project Overview & Hardware Clarification
# =========================================================================
pdf.add_page()

pdf.section_title("1. Project Overview")
pdf.body(
    "This project demonstrates a complete, end-to-end pipeline for deploying a deep learning "
    "image classification model onto the Qualcomm Innovation Development Kit (QIDK) board. "
    "The final deliverable is a standalone Android application that classifies real-world images "
    "using a 1,000-class ImageNet model, running entirely on-device with zero cloud dependencies."
)
pdf.body(
    "The project was executed in 5 distinct parts, progressing from raw model conversion to a "
    "polished consumer-grade Android application."
)

pdf.ln(3)
pdf.section_title("2. Hardware Target Clarification")
pdf.callout_box(
    "IMPORTANT: This project currently runs inference on the Snapdragon CPU in FP32 (32-bit floating point) "
    "precision. We are NOT using the NPU/DSP or GPU for inference."
)
pdf.ln(2)
pdf.body(
    "The Snapdragon SoC on the QIDK board provides three distinct compute engines for AI workloads:"
)

pdf.sub_heading("Available Compute Engines:")

pdf.key_value("CPU (Currently Used)", "Operates in FP32 precision. Provides maximum numerical accuracy "
              "and universal model compatibility. Selected because our FP32 DLC model produces reliable, "
              "correct predictions on the CPU without any accuracy degradation.")

pdf.key_value("GPU (Not Used)", "Operates in FP16 precision. Excels at highly parallel tensor and graphical "
              "workloads. Can be activated by using the '--use_gpu' flag or setting "
              "NeuralNetwork.Runtime.GPU in Java.")

pdf.key_value("NPU / Hexagon DSP (Not Used)", "Operates in INT8 precision. Offers the lowest power consumption "
              "and fastest raw speed, but requires strict model quantization (FP32 to INT8). During our testing, "
              "INT8 quantization caused severe accuracy drops (garbage predictions), so we deliberately chose "
              "the CPU to guarantee correct output.")

pdf.ln(2)
pdf.sub_heading("Why CPU Instead of NPU?")
pdf.body(
    "We initially attempted to quantize the model to INT8 for NPU deployment using 'snpe-dlc-quant'. "
    "However, the quantized model produced unreliable predictions with significant accuracy degradation. "
    "Rather than ship a fast but inaccurate application, we made the engineering decision to target the "
    "CPU (FP32) for maximum inference reliability. The model still runs entirely on-device."
)

pdf.sub_heading("How to Switch Between Hardware Targets:")
pdf.body("Switching the execution hardware requires only a single-line change:")
pdf.bullet("CLI Inference: Change '--runtime_order cpu' to '--use_dsp' (NPU) or '--use_gpu' (GPU)")
pdf.bullet("Android App: Change 'NeuralNetwork.Runtime.CPU' to 'NeuralNetwork.Runtime.DSP' or "
           "'NeuralNetwork.Runtime.GPU' in ModelOverviewFragmentController.java")


# =========================================================================
# PAGE 2: Part 1 - Setup & Model Conversion
# =========================================================================
pdf.add_page()

pdf.section_title("3. Part 1: Environment Setup & Model Conversion Pipeline")
pdf.body(
    "Before any deployment could happen, we needed to set up the software toolchain and convert "
    "a standard machine learning model into a format the QIDK board understands."
)

pdf.sub_heading("3.1 Development Environment (QAIRT Docker)")
pdf.body(
    "We used the official Qualcomm AI Engine Direct (QAIRT) Docker container, which provides a "
    "pre-configured Linux environment with all conversion tools pre-installed. This avoids the "
    "complexity of manually installing the Qualcomm SDK and its many dependencies."
)
pdf.bullet("Cloned the official QIDK repository from GitHub (github.com/quic/qidk)")
pdf.bullet("Launched the qairt_docker container with the run_qairt_docker.sh script")
pdf.bullet("Verified installation by checking $QAIRT_SDK_ROOT and snpe-onnx-to-dlc availability")

pdf.ln(2)
pdf.sub_heading("3.2 Model Conversion Pipeline")
pdf.body("The conversion follows a strict 3-step pipeline:")
pdf.ln(2)
pdf.key_value("Step A - ONNX Export", "Exported a pre-trained PyTorch model (ResNet-18 / Inception V3) "
              "to the Open Neural Network Exchange (.onnx) format using torch.onnx.export(). "
              "This standardizes the model's computational graph.")
pdf.key_value("Step B - DLC Compilation", "Used 'snpe-onnx-to-dlc' inside the Docker container to compile "
              "the ONNX graph into Qualcomm's proprietary Deep Learning Container (.dlc) format. "
              "The command specifies the input tensor dimensions: 1 batch x 3 channels x 224x224 pixels.")
pdf.key_value("Step C - Quantization (Attempted)", "Ran 'snpe-dlc-quant' to compress FP32 weights to INT8 "
              "for NPU deployment. This step was ultimately abandoned due to unacceptable accuracy loss, "
              "and we kept the FP32 model for CPU execution.")

pdf.ln(2)
pdf.sub_heading("3.3 Key Output")
pdf.body("model_float.dlc - The final compiled FP32 model (~45 MB), ready to be deployed on the QIDK board.")


# =========================================================================
# PAGE 3: Part 2 - CLI Inference
# =========================================================================
pdf.add_page()

pdf.section_title("4. Part 2: On-Device Command-Line Inference")
pdf.body(
    "Before building any Android application, we first verified that the AI model actually produces "
    "correct predictions on the QIDK board by running inference directly from the terminal."
)

pdf.sub_heading("4.1 Board Setup via ADB")
pdf.body("The QIDK board runs Android and is controlled via ADB (Android Debug Bridge):")
pdf.bullet("Connected the board via USB-C and verified with 'adb devices'")
pdf.bullet("Unlocked the filesystem with 'adb disable-verity' followed by reboot")
pdf.bullet("Gained root access with 'adb root' and 'adb remount'")
pdf.bullet("Disabled SELinux enforcement with 'adb shell setenforce 0' (required every reboot)")

pdf.ln(2)
pdf.sub_heading("4.2 Inference Pipeline (test_real_image_on_qidk.py)")
pdf.body("Our Python script automates the complete end-to-end inference pipeline:")
pdf.bullet("Downloads a real test image (a dog photo) from the internet")
pdf.bullet("Preprocesses it: resize to 224x224, normalize with ImageNet mean/std, convert HWC to CHW, "
           "save as raw float32 tensor")
pdf.bullet("Pushes the raw tensor to the board via 'adb push'")
pdf.bullet("Executes 'snpe-net-run' on the board with '--runtime_order cpu' flag")
pdf.bullet("Pulls the raw output tensor (1,000 float32 values) back to the laptop")
pdf.bullet("Applies Softmax to convert raw logits into human-readable confidence percentages")
pdf.bullet("Maps the top-5 indices to ImageNet class labels for final predictions")

pdf.ln(2)
pdf.sub_heading("4.3 Results")
pdf.body(
    "The model successfully classified a test dog image as 'Samoyed' with 31.8% confidence, "
    "followed by 'West Highland White Terrier' (22.3%) and 'Toy Poodle' (14.1%). "
    "All inference was performed on the Snapdragon CPU in FP32 precision."
)


# =========================================================================
# PAGE 4: Part 3 - Android App
# =========================================================================
pdf.add_page()

pdf.section_title("5. Part 3: Android Application Development")
pdf.body(
    "With the model verified via CLI, we transformed Qualcomm's outdated sample application into a "
    "clean, consumer-grade Android app that anyone can use without engineering knowledge."
)

pdf.sub_heading("5.1 Gradle & Build System Migration")
pdf.body(
    "The original Qualcomm sample app used severely outdated build tools. We upgraded the Android "
    "Gradle Plugin (AGP) from legacy version 4.2.2 to 7.4.2 to compile correctly in modern Android Studio."
)

pdf.sub_heading("5.2 Offline Model Bundling")
pdf.body(
    "We packed the model_float.dlc file and the 1,000-class ImageNet text labels directly inside "
    "the APK's res/raw resource directory. On first launch, an internal Android Service "
    "(ModelExtractionService) extracts these files into the device's internal storage. This ensures "
    "the app works 100% offline without any laptop or internet connection."
)

pdf.sub_heading("5.3 UI Overhaul")
pdf.body(
    "The default SDK UI was a complex engineering dashboard filled with hardware dropdowns, latency "
    "metrics, and diagnostic text. We completely gutted the XML layout and replaced it with a "
    "minimalist one-page design: a single large 'TAKE PHOTO FROM GALLERY' button, an image preview, "
    "and a result text view."
)

pdf.sub_heading("5.4 Gallery Integration")
pdf.body(
    "Instead of using hardcoded sample images, we wrote custom Java code using Android's native "
    "Intent.ACTION_PICK API so users can select real photos from their phone's gallery for classification."
)

pdf.sub_heading("5.5 Auto-Boot System")
pdf.body(
    "Bypassed the app's Model Catalogue selection screen by intercepting the 'displayModels' Java callback "
    "and automatically selecting the inception_v3 model. A 500ms postDelayed Runnable in onStart() "
    "silently warms up the AI accelerator before the user interacts with the screen."
)

pdf.sub_heading("5.6 Critical Bug Fixes (4 Bugs Resolved)")
pdf.ln(1)

pdf.key_value("Bug 1 - 4K Image Crash", "Feeding a high-resolution gallery photo to SNPE caused a C++ "
              "segmentation fault. Fixed by implementing Bitmap.createScaledBitmap(bitmap, 224, 224, true) "
              "to dynamically resize any photo to the exact 224x224x3 tensor dimensions.")

pdf.key_value("Bug 2 - Null Processor Crash", "Hiding the UI dropdown spinners in XML caused them to pass "
              "NULL to the SNPE builder instead of a valid hardware target. Fixed by stripping the Java UI "
              "listeners entirely and hardcoding mRuntime = NeuralNetwork.Runtime.CPU in the Controller backend.")

pdf.key_value("Bug 3 - Memory Leak on Gallery Open", "Opening the Gallery triggered Android's onStop() "
              "event. The original code aggressively called mNeuralNetwork.release() during onStop(), "
              "destroying the loaded model. Fixed by removing the destruction code from onViewDetached(), "
              "allowing the neural network to persist in background memory.")

pdf.key_value("Bug 4 - Auto-Reload Screen Wipe", "Returning from the Gallery re-triggered the auto-boot "
              "Runnable in onStart(), which wiped the prediction off screen 500ms after it was made. "
              "Fixed by implementing a boolean flag (mHasAutoLoaded) to ensure initialization runs only once "
              "during a cold start.")


# =========================================================================
# PAGE 5: Part 4 & 5
# =========================================================================
pdf.add_page()

pdf.section_title("6. Part 4: Visualization Dashboard")
pdf.body(
    "We built a premium web-based dashboard to visually present the AI's inference results. "
    "This dashboard is served directly to the QIDK board's screen via ADB port tunneling."
)

pdf.sub_heading("6.1 How It Works")
pdf.bullet("The inference script (test_real_image_on_qidk.py) automatically generates a styled HTML page "
           "after every inference run")
pdf.bullet("A local Python HTTP server is launched, and 'adb reverse' tunnels the port to the board")
pdf.bullet("The QIDK's Android browser navigates to the dashboard URL")
pdf.bullet("The dashboard displays: input image, execution hardware (CPU), pipeline latency, and Top-5 "
           "predictions with animated Softmax confidence bars")

pdf.sub_heading("6.2 Design")
pdf.body(
    "The dashboard uses a glassmorphism design with gradient backgrounds, animated confidence bars "
    "(CSS transitions), Google Fonts (Outfit), and a dark theme. It clearly labels the execution "
    "hardware as 'Snapdragon CPU' to accurately reflect the runtime target."
)

pdf.ln(5)
pdf.section_title("7. Part 5: Documentation & Reports")
pdf.body(
    "Comprehensive technical documentation was created covering every phase of the project."
)
pdf.bullet("project_context.md - Master technical log documenting all 4 development phases, "
           "including detailed bug descriptions and fixes")
pdf.bullet("recap.md - Quick-reference summary of all accomplishments")
pdf.bullet("QIDK_Deployment_Report.pdf - This formal report")
pdf.bullet("ESW/ - Lab reference materials, QIDK hardware overview documents, and project timeline")


# =========================================================================
# PAGE 6: Summary Table & Conclusion
# =========================================================================
pdf.add_page()

pdf.section_title("8. Technology Stack Summary")
pdf.ln(2)

# Table
pdf.set_font("helvetica", "B", 10)
pdf.set_fill_color(25, 60, 120)
pdf.set_text_color(255, 255, 255)
col_w = [55, 125]
headers = ["Component", "Details"]
for i, h in enumerate(headers):
    pdf.cell(col_w[i], 8, f"  {h}", border=1, fill=True)
pdf.ln()

pdf.set_text_color(0, 0, 0)
rows = [
    ("Target Hardware", "Snapdragon CPU (FP32 precision)"),
    ("Board", "Qualcomm Innovation Development Kit (QIDK)"),
    ("AI Runtime", "SNPE (Snapdragon Neural Processing Engine)"),
    ("Model Format", "DLC (Deep Learning Container) - FP32"),
    ("Model Architecture", "ResNet-18 / Inception V3 (1,000-class ImageNet)"),
    ("Conversion Tool", "snpe-onnx-to-dlc (inside QAIRT Docker)"),
    ("Android Build", "AGP 7.4.2, Java, SNPE Android SDK"),
    ("Inference Mode", "Fully offline, on-device"),
    ("Image Input", "Android Gallery (Intent.ACTION_PICK)"),
    ("Preprocessing", "224x224 resize, ImageNet normalization, HWC->CHW"),
    ("Dashboard", "HTML/CSS/JS with glassmorphism, served via ADB tunnel"),
]

for i, (k, v) in enumerate(rows):
    pdf.set_font("helvetica", "B", 9)
    if i % 2 == 0:
        pdf.set_fill_color(240, 245, 255)
    else:
        pdf.set_fill_color(255, 255, 255)
    pdf.cell(col_w[0], 7, f"  {k}", border=1, fill=True)
    pdf.set_font("helvetica", "", 9)
    pdf.cell(col_w[1], 7, f"  {v}", border=1, fill=True)
    pdf.ln()

pdf.ln(8)
pdf.section_title("9. Conclusion")
pdf.body(
    "This project demonstrates a complete edge AI deployment pipeline: from converting a PyTorch model "
    "through Qualcomm's QAIRT toolchain, to verifying inference via command line, to building a polished "
    "standalone Android application."
)
pdf.body(
    "The application runs entirely on the QIDK board's Snapdragon CPU in FP32 precision, executing "
    "1,000-class image classification in real-time. While the NPU (Hexagon DSP) and GPU are available "
    "on the hardware, we deliberately chose the CPU to guarantee prediction accuracy after observing "
    "significant quality degradation with INT8 quantization."
)
pdf.body(
    "The pipeline is designed to be hardware-flexible: switching from CPU to GPU or NPU requires "
    "only a single-line flag change, making it straightforward to re-target when improved quantization "
    "techniques become available."
)


# Save
output_path = "QIDK_Deployment_Report.pdf"
pdf.output(output_path)
print(f"PDF generated successfully: {output_path}")
