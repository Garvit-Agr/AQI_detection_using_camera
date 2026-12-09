# Resources and References

## Project documents

| File | What |
|---|---|
| [`dataset_links.txt`](dataset_links.txt) | Links to the TRAQID dataset |
| [`19Nov2026_Drive_Data.zip`](19Nov2026_Drive_Data.zip) | GPS, Air Node logs, alignment tables, model scans, and processing scripts, with both original video links in the included README; videos are hosted separately |
| [`gemini-AI-chat.pdf`](gemini-AI-chat.pdf) | PDF export of our Gemini AI chat; the [shared conversation](https://share.gemini.google/AGJGYElBN3WS) is also available online |
| `Research Papers/` | The papers we read (below) |

## Papers

| Paper | How we used it |
|---|---|
| *TRAQID: Traffic-Related Air Quality Image Dataset* (`Research Papers/TRAQID.pdf`) | Our training and test data: 26,678 front + rear traffic photo pairs from Hyderabad with PM2.5, weather, season and day/night. |
| *AQIFormer* (`Research Papers/AQIFormer.pdf`) | The base of our main model: two image branches and the weather fused early and read by a transformer. Their reported ~90% (GPU, own data) is in our comparison chart. |
| *AQI Estimation using Real-time Traffic Data* (`Research Papers/AQI Estimation using Real-time Traffic Data.pdf`) | Background reading on estimating AQI from traffic images. |
| `Research Papers/Research_Fest_Papers.pdf` | A collection of related papers we read for background. |

## Data sources

| Source | Used for |
|---|---|
| TRAQID (india-data.org, GitHub: omkathalkar/TRAQID) | Training, validation and test (stratified 70 / 15 / 15 split, 1,977 test pairs) |
| Our own drive, 19 Nov 2026 | Testing: two phone videos, dashcam GPS, Air Node (PM2.5 / temperature / humidity, 1 reading / s). The per-second table is in `Code/Final AQI app/tools/drive_data`; the videos are supplied separately. |
| CPCB National AQI | The six classes (Good to Severe) and how PM2.5 maps to them |
| OpenStreetMap | Map tiles for the city-map website and the route pictures |

### Original 19 November phone videos

- [Front video — shared folder](https://iiithydstudents-my.sharepoint.com/:f:/g/personal/pranay_mehtta_students_iiit_ac_in/IgCnREdmOrJ-R7SvNqukx4FvAeEiJOhRdjGMky6S02CJlIk?e=XXq2vL)
- [Rear video](https://iiithydstudents-my.sharepoint.com/:v:/g/personal/garvit_agrawal_students_iiit_ac_in/IQBjC-ywuWuNRo6cQV4RpFlJAUPORsquOmJvlh18bCcnpMM?e=Q066AM)

Download the [data ZIP](19Nov2026_Drive_Data.zip) for the accompanying measurements and timing guide. Access to the videos follows the owners' sharing permissions. The original recordings are separate from the app-ready processed video packages.

## Tools and libraries

| Tool | Organisation | Used for |
|---|---|---|
| Qualcomm AI Runtime (QAIRT / QNN) 2.47 | Qualcomm | INT8 conversion and running the models on the Hexagon NPU, GPU and CPU |
| QIDK sample apps (github.com/quic/qidk) | Qualcomm | The starting point of the app's native code |
| PyTorch, ONNX | Meta, Linux Foundation | Training and export |
| XGBoost | DMLC | The 1,800-tree post-processor |
| OpenCV 4.13 (Android and Python) | OpenCV | Image views on the QIDK, video conversion |
| AndroidUSBCamera (libuvc) | jiangdongguo (GitHub) | USB dashcam input |
| Arduino ESP32 core | Espressif | Air Node firmware |

## AI usage and transparency

**Our AI chats:** [Shared Gemini conversation](https://share.gemini.google/AGJGYElBN3WS) · [Download the Gemini chat PDF](gemini-AI-chat.pdf).

We used AI assistants (LLM-based chat and coding tools) during this project. This is where and how:

| Where | How we used it |
|---|---|
| **Idea generation** | Brainstorming ways to improve accuracy (test-time augmentation, tree meta-classifier, haze features), the memory idea, and scaling the system to a city map with buses. |
| **Research** | Exploring the research already done in this field (image-based air quality estimation, traffic and pollution studies), and understanding QNN / Hexagon NPU documentation and errors. |
| **Code creation** | Writing a large part of the Java code for the Android AQI app (pages, drive mode, benchmark pipeline, sensor link, maps and graphs), plus helper Python scripts for the server and data tools. |
| **Learning** | Learning ML concepts we had not used before: transformers and attention, quantisation (INT8 vs FP16), gradient-boosted trees, Kalman filters, the Nyquist sampling idea, and how to evaluate models fairly. |
