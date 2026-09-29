import os
import pandas as pd
import torch
from torch.utils.data import Dataset, random_split, DataLoader
from torchvision import transforms
from PIL import Image
from sklearn.preprocessing import StandardScaler

class TRAQIDDataset(Dataset):
    def __init__(self, csv_file, img_dir, transform=None, is_train=False):
        """
        Args:
            csv_file (string): Path to the csv file with metadata (image paths, weather, aqi).
            img_dir (string): Directory with all the images (should contain 'front' and 'rear' folders).
            transform (callable, optional): Optional transform to be applied on an image.
            is_train (bool): True if this dataset is for training (used to fit the scaler).
        """
        self.metadata = pd.read_csv(csv_file)
        self.img_dir = img_dir
        self.transform = transform
        
        # Filter metadata to only include images that actually exist in the directory
        import os
        front_dir = os.path.join(img_dir, 'New_front')
        if os.path.exists(front_dir):
            valid_ids = []
            for f in os.listdir(front_dir):
                if f.endswith('.png'):
                    try:
                        # Extract the ID from the filename (e.g., "16.png" -> 16)
                        img_id = int(f.split('.')[0])
                        valid_ids.append(img_id)
                    except ValueError:
                        pass
            
            # Filter the dataframe and reset index
            self.metadata = self.metadata[self.metadata['Image'].isin(valid_ids)].reset_index(drop=True)
            print(f"Filtered dataset: Found {len(self.metadata)} valid images out of {len(pd.read_csv(csv_file))} rows in CSV.")
        
        # Weather data specific features
        self.temp_col = 'Temperature'
        self.hum_col = 'Humidity'
        self.season_col = 'Season'
        self.time_col = 'Day_or_Night'
        
        # Encoding Categorical Variables
        self.season_mapping = {'Summer': 0, 'Winter': 1, 'Monsoon': 2}
        self.time_mapping = {'Day': 0, 'Night': 1}
        self.aqi_mapping = {'Good': 0, 'Satisfactory': 1, 'Moderate': 2, 'Poor': 3, 'Very Poor': 4, 'Severe': 5}
        
        import glob
        self.glob = glob
        
        # Initialize scaler for numerical weather features (Temperature, Humidity)
        self.scaler = StandardScaler()
        if is_train:
            self._fit_scaler()

    def _fit_scaler(self):
        # Fit scaler ONLY on training data to prevent data leakage
        num_data = self.metadata[[self.temp_col, self.hum_col]].values
        self.scaler.fit(num_data)

    def __len__(self):
        return len(self.metadata)

    def __getitem__(self, idx):
        if torch.is_tensor(idx):
            idx = idx.tolist()

        # Get image ID from CSV
        img_id = self.metadata.iloc[idx]['Image']
        
        # Find actual file paths (formatted like 16.png)
        front_pattern = os.path.join(self.img_dir, 'New_front', f'{img_id}.png')
        rear_pattern = os.path.join(self.img_dir, 'New_rear', f'{img_id}.png')
        
        front_matches = self.glob.glob(front_pattern)
        rear_matches = self.glob.glob(rear_pattern)
        
        if not front_matches or not rear_matches:
            raise FileNotFoundError(f"Could not find images for ID {img_id}")
            
        front_img_name = front_matches[0]
        rear_img_name = rear_matches[0]
        
        front_image = Image.open(front_img_name).convert('RGB')
        rear_image = Image.open(rear_img_name).convert('RGB')
        
        if self.transform:
            front_image = self.transform(front_image)
            rear_image = self.transform(rear_image)

        # Load and process weather data
        temp = self.metadata.iloc[idx][self.temp_col]
        humidity = self.metadata.iloc[idx][self.hum_col]
        season = self.season_mapping.get(self.metadata.iloc[idx][self.season_col], 0)
        time_of_day = self.time_mapping.get(self.metadata.iloc[idx][self.time_col], 0)
        
        # Scale numerical features
        num_features = self.scaler.transform([[temp, humidity]])[0]
        
        # Combine into a single tensor of size 4
        # [Scaled_Temp, Scaled_Humidity, Season_Encoding, Time_Encoding]
        weather_data = torch.tensor([num_features[0], num_features[1], float(season), float(time_of_day)], dtype=torch.float32)
        
        # AQI Category Label
        aqi_cat_str = self.metadata.iloc[idx]['aqi_cat']
        label = self.aqi_mapping.get(aqi_cat_str, 0)
        
        return front_image, rear_image, weather_data, label

def get_dataloaders(csv_file, img_dir, batch_size=32):
    """
    Creates the 70/15/15 splits and returns PyTorch DataLoaders.
    """
    
    # Define image transformations
    train_transforms = transforms.Compose([
        transforms.Resize((256, 256)),
        transforms.RandomCrop((224, 224)),
        transforms.RandomHorizontalFlip(),
        transforms.ColorJitter(brightness=0.3, contrast=0.3, saturation=0.2),
        transforms.ToTensor(),
        transforms.Normalize(mean=[0.485, 0.456, 0.406], std=[0.229, 0.224, 0.225])
    ])
    
    val_test_transforms = transforms.Compose([
        transforms.Resize((224, 224)),
        transforms.ToTensor(),
        transforms.Normalize(mean=[0.485, 0.456, 0.406], std=[0.229, 0.224, 0.225])
    ])

    # First, load full dataset just to get length and labels
    full_dataset = TRAQIDDataset(csv_file=csv_file, img_dir=img_dir)
    total_size = len(full_dataset)
    
    # We will use sklearn's train_test_split for stratified splitting
    from sklearn.model_selection import train_test_split
    
    # Extract labels to stratify the split properly
    all_labels = [full_dataset.aqi_mapping.get(row['aqi_cat'], 0) for _, row in full_dataset.metadata.iterrows()]
    all_indices = list(range(total_size))
    
    # First split: 70% Train, 30% Temp (which will become Val + Test)
    train_idx, temp_idx, train_labels, temp_labels = train_test_split(
        all_indices, all_labels, test_size=0.30, random_state=42, stratify=all_labels
    )
    
    # Second split: Split the 30% Temp equally into 15% Val and 15% Test
    val_idx, test_idx = train_test_split(
        temp_idx, test_size=0.50, random_state=42, stratify=temp_labels
    )
    
    # Create specific dataset instances for each split
    # We set is_train=True only for the training set so the scaler fits only to training data
    train_dataset = TRAQIDDataset(csv_file=csv_file, img_dir=img_dir, transform=train_transforms, is_train=True)
    # Important: We must use the SAME scaler from the train_dataset for validation and testing
    val_dataset = TRAQIDDataset(csv_file=csv_file, img_dir=img_dir, transform=val_test_transforms, is_train=False)
    test_dataset = TRAQIDDataset(csv_file=csv_file, img_dir=img_dir, transform=val_test_transforms, is_train=False)
    
    # Share the trained scaler
    val_dataset.scaler = train_dataset.scaler
    test_dataset.scaler = train_dataset.scaler
    
    # Subsample datasets using Subset
    from torch.utils.data import Subset
    train_subset = Subset(train_dataset, train_idx)
    val_subset = Subset(val_dataset, val_idx)
    test_subset = Subset(test_dataset, test_idx)
    
    # Handle Class Imbalance using WeightedRandomSampler
    from torch.utils.data import WeightedRandomSampler
    
    # Calculate weights for the training set only
    class_sample_counts = [0] * 6
    for idx in train_idx:
        # get label for this index
        label = all_labels[idx]
        class_sample_counts[label] += 1
        
    weights = [1.0 / count if count > 0 else 0 for count in class_sample_counts]
    sample_weights = [weights[all_labels[idx]] for idx in train_idx]
    
    sampler = WeightedRandomSampler(weights=sample_weights, num_samples=len(train_subset), replacement=True)
    
    # Create DataLoaders
    # Note: When using a sampler, shuffle must be False
    train_loader = DataLoader(train_subset, batch_size=batch_size, sampler=sampler, num_workers=4, pin_memory=True)
    val_loader = DataLoader(val_subset, batch_size=batch_size, shuffle=False, num_workers=4, pin_memory=True)
    test_loader = DataLoader(test_subset, batch_size=batch_size, shuffle=False, num_workers=4, pin_memory=True)
    
    print(f"Data split successful: {len(train_subset)} Train | {len(val_subset)} Validation | {len(test_subset)} Test")
    print(f"WeightedRandomSampler initialized with weights: {weights}")
    
    return train_loader, val_loader, test_loader
