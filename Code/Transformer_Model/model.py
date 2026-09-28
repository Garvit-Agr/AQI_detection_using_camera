import torch
import torch.nn as nn
import torchvision.models as models

class ConvRefinement(nn.Module):
    def __init__(self, in_channels=2048):
        super().__init__()
        self.refine = nn.Sequential(
            nn.Conv2d(in_channels, in_channels, kernel_size=3, padding=1),
            nn.BatchNorm2d(in_channels),
            nn.ReLU(),
            nn.Conv2d(in_channels, in_channels, kernel_size=3, padding=1),
            nn.BatchNorm2d(in_channels),
            nn.ReLU(),
            nn.AdaptiveAvgPool2d((1, 1))
        )
    
    def forward(self, x):
        x = self.refine(x)
        return torch.flatten(x, 1)

class ImageBranch(nn.Module):
    def __init__(self):
        super().__init__()
        resnet = models.resnet50(weights=models.ResNet50_Weights.IMAGENET1K_V1)
        self.backbone = nn.Sequential(*list(resnet.children())[:-2])
        self.refinement = ConvRefinement(2048)
        
    def forward(self, x):
        features = self.backbone(x)
        return self.refinement(features)

class WeatherAwareAttention(nn.Module):
    def __init__(self, d_model=256, weather_dim=4):
        super().__init__()
        self.mlp = nn.Sequential(
            nn.Linear(d_model + weather_dim, 64),
            nn.ReLU(),
            nn.Linear(64, d_model),
            nn.Sigmoid()
        )
        
    def forward(self, tokens, weather_features):
        b, seq_len, _ = tokens.size()
        weather_expanded = weather_features.unsqueeze(1).expand(-1, seq_len, -1)
        concat_features = torch.cat([tokens, weather_expanded], dim=2)
        attention_weights = self.mlp(concat_features)
        return tokens * attention_weights

class AQIFormer(nn.Module):
    def __init__(self, d_model=256, nhead=8, num_layers=6, dim_feedforward=1024, dropout=0.1):
        super().__init__()
        self.front_branch = ImageBranch()
        self.rear_branch = ImageBranch()
        
        self.input_proj = nn.Linear(4100, 10 * d_model)
        self.pos_encoding = nn.Parameter(torch.randn(1, 10, d_model))
        
        self.weather_attention = WeatherAwareAttention(d_model=d_model, weather_dim=4)
        
        encoder_layer = nn.TransformerEncoderLayer(
            d_model=d_model, 
            nhead=nhead, 
            dim_feedforward=dim_feedforward, 
            dropout=dropout,
            activation='relu',
            batch_first=True
        )
        self.transformer_encoder = nn.TransformerEncoder(encoder_layer, num_layers=num_layers)
        
        self.layer_norm = nn.LayerNorm(d_model)
        self.dropout = nn.Dropout(dropout)
        
        self.aqi_head = nn.Linear(d_model, 6)
        self.time_head = nn.Linear(d_model, 4)
        self.season_head = nn.Linear(d_model, 4)

    def forward(self, front_img, rear_img, weather_data):
        front_feat = self.front_branch(front_img)
        rear_feat = self.rear_branch(rear_img)
        
        fused_features = torch.cat([front_feat, rear_feat, weather_data], dim=1)
        
        b = fused_features.size(0)
        projected = self.input_proj(fused_features).view(b, 10, -1)
        
        tokens = projected + self.pos_encoding
        
        weather_modulated_tokens = self.weather_attention(tokens, weather_data)
        
        encoded_tokens = self.transformer_encoder(weather_modulated_tokens)
        encoded_tokens = self.layer_norm(encoded_tokens)
        encoded_tokens = self.dropout(encoded_tokens)
        
        last_token = encoded_tokens[:, 9, :]
        
        aqi_logits = self.aqi_head(last_token)
        time_logits = self.time_head(last_token)
        season_logits = self.season_head(last_token)
        
        return aqi_logits, time_logits, season_logits

    def freeze_backbone(self):
        for param in self.front_branch.backbone.parameters():
            param.requires_grad = False
        for param in self.rear_branch.backbone.parameters():
            param.requires_grad = False

    def unfreeze_backbone(self):
        for param in self.front_branch.backbone.parameters():
            param.requires_grad = True
        for param in self.rear_branch.backbone.parameters():
            param.requires_grad = True
