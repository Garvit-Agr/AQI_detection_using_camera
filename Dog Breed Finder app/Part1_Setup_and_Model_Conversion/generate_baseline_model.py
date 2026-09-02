import torch
import torchvision.models as models

print("Downloading MobileNetV2...")
# 1. Load the pre-trained MobileNetV2
model = models.mobilenet_v2(weights=models.MobileNet_V2_Weights.DEFAULT)
model.eval()

# 2. Create a dummy test image (Batch Size 1, 3 Color Channels, 224x224 pixels)
dummy_image = torch.randn(1, 3, 224, 224)

# 3. Export it to ONNX format
print("Exporting to ONNX...")
torch.onnx.export(model, dummy_image, "test_mobilenet_v2.onnx", 
                  input_names=['input'], output_names=['output'])

print("Done! You now have 'test_mobilenet_v2.onnx' ready for QIDK.")
