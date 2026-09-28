import torch
import torch.nn as nn
import torch.nn.functional as F
import torchvision.models as models

class SpatialAttention(nn.Module):
    """
    Spatial Attention Module as described in the dual-view AQI model architecture.
    Learns to focus on specific regions of the feature map (e.g., sky, road).
    """
    def __init__(self, in_channels):
        super(SpatialAttention, self).__init__()
        # Convolution to produce a 1-channel attention map
        self.conv = nn.Conv2d(in_channels, 1, kernel_size=1)
        
    def forward(self, x):
        # x shape: (Batch, Channels, Height, Width)
        attention_weights = self.conv(x) # (B, 1, H, W)
        
        # Flatten spatial dimensions for softmax
        b, c_attn, h, w = attention_weights.size()
        attention_weights = attention_weights.view(b, c_attn, -1) # (B, 1, H*W)
        attention_weights = F.softmax(attention_weights, dim=-1)
        attention_weights = attention_weights.view(b, c_attn, h, w) # (B, 1, H, W)
        
        # Apply attention weights to original feature map
        attended_features = x * attention_weights # (B, C, H, W)
        
        # Global Average Pooling to reduce to (B, C)
        output = F.adaptive_avg_pool2d(attended_features, (1, 1)).view(x.size(0), -1)
        return output

class ImageBranch(nn.Module):
    """
    Image branch utilizing ResNet-50 backbone + Spatial Attention.
    """
    def __init__(self, output_dim=512):
        super(ImageBranch, self).__init__()
        # Load pre-trained ResNet-50
        resnet = models.resnet50(pretrained=True)
        
        # Extract features up to the last convolutional block (layer4)
        # The output of layer4 has 2048 channels.
        self.backbone = nn.Sequential(*list(resnet.children())[:-2])
        
        # Spatial Attention Module
        self.attention = SpatialAttention(in_channels=2048)
        
        # Linear projection to reduce dimensionality
        self.fc = nn.Linear(2048, output_dim)
        
    def forward(self, x):
        # Feature extraction
        features = self.backbone(x) # (B, 2048, 7, 7)
        
        # Apply spatial attention + pooling
        attended_features = self.attention(features) # (B, 2048)
        
        # Projection
        out = self.fc(attended_features) # (B, output_dim)
        return out

class WeatherMLP(nn.Module):
    """
    Multi-Layer Perceptron for processing the 4 weather parameters:
    (Temperature, Humidity, Season_Encoded, Day_or_Night_Encoded)
    """
    def __init__(self, input_dim=4, output_dim=32):
        super(WeatherMLP, self).__init__()
        self.mlp = nn.Sequential(
            nn.Linear(input_dim, 16),
            nn.ReLU(),
            nn.Dropout(0.2),
            nn.Linear(16, output_dim)
        )
        
    def forward(self, x):
        return self.mlp(x) # (B, output_dim)

class DualViewAQIModel(nn.Module):
    """
    Complete Dual-View AQI Classification Model:
    Front Image + Rear Image + Weather Data -> AQI Class (0-5)
    """
    def __init__(self, num_classes=6):
        super(DualViewAQIModel, self).__init__()
        
        # Separate branches for Front and Rear images (separate weights)
        self.front_branch = ImageBranch(output_dim=512)
        self.rear_branch = ImageBranch(output_dim=512)
        
        # Weather branch
        self.weather_branch = WeatherMLP(input_dim=4, output_dim=32)
        
        # Multimodal Fusion & Classification Head
        # Concatenated dimension: 512 (front) + 512 (rear) + 32 (weather) = 1056
        fusion_dim = 1056
        
        self.classifier = nn.Sequential(
            nn.Linear(fusion_dim, 512),
            nn.BatchNorm1d(512),
            nn.ReLU(),
            nn.Dropout(0.3),
            nn.Linear(512, num_classes)
        )
        
    def forward(self, front_img, rear_img, weather_data):
        # Process front image
        front_features = self.front_branch(front_img) # (B, 512)
        
        # Process rear image
        rear_features = self.rear_branch(rear_img) # (B, 512)
        
        # Process weather data
        weather_features = self.weather_branch(weather_data) # (B, 32)
        
        # Late Fusion (Concatenation)
        fused_features = torch.cat((front_features, rear_features, weather_features), dim=1) # (B, 1056)
        
        # Classification
        logits = self.classifier(fused_features) # (B, num_classes)
        
        return logits

    def freeze_backbones(self):
        """Freezes the ResNet-50 backbones for Phase 1 of Two-Phase Training."""
        for param in self.front_branch.backbone.parameters():
            param.requires_grad = False
        for param in self.rear_branch.backbone.parameters():
            param.requires_grad = False
            
    def unfreeze_backbones(self):
        """Unfreezes the ResNet-50 backbones for Phase 2 of Two-Phase Training."""
        for param in self.front_branch.backbone.parameters():
            param.requires_grad = True
        for param in self.rear_branch.backbone.parameters():
            param.requires_grad = True
