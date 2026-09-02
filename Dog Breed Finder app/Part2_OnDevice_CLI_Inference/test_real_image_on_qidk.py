import threading
import http.server
import socketserver
import time
import urllib.request
import json
import os
import numpy as np
from PIL import Image

# 1. Download image
print("1. Downloading test image (a dog)...")
url = 'https://raw.githubusercontent.com/pytorch/hub/master/images/dog.jpg'
urllib.request.urlretrieve(url, 'test.jpg')

# 2. Preprocessing
print("2. Preprocessing image for ResNet-18...")
t0 = time.time()
img = Image.open('test.jpg').convert('RGB').resize((224, 224))
arr = np.array(img).astype(np.float32) / 255.0
mean = np.array([0.485, 0.456, 0.406])
std = np.array([0.229, 0.224, 0.225])
arr = (arr - mean) / std
arr = arr.transpose(2, 0, 1) # HWC to CHW
arr.astype(np.float32).tofile('real_test.raw')
prep_time = (time.time() - t0) * 1000

# 3. Pushing
print("3. Pushing image to QIDK board...")
os.system('adb push real_test.raw /data/local/tmp/ > /dev/null 2>&1')
os.system("adb shell \"echo 'real_test.raw' > /data/local/tmp/real_input.txt\"")

# 4. Inference
print("4. Running inference on QIDK CPU (FP32)...")
cmd = "adb shell \"export LD_LIBRARY_PATH=/data/local/tmp/snpe_libs/ && export ADSP_LIBRARY_PATH='/data/local/tmp/dsp_libs/;/data/local/tmp/snpe_libs/;/system/lib/rfsa/adsp;/system/vendor/lib/rfsa/adsp;/dsp' && cd /data/local/tmp && ./snpe-net-run --container model_float.dlc --input_list real_input.txt --runtime_order cpu\""

t1 = time.time()
os.system(cmd + " > /dev/null 2>&1")
inf_time = (time.time() - t1) * 1000  # Total time including ADB overhead

# 5. Pulling
print("5. Pulling results from board...")
os.system("adb pull /data/local/tmp/output/Result_0/output.raw ./real_output.raw > /dev/null 2>&1")

# 6. Decoding
print("6. Decoding predictions...")
labels_url = 'https://raw.githubusercontent.com/anishathalye/imagenet-simple-labels/master/imagenet-simple-labels.json'
labels = json.loads(urllib.request.urlopen(labels_url).read().decode('utf-8'))

output = np.fromfile('real_output.raw', dtype=np.float32)
top5 = output.argsort()[-5:][::-1]

# Convert raw logits to probabilities using Softmax!
e_x = np.exp(output - np.max(output))
probs = (e_x / e_x.sum()) * 100

# 7. Generate Premium UI
html = f"""
<!DOCTYPE html>
<html lang="en">
<head>
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <link href="https://fonts.googleapis.com/css2?family=Outfit:wght@300;500;700&display=swap" rel="stylesheet">
    <style>
        body {{
            font-family: 'Outfit', sans-serif;
            background: linear-gradient(135deg, #0f2027, #203a43, #2c5364);
            color: #ffffff;
            margin: 0;
            padding: 20px;
            min-height: 100vh;
        }}
        .container {{
            max-width: 800px;
            margin: 0 auto;
        }}
        .header {{
            text-align: center;
            margin-bottom: 30px;
            animation: fadeInDown 1s ease-out;
        }}
        h1 {{
            font-size: 3em;
            margin: 0;
            background: -webkit-linear-gradient(#00f2fe, #4facfe);
            -webkit-background-clip: text;
            -webkit-text-fill-color: transparent;
        }}
        .subtitle {{
            font-size: 1.2em;
            color: #a0c4ff;
            margin-top: 5px;
        }}
        .glass-card {{
            background: rgba(255, 255, 255, 0.05);
            backdrop-filter: blur(10px);
            -webkit-backdrop-filter: blur(10px);
            border: 1px solid rgba(255, 255, 255, 0.1);
            border-radius: 20px;
            padding: 25px;
            margin-bottom: 25px;
            box-shadow: 0 8px 32px 0 rgba(0, 0, 0, 0.37);
            animation: fadeIn 1.2s ease-out;
        }}
        .img-container img {{
            width: 100%;
            border-radius: 15px;
            box-shadow: 0 4px 15px rgba(0,0,0,0.5);
            border: 2px solid rgba(255,255,255,0.1);
        }}
        .stats-grid {{
            display: grid;
            grid-template-columns: 1fr 1fr;
            gap: 15px;
            margin-top: 20px;
        }}
        .stat-box {{
            background: rgba(0, 0, 0, 0.2);
            padding: 15px;
            border-radius: 12px;
            text-align: center;
        }}
        .stat-val {{
            font-size: 1.8em;
            font-weight: 700;
            color: #4facfe;
        }}
        .stat-lbl {{
            font-size: 0.9em;
            color: #b0bec5;
            text-transform: uppercase;
            letter-spacing: 1px;
            margin-top: 5px;
        }}
        .explainer {{
            font-size: 1.1em;
            color: #cfd8dc;
            line-height: 1.6;
            margin-bottom: 20px;
            background: rgba(0,0,0,0.25);
            padding: 15px;
            border-radius: 10px;
            border-left: 4px solid #4facfe;
        }}
        .pred-item {{
            margin-bottom: 20px;
        }}
        .pred-header {{
            display: flex;
            justify-content: space-between;
            margin-bottom: 8px;
            font-size: 1.2em;
        }}
        .bar-bg {{
            background: rgba(255,255,255,0.1);
            border-radius: 10px;
            height: 14px;
            overflow: hidden;
        }}
        .bar-fill {{
            background: linear-gradient(90deg, #00f2fe, #4facfe);
            height: 100%;
            border-radius: 10px;
            width: 0%;
            transition: width 1.5s cubic-bezier(0.22, 1, 0.36, 1);
        }}
        @keyframes fadeInDown {{ from {{ opacity: 0; transform: translateY(-20px); }} to {{ opacity: 1; transform: translateY(0); }} }}
        @keyframes fadeIn {{ from {{ opacity: 0; }} to {{ opacity: 1; }} }}
    </style>
</head>
<body>
    <div class="container">
        <div class="header">
            <h1>AI Vision Demo</h1>
            <div class="subtitle">Qualcomm AI Development Kit (QIDK)</div>
        </div>

        <div class="glass-card">
            <div class="explainer">
                <b>What is happening?</b> The QIDK board took this image, downscaled it to 224x224, and fed the pixels through a <b>ResNet-18 Convolutional Neural Network</b>. The model extracted visual patterns across 18 deep layers to predict what is in the picture out of 1,000 possible categories.
            </div>
            <div class="img-container">
                <img src="test.jpg" alt="Input Image">
            </div>
            <div class="stats-grid">
                <div class="stat-box">
                    <div class="stat-val">Snapdragon CPU</div>
                    <div class="stat-lbl">Execution Hardware</div>
                </div>
                <div class="stat-box">
                    <div class="stat-val">{inf_time:.0f} ms</div>
                    <div class="stat-lbl">Total Pipeline Latency</div>
                </div>
            </div>
        </div>

        <div class="glass-card">
            <h2 style="margin-top: 0; border-bottom: 1px solid rgba(255,255,255,0.2); padding-bottom: 10px; color: #fff;">Classification Results</h2>
            <div class="explainer">
                The network outputs raw mathematical scores (logits) for all 1,000 categories. The code below converts these scores into <b>Confidence Percentages</b> using a mathematical function called Softmax, representing how certain the AI is about its top predictions.
            </div>
"""

for i in range(5):
    idx = top5[i]
    prob = probs[idx]
    html += f"""
            <div class="pred-item">
                <div class="pred-header">
                    <span>{i+1}. {labels[idx].title()}</span>
                    <span style="color: #4facfe; font-weight: bold;">{prob:.1f}%</span>
                </div>
                <div class="bar-bg">
                    <div class="bar-fill" id="bar-{i}"></div>
                </div>
            </div>
    """

html += """
        </div>
    </div>
    <script>
        // Trigger animations immediately after load
        window.onload = function() {
"""
for i in range(5):
    idx = top5[i]
    prob = probs[idx]
    html += f"            document.getElementById('bar-{i}').style.width = '{prob}%';\n"
html += """
        };
    </script>
</body>
</html>
"""

with open("index.html", "w") as f:
    f.write(html)

print("7. Serving the Premium Dashboard to the QIDK screen...")

Handler = http.server.SimpleHTTPRequestHandler
httpd = socketserver.TCPServer(("", 0), Handler)
port = httpd.server_address[1]

def serve():
    httpd.serve_forever()

server_thread = threading.Thread(target=serve, daemon=True)
server_thread.start()

os.system(f"adb reverse tcp:{port} tcp:{port} > /dev/null 2>&1")
os.system("adb shell input keyevent KEYCODE_WAKEUP")
os.system("adb shell input keyevent 82")
os.system(f'adb shell am start -a android.intent.action.VIEW -d "http://localhost:{port}/index.html" > /dev/null 2>&1')

print("✅ Dashboard is live on the QIDK screen!")
print("Keeping server alive for 60 seconds...")
time.sleep(60)
