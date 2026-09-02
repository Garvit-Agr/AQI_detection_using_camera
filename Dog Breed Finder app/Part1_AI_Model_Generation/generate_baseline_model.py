"""
Part 1: Download a Pre-Trained Model and Export It

What this script does:
    1. Downloads ResNet-18 (a pre-trained image classification model) from PyTorch Hub
    2. Exports it to ONNX format so that Qualcomm's tools can convert it

Source: PyTorch Hub (https://pytorch.org/vision/stable/models.html)

After running this script, you get a .onnx file. 
Then you use Qualcomm's Docker SDK to convert it:
    snpe-onnx-to-dlc --input_network test_resnet18.onnx --output_path model_float.dlc
"""

import torch
import torchvision.models as models

# Step 1: Download the pre-trained ResNet-18 model from PyTorch
print("Downloading ResNet-18 from PyTorch Hub...")
model = models.resnet18(weights=models.ResNet18_Weights.DEFAULT)
model.eval()

# Step 2: Create a dummy input image (the model expects 224x224 RGB images)
dummy_image = torch.randn(1, 3, 224, 224)

# Step 3: Export to ONNX format (an open standard that Qualcomm's tools can read)
print("Exporting to ONNX format...")
torch.onnx.export(model, dummy_image, "test_resnet18.onnx",
                  input_names=['input'], output_names=['output'])

print("Done! You now have 'test_resnet18.onnx'.")
print("Next step: Use Qualcomm's snpe-onnx-to-dlc tool to convert it to .dlc format.")
