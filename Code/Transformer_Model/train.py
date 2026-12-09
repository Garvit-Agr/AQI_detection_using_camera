import torch
import torch.nn as nn
import torch.optim as optim
from torch.utils.data import DataLoader
from sklearn.model_selection import train_test_split
from sklearn.metrics import accuracy_score, f1_score
from tqdm import tqdm
import pandas as pd
import matplotlib.pyplot as plt
import os

from model import AQIFormer
from dataset import AQITransformerDataset, get_transforms

def train_model(csv_path, img_dir, num_epochs=50, batch_size=16, lr=1e-4):
    device = torch.device('cuda' if torch.cuda.is_available() else 'cpu')
    print(f"Using device: {device}")

    # Data Splitting 70/15/15
    df = pd.read_csv(csv_path)
    train_df, temp_df = train_test_split(df, test_size=0.30, random_state=42, stratify=df['AQI_Class'])
    val_df, test_df = train_test_split(temp_df, test_size=0.50, random_state=42, stratify=temp_df['AQI_Class'])
    
    train_csv = 'train_temp.csv'
    val_csv = 'val_temp.csv'
    test_csv = 'test_temp.csv'
    
    train_df.to_csv(train_csv, index=False)
    val_df.to_csv(val_csv, index=False)
    test_df.to_csv(test_csv, index=False)

    train_transform, val_transform = get_transforms()

    train_dataset = AQITransformerDataset(train_csv, img_dir, transform=train_transform, is_train=True)
    val_dataset = AQITransformerDataset(val_csv, img_dir, transform=val_transform, is_train=False, 
                                        scaler=train_dataset.scaler, 
                                        season_encoder=train_dataset.season_encoder, 
                                        don_encoder=train_dataset.don_encoder)
    test_dataset = AQITransformerDataset(test_csv, img_dir, transform=val_transform, is_train=False, 
                                         scaler=train_dataset.scaler, 
                                         season_encoder=train_dataset.season_encoder, 
                                         don_encoder=train_dataset.don_encoder)

    train_loader = DataLoader(train_dataset, batch_size=batch_size, shuffle=True, num_workers=2)
    val_loader = DataLoader(val_dataset, batch_size=batch_size, shuffle=False, num_workers=2)
    test_loader = DataLoader(test_dataset, batch_size=batch_size, shuffle=False, num_workers=2)

    model = AQIFormer().to(device)
    
    criterion = nn.CrossEntropyLoss()
    optimizer = optim.AdamW(model.parameters(), lr=lr, weight_decay=1e-4)
    scheduler = optim.lr_scheduler.CosineAnnealingLR(optimizer, T_max=num_epochs)

    history = {
        'train_loss': [], 'val_loss': [], 'val_acc': [], 'val_f1_scores': []
    }

    for epoch in range(num_epochs):
        model.train()
        train_loss = 0.0
        
        for front_img, rear_img, weather_data, aqi_label, season_label, don_label in tqdm(train_loader, desc=f"Epoch {epoch+1}/{num_epochs} [Train]"):
            front_img, rear_img = front_img.to(device), rear_img.to(device)
            weather_data = weather_data.to(device)
            aqi_label = aqi_label.to(device)
            season_label = season_label.to(device)
            don_label = don_label.to(device)

            optimizer.zero_grad()
            
            aqi_logits, time_logits, season_logits = model(front_img, rear_img, weather_data)
            
            loss_aqi = criterion(aqi_logits, aqi_label)
            loss_time = criterion(time_logits, don_label)
            loss_season = criterion(season_logits, season_label)
            
            total_loss = loss_aqi + 0.2 * loss_time + 0.2 * loss_season
            
            total_loss.backward()
            optimizer.step()
            
            train_loss += total_loss.item()
            
        scheduler.step()
        train_loss /= len(train_loader)
        
        # Validation
        model.eval()
        val_loss = 0.0
        all_preds = []
        all_labels = []
        
        with torch.no_grad():
            for front_img, rear_img, weather_data, aqi_label, season_label, don_label in tqdm(val_loader, desc=f"Epoch {epoch+1}/{num_epochs} [Val]"):
                front_img, rear_img = front_img.to(device), rear_img.to(device)
                weather_data = weather_data.to(device)
                aqi_label = aqi_label.to(device)
                season_label = season_label.to(device)
                don_label = don_label.to(device)

                aqi_logits, time_logits, season_logits = model(front_img, rear_img, weather_data)
                
                loss_aqi = criterion(aqi_logits, aqi_label)
                loss_time = criterion(time_logits, don_label)
                loss_season = criterion(season_logits, season_label)
                
                total_loss = loss_aqi + 0.2 * loss_time + 0.2 * loss_season
                val_loss += total_loss.item()
                
                _, preds = torch.max(aqi_logits, 1)
                all_preds.extend(preds.cpu().numpy())
                all_labels.extend(aqi_label.cpu().numpy())
                
        val_loss /= len(val_loader)
        acc = accuracy_score(all_labels, all_preds)
        f1_scores = f1_score(all_labels, all_preds, average=None, labels=[0, 1, 2, 3, 4, 5])
        
        history['train_loss'].append(train_loss)
        history['val_loss'].append(val_loss)
        history['val_acc'].append(acc)
        history['val_f1_scores'].append(f1_scores)
        
        print(f"Epoch {epoch+1}/{num_epochs} - Train Loss: {train_loss:.4f} - Val Loss: {val_loss:.4f} - Val Acc: {acc:.4f}")
        print(f"F1 Scores (Classes 0-5): {f1_scores}")

        # Plotting
        plt.figure(figsize=(15, 5))
        
        plt.subplot(1, 3, 1)
        plt.plot(history['train_loss'], label='Train Loss')
        plt.plot(history['val_loss'], label='Val Loss')
        plt.title('Loss')
        plt.legend()
        
        plt.subplot(1, 3, 2)
        plt.plot(history['val_acc'], label='Val Accuracy')
        plt.title('Accuracy')
        plt.legend()
        
        plt.subplot(1, 3, 3)
        for i in range(6):
            f1_class_i = [epoch_scores[i] if i < len(epoch_scores) else 0.0 for epoch_scores in history['val_f1_scores']]
            plt.plot(f1_class_i, label=f'Class {i}')
        plt.title('F1 Score per Class')
        plt.legend()
        
        plt.tight_layout()
        plt.savefig('epoch_metrics.png')
        plt.close()

    torch.save(model.state_dict(), 'aqiformer_best.pth')
    print("Training Complete. Model saved as aqiformer_best.pth")

if __name__ == '__main__':
    # This matches the new CSV we generate in the AQIFormer.ipynb notebook
    CSV_PATH = '/content/drive/MyDrive/ESW/prepared_dataset_colab.csv' 
    
    # Since prepared_dataset.csv already contains absolute paths to TRAQID 2 images, 
    # img_dir is unused. In Colab, make sure the image paths in the CSV match the Colab filesystem.
    IMG_DIR = '' 
    
    train_model(CSV_PATH, IMG_DIR, num_epochs=50)
