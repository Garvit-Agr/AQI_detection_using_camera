import os
import pandas as pd
import torch
from torch.utils.data import Dataset
from PIL import Image
from torchvision import transforms
from sklearn.preprocessing import StandardScaler, LabelEncoder
import numpy as np

class AQIDataset(Dataset):
    """
    Custom PyTorch Dataset for AQI Classification.
    Loads front/rear traffic images and weather data (Temperature, Humidity, Season, Day_or_Night).
    """
    def __init__(self, csv_file, img_dir, transform=None, is_train=True, scaler=None, season_encoder=None, don_encoder=None):
        """
        Args:
            csv_file (string): Path to the csv file with annotations.
            img_dir (string): Directory with all the images.
            transform (callable, optional): Optional transform to be applied on a sample.
            is_train (bool): Whether this is the training set (used to fit scalers/encoders).
            scaler (StandardScaler): Scaler for numerical features (fit on train set).
            season_encoder (LabelEncoder): Encoder for Season.
            don_encoder (LabelEncoder): Encoder for Day_or_Night.
        """
        self.data_frame = pd.read_csv(csv_file)
        self.img_dir = img_dir
        self.transform = transform
        self.is_train = is_train
        
        # Data Preparation
        self.prepare_weather_data(scaler, season_encoder, don_encoder)
        
    def prepare_weather_data(self, scaler, season_encoder, don_encoder):
        # Extract numerical and categorical features
        numerical_features = ['Temperature', 'Humidity']
        
        # Fit or apply scaler for numerical features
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

        # The CSV has columns: 'Front_Image', 'Rear_Image', 'AQI_Class'
        # These are absolute paths from the prepared dataset.
        front_img_name = str(self.data_frame.iloc[idx]['Front_Image'])
        rear_img_name = str(self.data_frame.iloc[idx]['Rear_Image'])
        
        front_image = Image.open(front_img_name).convert('RGB')
        rear_image = Image.open(rear_img_name).convert('RGB')

        if self.transform:
            front_image = self.transform(front_image)
            rear_image = self.transform(rear_image)

        # Weather Data: Temperature, Humidity, Season_Encoded, Day_or_Night_Encoded
        temp = self.data_frame.iloc[idx]['Temperature']
        hum = self.data_frame.iloc[idx]['Humidity']
        season = self.data_frame.iloc[idx]['Season_Encoded']
        don = self.data_frame.iloc[idx]['Day_or_Night_Encoded']
        
        weather_data = torch.tensor([temp, hum, season, don], dtype=torch.float32)
        
        # Label: AQI_Class (0 to 5)
        label = self.data_frame.iloc[idx]['AQI_Class']
        
        return front_image, rear_image, weather_data, label

def get_transforms():
    """
    Returns image transformations (resize, augmentations, normalization)
    """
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
