# Resources and References

## Project documents

| File | What |
|---|---|
| [`dataset_links.txt`](dataset_links.txt) | Links to the TRAQID dataset |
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

## AI usage declaration
