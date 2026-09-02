# Master Project Plan: Project 12: Evaluation of AQI Estimation Algorithms
* **Faculty Guide**: Sachin Chaudhari
* **TA**: Ansh
* **Team Size**: 4 Members
* **Duration**: 8 Weeks Core Timeline (August – October)
* **Effort**: 7-8 Hours/Week per Member

---

## 1. Project Context & Overview
### Context (from Slide):
There are several issues in sensor-based air pollution monitoring: failures, maintenance, scalability. To overcome that, we have designed camera-based air pollution estimation algorithms.

### Project Overview (from Slide):
*   **Implement and Compare** Transformer-based and CNN-based AQI Estimation Frameworks using on QIDK.
*   **Compare** model performance, metrics, efficiency, and robustness across multiple test cases.
*   **Evaluate** the two frameworks and analyze the trade-offs between them.
*   **Benchmark** the results on the provided dataset.
*   **Evaluation** can include ablation as well as deployment-oriented analysis, including practical challenges.

---

## 2. Team Structure & Roles
Every member must have **meaningful work every single week**. Roles are designed so no one is idle.

### Member 1 — Data Pipeline + Evaluation & Analysis Lead
*   **Why this role exists:** The dataset doesn't just "arrive ready." Someone must clean, split, augment, and organize it. But more importantly, after the models are trained, someone must write all the comparison scripts, generate benchmark tables, and run ablation studies. That is Member 1's second job.
*   **Week-by-week summary:**
    *   **W1:** Download dataset, run Exploratory Data Analysis (EDA) — plot AQI distribution, check image resolutions, identify corrupted/missing files.
    *   **W2:** Build the PyTorch `Dataset` class, implement image resizing + normalization, create proper Train/Validation/Test splits.
    *   **W3:** Implement data augmentations (flips, color jitter, random crops) that both models will share.
    *   **W4:** Create a harder "robustness" test split — hand-pick images from fog, rain, sunset, and nighttime conditions.
    *   **W5:** Write evaluation scripts: compute R², MAE, RMSE, and generate predicted-vs-actual scatter plots for both models.
    *   **W6:** Prepare a calibration dataset (100-200 images) needed for model quantization.
    *   **W7:** Run ablation studies — test how accuracy changes when you remove augmentations, change image size, etc. Build the final comparison tables.
    *   **W8:** Write the data, evaluation, and results sections of the final report.

### Member 2 — CNN Model Developer (YOU / Beginner)
*   **Why this role exists:** CNNs are the best starting point for a beginner. The code is straightforward, and you will learn all the fundamentals of deep learning by building one from scratch.
*   **Week-by-week summary:**
    *   **W1:** Set up PyTorch environment, learn Git basics, run a basic image-loading script. **Study:** Intro to ML & Tensors.
    *   **W2:** Build a simple baseline — extract basic image features (mean brightness, contrast) and regress to AQI using Scikit-Learn. **Study:** Loss functions & gradient descent.
    *   **W3:** Build and train a pre-trained ResNet-50 model — replace the final layer with a single regression output. **Study:** How CNNs work.
    *   **W4:** Evaluate CNN results — plot loss curves, predicted vs. actual AQI, analyze failure cases. **Study:** Transfer learning.
    *   **W5:** Try alternative CNN backbones (MobileNet-V3, EfficientNet-B0) and compare which gives the best accuracy. **Study:** Overfitting & regularization.
    *   **W6:** Help Member 4 test CNN accuracy after quantization (does INT8 hurt the predictions?). **Study:** Quantization basics.
    *   **W7:** Implement Grad-CAM on the CNN to visualize which image regions the model looks at. **Study:** Explainable AI.
    *   **W8:** Write the CNN methodology, results, and Grad-CAM analysis sections of the final report.

### Member 3 — Transformer Model Developer (Advanced ML)
*   **Why this role exists:** Transformers are a newer, more complex architecture. This member should ideally have some prior ML experience.
*   **Week-by-week summary:**
    *   **W1:** Literature review — read 2-3 papers on Vision Transformers (ViT) for image regression tasks. Identify which pre-trained model to use.
    *   **W2:** Write the shared training loop script (`train.py`) that both CNN and Transformer will use (same optimizer, same logging, same validation step).
    *   **W3:** Help debug Member 2's CNN code. Set up experiment tracking (Weights & Biases or TensorBoard) for the whole team.
    *   **W4:** Build and train the Vision Transformer (ViT) model using the `timm` library. Adapt the classification head for regression.
    *   **W5:** Fine-tune the Transformer — experiment with learning rate, AdamW optimizer, weight decay, and dropout to reduce overfitting.
    *   **W6:** Debug Transformer-specific quantization issues (attention layers are notoriously hard to quantize without accuracy loss).
    *   **W7:** Extract and visualize self-attention maps from the Transformer to show which image regions it focuses on.
    *   **W8:** Write the Transformer methodology, results, and attention visualization sections of the final report.

### Member 4 — Infrastructure + QIDK Deployment Engineer
*   **Why this role exists:** Someone must handle all the tooling, model export pipelines, and hardware deployment. But since QIDK work only starts in Week 6, this member has critical **infrastructure and support work** during Weeks 1-5.
*   **Week-by-week summary:**
    *   **W1:** Set up the shared GitHub repo (branching rules, `.gitignore`, folder structure, README template). Read the QIDK documentation.
    *   **W2:** Test the ONNX export pipeline — take a dummy PyTorch model, export it to ONNX, verify it runs correctly. Learn the Qualcomm Neural Processing SDK basics.
    *   **W3:** Write model profiling scripts — count parameters, model file size (MB), and FLOPs for any given model. These scripts will be used for both CNN and Transformer.
    *   **W4:** Study the quantization workflow (FP32 → FP16 → INT8) end-to-end. Do a dry-run with a small dummy model on the Qualcomm SDK converter.
    *   **W5:** Export the real trained CNN and Transformer models to ONNX and compile them to Qualcomm `.dlc` format. Fix any conversion errors.
    *   **W6:** Deploy both quantized models on the QIDK board. Verify that on-device predictions match laptop predictions.
    *   **W7:** Run hardware profiling on QIDK — measure inference latency (ms), memory usage (MB), and power consumption for all model variants (FP32/FP16/INT8 × CNN/Transformer).
    *   **W8:** Compile the final benchmark tables, write the deployment analysis section, and record the video demo of models running on the QIDK.

---

## 3. Detailed 8-Week Timeline (7-8 Hours/Week)

```mermaid
gantt
    title ESW AQI Estimation Project Roadmap
    dateFormat  W
    axisFormat Week %V
    section Setup & Data
    Environment Setup & Git     :active, w1, 0, 1w
    Data Pipeline & Loader      : w2, after w1, 1w
    section Model Development
    CNN & Transformer Baselines : w3, after w2, 2w
    Hyperparameter Tuning & Fine-tuning : w5, after w3, 1w
    section Edge Deployment
    QIDK Quantization & Setup   : w6, after w5, 1w
    Benchmarking & Interpretability : w7, after w6, 1w
    section Finalization
    Report & Video Demo         : w8, after w7, 1w
```

### Week 1: Project Initiation & Groundwork
*   **Team Objective:** Setup development environment, explore the provided dataset, and establish team workflows.
*   **Task Division (7-8 hours):**
    *   **Member 1 (Data):** Download the dataset. Analyze the distribution of target AQI values, number of images, resolution, and class balance (if categorized). (7 hrs)
    *   **Member 2 (Beginner / CNN):** Set up PyTorch, learn Git basics, set up virtual environment, and run a basic PyTorch image-loading script. (8 hrs)
    *   **Member 3 (Transformer):** Perform a literature review on Vision Transformers (ViT) for regression. Identify a suitable pre-trained model (e.g., `vit_base_patch16_224`). (7 hrs)
    *   **Member 4 (Deployment):** Read the QIDK documentation. Verify SDK requirements (Qualcomm Neural Processing SDK / SNPE) and establish connection to the hardware board. (8 hrs)
*   **Weekly Deliverable:** Shared Git repository with a working environment file (`environment.yml` or `requirements.txt`) and basic dataset statistics report.

### Week 2: Data Pipeline & Baseline Linear Regression
*   **Team Objective:** Construct a robust, reproducible data loader and build a statistical baseline model.
*   **Task Division (7-8 hours):**
    *   **Member 1 (Data):** Write a PyTorch custom `Dataset` class. Implement standard normalization and image resizing to $224 \times 224$ pixels. (8 hrs)
    *   **Member 2 (Beginner / CNN):** Implement a simple statistical baseline using image features (e.g., mean pixel intensity, contrast, and color channel histograms) regressed to AQI via Scikit-Learn. (7 hrs)
    *   **Member 3 (Transformer):** Implement the skeleton of the main training loop in PyTorch, incorporating standard optimizer (Adam) and loss function (Mean Squared Error). (7 hrs)
    *   **Member 4 (Deployment):** Test the ONNX export pipeline. Take a dummy PyTorch model, export it to ONNX format, and run the Qualcomm SDK converter to verify compatibility. (8 hrs)
*   **Weekly Deliverable:** A functional `dataset.py` file and an baseline $R^2$ score using simple pixel stats to compare future deep learning models against.

### Week 3: Convolutional Neural Network (CNN) Implementation
*   **Team Objective:** Implement and train a standard CNN baseline (e.g., ResNet-50 or MobileNet-V3) for AQI regression.
*   **Task Division (7-8 hours):**
    *   **Member 1 (Data):** Implement standard spatial augmentations (Random Horizontal Flip, Color Jitter, Random Crop) to prevent overfitting. (7 hrs)
    *   **Member 2 (Beginner / CNN):** Write the ResNet-50 model definition in PyTorch. Modify the final fully connected (FC) layer to output a single continuous scalar (the predicted AQI). Write the training/validation step. (8 hrs)
    *   **Member 3 (Transformer):** Assist Member 2 in debug/reviewing the CNN training loop. Set up Weights & Biases (W&B) or TensorBoard for real-time loss tracking. (7 hrs)
    *   **Member 4 (Deployment):** Set up scripts to profile the model size (parameters, disk footprint) and floating-point operations (FLOPs). (7 hrs)
*   **Weekly Deliverable:** A trained CNN baseline model. TensorBoard log files showing the training and validation MSE/MAE loss curve.

### Week 4: Vision Transformer (ViT) Implementation
*   **Team Objective:** Implement and train the Vision Transformer (ViT) model on the same dataset.
*   **Task Division (7-8 hours):**
    *   **Member 1 (Data):** Prepare a separate test split containing challenging samples (extreme lighting, rainy days, low exposure) to evaluate model robustness later. (7 hrs)
    *   **Member 2 (Beginner / CNN):** Run evaluations on the trained CNN model. Document prediction errors and plot predicted vs. actual AQI scatter plots. (8 hrs)
    *   **Member 3 (Transformer):** Implement the Vision Transformer model (using `timm` or `huggingface` library). Adapt the classification head for regression. Train the ViT model. (8 hrs)
    *   **Member 4 (Deployment):** Study model quantization procedures (PTQ vs. QAT) supported by the Qualcomm Neural Processing SDK. (7 hrs)
*   **Weekly Deliverable:** A trained ViT model with training/validation loss curves logged. Initial comparative table of CNN vs. Transformer validation metrics.

### Week 5: Hyperparameter Tuning & Model Refinement
*   **Team Objective:** Optimize performance of both architectures via fine-tuning, learning rate scheduling, and regularization.
*   **Task Division (7-8 hours):**
    *   **Member 1 (Data):** Set up a cross-validation script or create stratified splits based on AQI categories (e.g., Good, Moderate, Poor, Hazardous). (7 hrs)
    *   **Member 2 (Beginner / CNN):** Experiment with different pre-trained backbones (e.g., MobileNet-V3-Large for edge efficiency, EfficientNet-B0 for accuracy). (8 hrs)
    *   **Member 3 (Transformer):** Fine-tune learning rates, experiment with AdamW optimizer, weight decay, and dropout rates to reduce Transformer overfitting. (8 hrs)
    *   **Member 4 (Deployment):** Work on exporting both optimized models to ONNX and compiling them to Qualcomm Deep Learning Container (.dlc) formats. (7 hrs)
*   **Weekly Deliverable:** Optimized CNN and Transformer weights. Summary report of parameter search experiments (showing the impact of different hyperparameter choices).

### Week 6: Model Quantization & QIDK Environment Deployment
*   **Team Objective:** Convert and optimize models for the QIDK hardware platform, performing on-device test runs.
*   **Task Division (7-8 hours):**
    *   **Member 1 (Data):** Prepare a calibration dataset (a small subset of 100-200 representative images) required for Post-Training Quantization (PTQ). (7 hrs)
    *   **Member 2 (Beginner / CNN):** Write evaluation scripts that run on the target hardware to check model accuracy degradation post-quantization. (7 hrs)
    *   **Member 3 (Transformer):** Investigate Transformer-specific quantization challenges (e.g., quantizing attention layers often causes degradation) and fix conversion errors. (8 hrs)
    *   **Member 4 (Deployment):** Deploy and run quantized CNN and Transformer models on the QIDK board using the Qualcomm Neural Processing SDK. Verify correctness of on-device predictions. (8 hrs)
*   **Weekly Deliverable:** Quantized `.dlc` model files (FP16 and INT8) successfully executing on the QIDK platform.

### Week 7: On-Device Benchmarking & Interpretability (Grad-CAM/Attention Maps)
*   **Team Objective:** Measure hardware-specific performance metrics on QIDK and visualize model decision-making logic.
*   **Task Division (7-8 hours):**
    *   **Member 1 (Data):** Segment the test dataset by weather (e.g., sunny, overcast, fog) and time-of-day (morning, afternoon) to evaluate model robustness. (7 hrs)
    *   **Member 2 (Beginner / CNN):** Implement Grad-CAM (Gradient-weighted Class Activation Mapping) on the CNN model to visualize which regions of the image (e.g., horizon, sky, buildings) the model looks at to estimate AQI. (8 hrs)
    *   **Member 3 (Transformer):** Extract self-attention maps from the Vision Transformer's multi-head attention layers and overlay them on test images. (8 hrs)
    *   **Member 4 (Deployment):** Run profiling scripts on the QIDK. Record: Inference Latency (ms), Memory Footprint (RAM in MB), and Power Consumption (if supported by board sensors). (7 hrs)
*   **Weekly Deliverable:** Benchmark table comparing CNN vs. Transformer on QIDK (FP32 vs. FP16 vs. INT8). Saved side-by-side images of Grad-CAM and Attention Map overlays.

### Week 8: Final Evaluation, Video Demo & Report Writing
*   **Team Objective:** Assemble all code, results, and analyses into the final project report, presentation, and video demo.
*   **Task Division (7-8 hours):**
    *   **Member 1 & 4:** Compile the benchmarking results, write the deployment analysis section, and document the hardware limitations of QIDK. (7 hrs)
    *   **Member 2 & 3 (ML Developers):** Write the methodology, model details, validation metrics, and interpretability findings. Produce final visualization plots. (8 hrs)
    *   **Team:** Record a high-quality 2-3 minute video demonstration of the models running on the QIDK platform estimating AQI from sample photos. (3 hrs)
*   **Weekly Deliverable:** Final Project Report, Presentation Slides, clean GitHub repository with README, and Demo Video.

---

## 4. Individual Weekly Plans (Learn + Implement) — One Table Per Member

Each table shows: what to **📺 Learn** (videos/tutorials) and what to **🛠️ Implement** (project task) that week. Budget: **3-4 hrs learning + 4 hrs implementation = 7-8 hrs/week**.

---

### 📋 Member 1 — Data Pipeline + Evaluation & Analysis Lead

| Week | 📺 What to Learn (Watch/Read) | 🛠️ What to Implement (Project Task) |
|:---|:---|:---|
| **W1** | • [Krish Naik — Complete EDA using Python](https://www.youtube.com/watch?v=fHFOANOHwh8) (45 min)<br>• [Corey Schafer — Matplotlib Tutorial](https://www.youtube.com/watch?v=UO98lJQ3QGI) (30 min)<br>• [Pandas in 10 minutes (official docs)](https://pandas.pydata.org/docs/user_guide/10min.html) | Download dataset. Plot AQI value distribution (histogram), check image resolutions, count images per AQI category, identify corrupted/missing files. Produce a 1-page EDA report. |
| **W2** | • [Aladdin Persson — PyTorch Custom Dataset](https://www.youtube.com/watch?v=ZoZHd0Zm3RY) (16 min)<br>• [PyTorch Data Loading Tutorial (official)](https://pytorch.org/tutorials/beginner/data_loading_tutorial.html)<br>• [StatQuest — Train/Test Split](https://www.youtube.com/watch?v=fwY4Qb7OCIo) (12 min) | Build the PyTorch `Dataset` class (`dataset.py`). Implement image resizing to 224×224, normalization using ImageNet mean/std. Create Train (70%) / Val (15%) / Test (15%) splits. |
| **W3** | • [PyTorch Transforms Tutorial (official)](https://pytorch.org/vision/stable/transforms.html)<br>• [DigitalSreeni — Image Augmentation in PyTorch](https://www.youtube.com/watch?v=2pQOWMBSQEs) (20 min) | Implement data augmentations: RandomHorizontalFlip, ColorJitter, RandomRotation(±10°), RandomResizedCrop. Make these configurable so both CNN and Transformer teams can use them. |
| **W4** | • [Sentdex — Handling Imbalanced Datasets](https://www.youtube.com/watch?v=4lEIhmvW_E8) (18 min)<br>• Read about AQI categories: Good (0-50), Moderate (51-100), Unhealthy (101-200), Hazardous (201+) | Create a harder "robustness" test split. Manually tag or filter images by conditions: fog, rain, sunset, nighttime, bright noon. This split will be used in Week 7 to test model robustness. |
| **W5** | • [StatQuest — R-Squared Explained](https://www.youtube.com/watch?v=2AQKmw14mHM) (12 min)<br>• [StatQuest — MAE vs RMSE](https://www.youtube.com/watch?v=zryLGLsdmzo) (8 min)<br>• [Weights & Biases — Intro to W&B](https://www.youtube.com/watch?v=9zrmUIkfmYo) (5 min) | Write `evaluate.py`: compute R², MAE, RMSE for any model. Generate predicted-vs-actual scatter plots. Run evaluation on both CNN and Transformer models and compare results in a summary table. |
| **W6** | • [TinyML Talks — Intro to Quantization](https://www.youtube.com/watch?v=0VdNflU08yA) (30 min) — understand what calibration data is<br>• [PyTorch Quantization Docs — calibration section](https://pytorch.org/docs/stable/quantization.html) | Prepare a calibration dataset: select 100-200 representative images spanning all AQI ranges. Save file paths in a JSON/CSV for Member 4 to use during quantization. |
| **W7** | • [Yannic Kilcher — Ablation Studies Explained](https://www.youtube.com/watch?v=MfIjxPh6Pys) (15 min)<br>• [MIT — How to Read a Research Paper](https://www.youtube.com/watch?v=SHTOI0KtZnU) (10 min) | Run ablation studies: (1) accuracy at image size 128 vs 224 vs 320, (2) with vs without augmentations, (3) with vs without fine-tuning. Build the **final CNN vs Transformer comparison table** with all metrics. |
| **W8** | • [MIT — How to Write a Research Paper](https://www.youtube.com/watch?v=1AYxMbYZQ1Y) (45 min) | Write the Data, Evaluation, Results, and Ablation sections of the final report. Create all tables and figures for the presentation slides. |

---

### 📋 Member 2 — CNN Model Developer (YOU / Beginner)

| Week | 📺 What to Learn (Watch/Read) | 🛠️ What to Implement (Project Task) |
|:---|:---|:---|
| **W1** | • [3Blue1Brown — But what is a Neural Network?](https://www.youtube.com/watch?v=aircAruvnKk) (19 min)<br>• [3Blue1Brown — Gradient descent, how neural networks learn](https://www.youtube.com/watch?v=IHZwWFHWa-w) (21 min)<br>• [freeCodeCamp — PyTorch for Deep Learning (0:00-1:00:00)](https://www.youtube.com/watch?v=V_xro1bcAuA)<br>• [PyTorch Quickstart Tutorial (official)](https://pytorch.org/tutorials/beginner/basics/quickstart_tutorial.html) | Install Python, PyTorch, Git. Set up virtual environment. Run a basic script: load an image from the dataset using PIL, convert to tensor, print shape `(C, H, W)`. Push first commit to team repo. |
| **W2** | • [StatQuest — Linear Regression Clearly Explained](https://www.youtube.com/watch?v=7ArmBVF2dCs) (27 min)<br>• [StatQuest — Gradient Descent Step-by-Step](https://www.youtube.com/watch?v=sDv4f4y2SB8) (24 min)<br>• [Patrick Loeber — PyTorch Training Pipeline](https://www.youtube.com/watch?v=VVDHU_TWwUg) (14 min)<br>• [Patrick Loeber — PyTorch Linear Regression](https://www.youtube.com/watch?v=YAJ5XBwlN4o) (11 min) | Build a simple baseline: extract basic image features (mean brightness, contrast per channel) using numpy, and regress them to AQI using Scikit-Learn's `LinearRegression`. Record the baseline R² score. |
| **W3** | • [3Blue1Brown — But what is a convolution?](https://www.youtube.com/watch?v=KuXjwB4LzSA) (23 min)<br>• [StatQuest — CNNs Clearly Explained](https://www.youtube.com/watch?v=HGwBXDKFk9I) (18 min)<br>• [Aladdin Persson — PyTorch CNN on CIFAR-10](https://www.youtube.com/watch?v=wnK3uWv_WkU) (18 min)<br>• [Computerphile — How CNNs Work](https://www.youtube.com/watch?v=JB8T_zN7ZC0) (12 min) | Write `cnn.py`: Load pre-trained ResNet-50, replace final FC layer with `nn.Linear(2048, 1)`. Write training loop (forward → MSE loss → backward → optimizer step). Train for 20 epochs. Log loss to TensorBoard. |
| **W4** | • [Krish Naik — Transfer Learning Explained](https://www.youtube.com/watch?v=BqqfQnyjmgg) (15 min)<br>• [Aladdin Persson — Transfer Learning in PyTorch](https://www.youtube.com/watch?v=qaDe0qQZ5AQ) (21 min)<br>• [PyTorch Transfer Learning Tutorial (official)](https://pytorch.org/tutorials/beginner/transfer_learning_tutorial.html) | Evaluate trained CNN: plot predicted vs actual AQI scatter plot, compute R²/MAE/RMSE on validation set. Identify worst predictions — which images does the CNN get most wrong? Document failure cases. |
| **W5** | • [StatQuest — Bias and Variance](https://www.youtube.com/watch?v=EuBBz3bI-aA) (7 min)<br>• [StatQuest — Regularization (L2)](https://www.youtube.com/watch?v=Q81RR3Y5dia) (21 min)<br>• [Aladdin Persson — PyTorch LR Scheduler](https://www.youtube.com/watch?v=DE20WJLkE9M) (10 min) | Try alternative backbones: train MobileNet-V3-Large and EfficientNet-B0 on same data. Compare all 3 CNNs (ResNet, MobileNet, EfficientNet) in a table: R², MAE, model size (MB), parameters. Pick the best. |
| **W6** | • [Qualcomm — What is On-Device AI?](https://www.youtube.com/watch?v=UfYMRf0x3WY) (3 min)<br>• [TinyML Talks — Intro to Quantization](https://www.youtube.com/watch?v=0VdNflU08yA) (30 min)<br>• [PyTorch Quantization Docs](https://pytorch.org/docs/stable/quantization.html) | Write a script to compare CNN accuracy before vs after quantization. Quantize best CNN to FP16 and INT8. Check: did accuracy drop? By how much? Report numbers to Member 4. |
| **W7** | • [Yannic Kilcher — Grad-CAM Explained](https://www.youtube.com/watch?v=COjUB9Izk6E) (25 min)<br>• [DigitalSreeni — Grad-CAM in Python](https://www.youtube.com/watch?v=lKuSLAiKmPE) (20 min)<br>• [pytorch-grad-cam GitHub — quickstart](https://github.com/jacobgil/pytorch-grad-cam) | Implement Grad-CAM on CNN using `pytorch-grad-cam` library. Generate heatmap overlays for 10 test images. Verify: does model focus on sky/haze (correct) or buildings/trees (incorrect)? Save all visualizations. |
| **W8** | • [MIT — How to Write a Research Paper](https://www.youtube.com/watch?v=1AYxMbYZQ1Y) (45 min)<br>• [Patrick Loeber — Structure ML Projects](https://www.youtube.com/watch?v=HQ_3KVFIM2U) (12 min) | Write CNN Methodology, CNN Results, and Grad-CAM Analysis sections of the report. Add docstrings to all code files. Clean up `cnn.py` for final GitHub submission. |

---

### 📋 Member 3 — Transformer Model Developer (Advanced ML)

| Week | 📺 What to Learn (Watch/Read) | 🛠️ What to Implement (Project Task) |
|:---|:---|:---|
| **W1** | • [Yannic Kilcher — An Image is Worth 16x16 Words (ViT)](https://www.youtube.com/watch?v=TrdevFK_am4) (30 min)<br>• [Jay Alammar — The Illustrated Transformer (blog)](https://jalammar.github.io/illustrated-transformer/)<br>• [timm library docs](https://huggingface.co/docs/timm/index) | Literature review: read 2-3 papers on Vision Transformers for image regression. Decide on pre-trained model (`vit_base_patch16_224` or `swin_tiny_patch4_window7_224`). Write 1-page summary of architecture choices. |
| **W2** | • [Patrick Loeber — PyTorch Full Course (training loop section)](https://www.youtube.com/watch?v=c36lUUr864M) (skip to training loop)<br>• [Aladdin Persson — PyTorch TensorBoard](https://www.youtube.com/watch?v=RLqsxWaQdHE) (15 min) | Write the shared `train.py` that both CNN and Transformer use. Include: configurable model input, Adam optimizer, MSE loss, train/val loop, TensorBoard logging, model checkpointing (save best weights). |
| **W3** | • [Weights & Biases — Experiment Tracking](https://www.youtube.com/watch?v=9zrmUIkfmYo) (5 min)<br>• [W&B Quickstart Docs](https://docs.wandb.ai/quickstart) | Help debug Member 2's CNN training code. Set up W&B or TensorBoard for the whole team so all experiments are tracked in one dashboard. Verify CNN trains correctly before moving to Transformer. |
| **W4** | • [Yannic Kilcher — Swin Transformer](https://www.youtube.com/watch?v=SndHALawoag) (35 min)<br>• [Aladdin Persson — Vision Transformer from Scratch](https://www.youtube.com/watch?v=ovB0ddFtzzA) (30 min)<br>• [timm — Using Pre-trained Models](https://huggingface.co/docs/timm/quickstart) | Write `transformer.py`: Load pre-trained ViT via `timm.create_model('vit_base_patch16_224', pretrained=True)`. Replace classification head with `nn.Linear(768, 1)` for regression. Train for 20 epochs. Log to TensorBoard/W&B. |
| **W5** | • [Aladdin Persson — AdamW Optimizer](https://www.youtube.com/watch?v=hMccUiJQ_QA) (10 min)<br>• [Karpathy — A Recipe for Training Neural Networks (blog)](https://karpathy.github.io/2019/04/25/recipe/) | Fine-tune Transformer: try AdamW + weight decay, cosine annealing LR scheduler, dropout tuning. If ViT overfits, try Swin Transformer instead. Compare ViT vs Swin in a table. |
| **W6** | • [Hugging Face — Optimum Quantization Guide](https://huggingface.co/docs/optimum/concept_guides/quantization)<br>• [ONNX Runtime — Quantize Transformers](https://onnxruntime.ai/docs/performance/model-optimizations/quantization.html) | Debug Transformer quantization issues. Attention layers (softmax, layer norm) often break during INT8. Work with Member 4 to find workarounds (e.g., keep attention in FP16, quantize rest to INT8). |
| **W7** | • [Yannic Kilcher — Attention is All You Need](https://www.youtube.com/watch?v=iDulhoQ2pro) (40 min)<br>• [Jacob Gil — ViT Attention Map Explainability (blog)](https://jacobgil.github.io/deeplearning/vision-transformer-explainability) | Extract self-attention maps from ViT's multi-head attention layers. Overlay attention heatmaps on 10 test images. Compare side-by-side with Member 2's Grad-CAM — do CNN and Transformer focus on same regions? |
| **W8** | • [MIT — How to Write a Research Paper](https://www.youtube.com/watch?v=1AYxMbYZQ1Y) (45 min) | Write Transformer Methodology, Transformer Results, and Attention Visualization sections. Create the CNN vs Transformer trade-off discussion section. Clean up `transformer.py` for GitHub. |

---

### 📋 Member 4 — Infrastructure + QIDK Deployment Engineer

| Week | 📺 What to Learn (Watch/Read) | 🛠️ What to Implement (Project Task) |
|:---|:---|:---|
| **W1** | • [freeCodeCamp — Git and GitHub for Beginners](https://www.youtube.com/watch?v=RGOj5yH7evk) (1 hr)<br>• [Qualcomm QIDK Overview](https://developer.qualcomm.com/hardware/qualcomm-innovators-development-kit)<br>• [QIDK GitHub Samples](https://github.com/quic/qidk) | Set up GitHub repo: create folder structure, `.gitignore` (exclude `data/`, `*.pth`, `__pycache__/`), branch protection rules, skeleton `README.md`. Read QIDK docs end-to-end and note hardware specs. |
| **W2** | • [ONNX — What is ONNX? (official intro)](https://onnx.ai/onnx/intro/)<br>• [PyTorch — Export to ONNX Tutorial (official)](https://pytorch.org/tutorials/beginner/onnx/export_simple_model_to_onnx_tutorial.html)<br>• [Qualcomm SNPE Docs](https://developer.qualcomm.com/software/qualcomm-neural-processing-sdk) | Test ONNX export pipeline: create dummy ResNet-18, export to `.onnx`, validate with `onnxruntime`, then try converting to `.dlc` using SNPE converter. Document exact commands and any errors. |
| **W3** | • [thop library — PyTorch Model Profiling](https://github.com/Lyken17/pytorch-OpCounter)<br>• Blog: Understanding FLOPs and Parameters in Neural Networks | Write `profile.py`: takes any PyTorch model and prints total parameters, trainable parameters, model size (MB), and FLOPs. Test on ResNet-50 and ViT. This script will be reused throughout the project. |
| **W4** | • [TinyML Talks — Intro to Quantization](https://www.youtube.com/watch?v=0VdNflU08yA) (30 min)<br>• [Qualcomm SNPE Model Conversion Tutorial](https://developer.qualcomm.com/software/qualcomm-neural-processing-sdk/learning-resources) | Study full quantization workflow: PyTorch → ONNX → Quantized ONNX → `.dlc`. Do a dry-run with a small dummy model. Document the exact command sequence for the team. |
| **W5** | • [ONNX Runtime Quantization Guide](https://onnxruntime.ai/docs/performance/model-optimizations/quantization.html)<br>• Re-read SNPE docs for `snpe-onnx-to-dlc` and `snpe-dlc-quantize` commands | Export **real** trained CNN and Transformer to ONNX. Convert both to `.dlc` (FP32). Create FP16 and INT8 quantized versions using SNPE tools. Fix any conversion errors. |
| **W6** | • [Qualcomm — Running Models on QIDK (official)](https://github.com/quic/qidk)<br>• [Qualcomm SNPE Benchmarking Tool Docs](https://developer.qualcomm.com/software/qualcomm-neural-processing-sdk) | Deploy all 6 model variants (CNN × FP32/FP16/INT8 + ViT × FP32/FP16/INT8) on QIDK board. Run test predictions on 10 sample images. Verify on-device predictions match laptop predictions. |
| **W7** | • [Qualcomm SNPE Profiling Docs](https://developer.qualcomm.com/software/qualcomm-neural-processing-sdk/learning-resources)<br>• Learn how to measure inference latency, peak RAM, power on QIDK | Run full hardware profiling on QIDK for all 6 variants. Record: Inference Latency (ms), Memory Footprint (MB), Model Size (MB), Power (mW if available). Build the **master benchmark comparison table**. |
| **W8** | • [How to Record a Good Demo Video](https://www.youtube.com/watch?v=ZpBAKR-n52c) (10 min) | Compile all benchmark results into final tables/charts. Write Deployment Analysis and Hardware Limitations section. Record 2-3 min video demo of models running live on the QIDK. |

---




## 5. Strategies to Make the Project Stronger and More Impressive
To make your project stand out from typical course submissions and impress the faculty and TAs:

### A. Explainable AI (XAI)
Deep learning models are often criticized for being "black boxes."
*   **Action:** Do not just report an AQI number. Show *why* the model predicted it. Generate Grad-CAM heatmaps for the CNN and self-attention visualizations for the Transformer.
*   **Impact:** If the model predicts an AQI of 250 (Poor), the heatmap should visually highlight the smog layer in the sky or the blurred horizon, proving that it is making predictions based on physical indicators of air pollution rather than background artifacts (like buildings or trees).

### B. Multi-Modal Data Fusion
Air quality is heavily influenced by meteorological parameters.
*   **Action:** Design a hybrid model. The model should take both the **image** (passed through a CNN/Transformer to extract feature vectors) and **meteorological tabular data** (temperature, humidity, wind speed, time-of-day). Concat these vectors before feeding them into the final regression head.
*   **Impact:** Including temperature and relative humidity will significantly reduce your estimation errors, as humidity affects visual haze.

### C. Robustness and Domain Adaptation Analysis
Real-world deployments face lighting, weather, and angle changes.
*   **Action:** Conduct testing under varying conditions:
    *   **Time-of-Day:** How does the model perform at sunset vs. noon?
    *   **Weather:** Does rain cause false high AQI predictions due to blur?
    *   **Artifacts:** Inject artificial noise/blur to see how much the model's accuracy drops.
*   **Impact:** Demonstrates structural and scientific rigor, showing that you understand the real-world engineering constraints of your system.

### D. Hardware-Aware Edge Profiling
Since this is an Embedded Systems Workshop (ESW), hardware-level analysis is highly valued.
*   **Action:** Profile the models on the QIDK using different levels of optimization:
    1.  Floating Point 32 (FP32) baseline.
    2.  Floating Point 16 (FP16) optimized.
    3.  Integer 8 (INT8) quantized.
*   **Compare:** Create a table tracking Accuracy ($R^2$), Inference Latency (ms), Memory Consumption (MB), and Model Size (MB) across all three levels for both CNN and Transformer models.

---

## 6. Project Management & Teamwork Guidelines

1. **Git Branching Strategy:**
   * Do not commit directly to the `main` branch.
   * Create feature branches (e.g., `feature/data-pipeline`, `feature/cnn-training`, `feature/quantization`).
   * Require at least one peer review before merging code. This keeps the whole team aligned on all code changes.

2. **Weekly Sync-up Meetings:**
   * **When:** Twice a week (e.g., Tuesday mid-week check-in, Saturday progress review).
   * **Format (15-20 mins):** What did you do? What are you blocked on? What is the plan for the next 3 days?

3. **Experiment Tracking:**
   * Use a single shared project on **Weights & Biases (W&B)** or a central **TensorBoard** server.
   * Ensure all runs are named clearly (e.g., `cnn_resnet50_lr_1e-4_augmentations`). This prevents members from duplicating training runs.

4. **Code Structure:**
   Maintain a modular, clean folder structure:
   ```text
   esw-aqi-eval/
   ├── data/                 # Raw dataset (gitignored)
   ├── src/
   │   ├── dataset.py        # Custom PyTorch Dataset/DataLoader
   │   ├── models/
   │   │   ├── cnn.py        # CNN models
   │   │   └── transformer.py# Transformer models
   │   ├── train.py          # Unified training/val loop script
   │   ├── evaluate.py       # Metrics calculation & test evaluation
   │   ├── interpret.py      # Grad-CAM & Attention maps generation
   │   └── export_dlc.sh     # Script to compile models for Qualcomm SDK
   ├── QIDK_benchmarking/    # Hardware profiling scripts run on board
   ├── requirements.txt      # Dependency list
   └── README.md             # Project overview & reproduction guide
   ```
