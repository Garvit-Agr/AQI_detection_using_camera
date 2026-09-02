from pptx import Presentation
from pptx.util import Inches, Pt
from pptx.enum.text import PP_ALIGN

prs = Presentation('ESW_Lab_Template (1).pptx')

# --- Slide 0: Title Slide ---
s0 = prs.slides[0]
s0.shapes[1].text_frame.text = "Camera-Based AQI Estimation Using\nCNN & Vision Transformers on QIDK"
s0.shapes[2].text_frame.text = "PrimeTeam | Garvit Agrawal, Pranay Mehtta, Parv Jain, Sanath Hegde\nProject 12: Evaluation of AQI Estimation Algorithms"
s0.shapes[3].text_frame.text = "Prof: Sachin Chaudhari                    TA: Ansh"

# --- Slide 1: Problem Statement ---
s1 = prs.slides[1]
tf1 = s1.shapes[2].text_frame
tf1.clear()
bullets_1 = [
    "Evaluate camera-based Air Quality Index (AQI) estimation algorithms.",
    "Implement and compare CNN-based and Transformer-based AQI frameworks.",
    "Deploy and benchmark both models entirely offline on Qualcomm QIDK hardware.",
    "Compare performance, accuracy, efficiency, and robustness on the edge.",
    "Evaluate trade-offs between the two frameworks for practical deployment."
]
for text in bullets_1:
    p = tf1.add_paragraph()
    p.text = text
    p.level = 0
    p.font.size = Pt(20)

# --- Slide 2: Motivation ---
s2 = prs.slides[2]
tf2 = s2.shapes[2].text_frame
tf2.clear()

p = tf2.add_paragraph()
p.text = "Why is this important?"
p.font.bold = True
p.font.size = Pt(20)

for text in [
    "Air pollution is a major global health risk, but monitoring coverage is limited.",
    "Sensor-based AQI stations are expensive, need frequent maintenance, and can't scale."
]:
    p = tf2.add_paragraph()
    p.text = text
    p.level = 1
    p.font.size = Pt(18)

p = tf2.add_paragraph()
p.text = "The Opportunity:"
p.font.bold = True
p.font.size = Pt(20)
p.space_before = Pt(10)

for text in [
    "Cameras are already everywhere — traffic cams, surveillance, smartphones.",
    "Deep learning can estimate AQI directly from images (haze, smog, visibility).",
    "Edge devices like QIDK enable real-time, offline, on-device monitoring.",
    "Vastly cheaper and more scalable than deploying physical sensor stations."
]:
    p = tf2.add_paragraph()
    p.text = text
    p.level = 1
    p.font.size = Pt(18)


# --- Slide 3: Proposed Solution ---
s3 = prs.slides[3]
# Find the body shape (it's often index 2, but let's safely find the first empty text frame after title)
body_idx = 2
if len(s3.shapes) > 2 and not s3.shapes[2].has_text_frame:
    body_idx = 1 # Fallback if needed, though index 2 is Text 2 based on your dump

# Wait, slide 3 dump: Shape 0, Shape 1 (Title), Shape 2 (Footer). There is no body placeholder!
# Let's add a textbox manually for Slide 3
txBox3 = s3.shapes.add_textbox(Inches(0.5), Inches(1.5), Inches(9), Inches(5))
tf3 = txBox3.text_frame

p = tf3.add_paragraph()
p.text = "We are comparing two deep learning approaches for on-device AQI estimation:"
p.font.size = Pt(20)

bullets_3 = [
    "CNN Framework: Learns local patterns (edges, textures). Generally faster inference on edge hardware and works well with smaller datasets.",
    "Transformer Framework: Uses self-attention to capture global image context. Slower, but potentially more accurate for complex scenes.",
    "Unified Deployment Pipeline: Train Model → Export to ONNX → Compile to Qualcomm DLC format → Benchmark on QIDK (CPU vs NPU)."
]
for text in bullets_3:
    p = tf3.add_paragraph()
    p.text = text
    p.level = 1
    p.font.size = Pt(18)


# --- Slide 4: Timeline & Deliverables ---
s4 = prs.slides[4]
# Slide 4 has weird shapes. Let's add a clear textbox to avoid messing with existing broken shapes.
txBox4 = s4.shapes.add_textbox(Inches(0.5), Inches(1.5), Inches(9), Inches(5))
tf4 = txBox4.text_frame

p = tf4.add_paragraph()
p.text = "August — Setup & Foundation"
p.font.bold = True
p.font.size = Pt(20)
for text in ["Set up QIDK development environment and build data pipeline.", "Train baseline CNN model."]:
    p = tf4.add_paragraph()
    p.text = text
    p.level = 1
    p.font.size = Pt(16)

p = tf4.add_paragraph()
p.text = "September — Model Development & Optimization"
p.font.bold = True
p.font.size = Pt(20)
for text in ["Fine-tune Transformers, export to ONNX/DLC.", "Evaluate FP32 vs INT8 quantization on QIDK hardware."]:
    p = tf4.add_paragraph()
    p.text = text
    p.level = 1
    p.font.size = Pt(16)

p = tf4.add_paragraph()
p.text = "October — Benchmarking, Analysis & Report"
p.font.bold = True
p.font.size = Pt(20)
for text in ["Run hardware profiling (latency, memory, power).", "Compile final benchmark results and project report."]:
    p = tf4.add_paragraph()
    p.text = text
    p.level = 1
    p.font.size = Pt(16)

# --- Slide 5: Weekly Update – 13/08/2026 ---
s5 = prs.slides[5]
txBox5 = s5.shapes.add_textbox(Inches(0.5), Inches(1.5), Inches(9), Inches(5))
tf5 = txBox5.text_frame
bullets_5 = [
    "Successfully configured the Qualcomm AI Engine Direct (QAIRT) Docker environment.",
    "Verified the PyTorch to ONNX conversion pipeline for baseline vision models.",
    "Established ADB (Android Debug Bridge) connection to the QIDK board.",
    "Successfully bypassed Android restrictions to grant root and SELinux permissions for NPU access."
]
for text in bullets_5:
    p = tf5.add_paragraph()
    p.text = text
    p.level = 0
    p.font.size = Pt(20)


# --- Slide 6: Weekly Update – 20/08/2026 ---
s6 = prs.slides[6]
txBox6 = s6.shapes.add_textbox(Inches(0.5), Inches(1.5), Inches(9), Inches(5))
tf6 = txBox6.text_frame
bullets_6 = [
    "Successfully achieved End-to-End Edge AI Baseline Deployment.",
    "Compiled ResNet-18 FP32 model and ran terminal-based inference directly on the Snapdragon CPU.",
    "Re-engineered the legacy Qualcomm SDK into a minimalist, offline Android App with Gallery integration.",
    "Resolved 4 critical Android bugs (memory leaks, 4K tensor scaling crashes, null processor targets).",
    "Built a premium HTML visualization dashboard to view predictions directly on the QIDK screen."
]
for text in bullets_6:
    p = tf6.add_paragraph()
    p.text = text
    p.level = 0
    p.font.size = Pt(20)

prs.save('Part5_Documentation_and_Reports/ESW/ESW_Lab_Template_Filled_Final.pptx')
print("Successfully generated final presentation!")
