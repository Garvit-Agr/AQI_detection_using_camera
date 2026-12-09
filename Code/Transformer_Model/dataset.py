import os
import pandas as pd
import torch
from torch.utils.data import Dataset
from PIL import Image
from torchvision import transforms
from sklearn.preprocessing import StandardScaler, LabelEncoder

class AQITransformerDataset(Dataset):
    def __init__(self, csv_file, img_dir, transform=None, is_train=True, scaler=None, season_encoder=None, don_encoder=None):
        self.data_frame = pd.read_csv(csv_file)
        self.img_dir = img_dir
        self.transform = transform
        self.is_train = is_train
        
        self.prepare_weather_data(scaler, season_encoder, don_encoder)
        
    def prepare_weather_data(self, scaler, season_encoder, don_encoder):
        numerical_features = ['Temperature', 'Humidity']
        if self.is_train:
            self.scaler = StandardScaler()
            self.data_frame[numerical_features] = self.scaler.fit_transform(self.data_frame[numerical_features])
            
            self.season_encoder = LabelEncoder()
            self.data_frame['Season_Encoded'] = self.season_encoder.fit_transform(self.data_frame['Season'])
            
            self.don_encoder = LabelEncoder()
            self.data_frame['Day_or_Night_Encoded'] = self.don_encoder.fit_transform(self.data_frame['Day_or_Night'])
        else:
            self.scaler = scaler
            self.data_frame[numerical_features] = self.scaler.transform(self.data_frame[numerical_features])
            
            self.season_encoder = season_encoder
            self.data_frame['Season_Encoded'] = self.season_encoder.transform(self.data_frame['Season'])
            
            self.don_encoder = don_encoder
            self.data_frame['Day_or_Night_Encoded'] = self.don_encoder.transform(self.data_frame['Day_or_Night'])

    def __len__(self):
        return len(self.data_frame)

    def __getitem__(self, idx):
        if torch.is_tensor(idx):
            idx = idx.tolist()

        front_img_name = str(self.data_frame.iloc[idx]['Front_Image'])
        rear_img_name = str(self.data_frame.iloc[idx]['Rear_Image'])
        
        front_image = Image.open(front_img_name).convert('RGB')
        rear_image = Image.open(rear_img_name).convert('RGB')

        if self.transform:
            front_image = self.transform(front_image)
            rear_image = self.transform(rear_image)

        temp = self.data_frame.iloc[idx]['Temperature']
        hum = self.data_frame.iloc[idx]['Humidity']
        season = self.data_frame.iloc[idx]['Season_Encoded']
        don = self.data_frame.iloc[idx]['Day_or_Night_Encoded']
        
        weather_data = torch.tensor([temp, hum, season, don], dtype=torch.float32)
        
        aqi_label = self.data_frame.iloc[idx]['AQI_Class']
        
        return front_image, rear_image, weather_data, aqi_label, season, don

def get_transforms():
    train_transform = transforms.Compose([
        transforms.Resize((224, 224)),
        transforms.RandomHorizontalFlip(),
        transforms.ColorJitter(brightness=0.2, contrast=0.2, saturation=0.2, hue=0.1),
        transforms.ToTensor(),
        transforms.Normalize(mean=[0.485, 0.456, 0.406], std=[0.229, 0.224, 0.225])
    ])
    
    val_transform = transforms.Compose([
        transforms.Resize((224, 224)),
        transforms.ToTensor(),
        transforms.Normalize(mean=[0.485, 0.456, 0.406], std=[0.229, 0.224, 0.225])
    ])
    
    return train_transform, val_transform
