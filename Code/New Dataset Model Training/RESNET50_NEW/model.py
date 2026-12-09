import torch
import torch.nn as nn
import torch.nn.functional as F
import torchvision.models as models

class SpatialAttention(nn.Module):
    """
    The "Highlighter". Learns to focus on specific parts of the image (like hazy horizons)
    and ignores useless background noise.
    """
    def __init__(self, in_channels=2048):
        super().__init__()
        # Uses a 1x1 convolution to squash the 2048 channels down to a single 2D heat-map
        self.attention_conv = nn.Conv2d(in_channels, 1, kernel_size=1)
        self.sigmoid = nn.Sigmoid()

    def forward(self, x):
        # x is the raw feature map from ResNet (Batch_Size, 2048, 7, 7)
        
        # 1. Create the attention map (The Highlighter)
        attention_map = self.attention_conv(x)  # (Batch_Size, 1, 7, 7)
        attention_map = self.sigmoid(attention_map)
        
        # 2. Apply the highlighter to the original features
        weighted_features = x * attention_map
        
        # 3. Global Average Pooling: Squash the 7x7 grid into a flat list of 2048 numbers
        pooled = F.adaptive_avg_pool2d(weighted_features, (1, 1))
        
        # 4. Remove the extra dimensions so it's just a clean list
        return pooled.view(pooled.size(0), -1)  # Output: (Batch_Size, 2048)


class ImageBranch(nn.Module):
    """
    This is one green box from your diagram. 
    We will create two copies of this (one for Front, one for Rear).
    """
    def __init__(self):
        super().__init__()
        
        # 1. The "Eyes": Download Pre-trained ResNet-50
        resnet = models.resnet50(pretrained=True)
        
        # We strip off the final layers of ResNet because we want the raw 2D feature maps, 
        # not ResNet's default 1000-class predictions.
        self.backbone = nn.Sequential(*list(resnet.children())[:-2])
        
        # 2. The Custom "Highlighter"
        self.attention = SpatialAttention(in_channels=2048)
        
        # 3. The "Shrinker": Compress 2048 numbers to 512
        self.projection = nn.Linear(in_features=2048, out_features=512)
        
    def forward(self, image_input):
        # Extract features
        features = self.backbone(image_input)
        # Apply attention and pool
        attended_features = self.attention(features)
        # Shrink to 512
        final_image_features = self.projection(attended_features)
        
        return final_image_features


class WeatherBranch(nn.Module):
    """
    The purple box (The "Number Cruncher").
    Takes 4 weather inputs and outputs 32 complex features.
    """
    def __init__(self):
        super().__init__()
        
        self.weather_mlp = nn.Sequential(
            nn.Linear(in_features=4, out_features=16),
            nn.ReLU(),
            nn.Dropout(p=0.2),
            nn.Linear(in_features=16, out_features=32)
        )
        
    def forward(self, weather_input):
        return self.weather_mlp(weather_input)


class DualViewAQIModel(nn.Module):
    """
    The Main Brain. This brings the Front, Rear, and Weather together.
    """
    def __init__(self, num_classes=6):
        super().__init__()
        
        # 1. Initialize the three separate branches
        # Because we define two separate ImageBranches, they have SEPARATE weights
        self.front_branch = ImageBranch()
        self.rear_branch = ImageBranch()
        
        self.weather_branch = WeatherBranch()
        
        # 2. The Final Judge (Classification Head)
        # Input is 512 (front) + 512 (rear) + 32 (weather) = 1056
        self.classification_head = nn.Sequential(
            nn.Linear(in_features=1056, out_features=512),
            nn.BatchNorm1d(512),
            nn.ReLU(),
            nn.Dropout(p=0.3),
            nn.Linear(in_features=512, out_features=num_classes)
        )
        
    def forward(self, front_img, rear_img, weather_data):
        # 1. Get the 512 numbers for the front image
        front_features = self.front_branch(front_img)
        
        # 2. Get the 512 numbers for the rear image
        rear_features = self.rear_branch(rear_img)
        
        # 3. Get the 32 numbers for the weather
        weather_features = self.weather_branch(weather_data)
        
        # 4. LATE MULTIMODAL FUSION (Concatenation)
        # We glue the three lists together along dimension 1
        fused_data = torch.cat((front_features, rear_features, weather_features), dim=1)
        
        # 5. Final Prediction
        # Note: PyTorch handles the 'Softmax' automatically inside its CrossEntropyLoss function 
        # during training, so we just output the raw scores (logits) here.
        final_output = self.classification_head(fused_data)
        
        return final_output

# --- Testing the architecture ---
if __name__ == "__main__":
    # Create a dummy model
    model = DualViewAQIModel(num_classes=6)
    
    # A random batch of 16 images and weather, to check the output shapes
    dummy_front = torch.randn(16, 3, 224, 224)
    dummy_rear = torch.randn(16, 3, 224, 224)
    dummy_weather = torch.randn(16, 4)
    
    # Run the dummy data through the model
    predictions = model(dummy_front, dummy_rear, dummy_weather)
    
    print("Architecture successfully compiled!")
    print(f"Output shape is: {predictions.shape} (Expected: 16 batches, 6 classes)")
