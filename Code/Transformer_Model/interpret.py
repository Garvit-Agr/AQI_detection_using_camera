import torch
import torch.nn as nn
from torch.utils.data import DataLoader
from sklearn.model_selection import train_test_split
from sklearn.metrics import accuracy_score, f1_score, classification_report, confusion_matrix
from tqdm import tqdm
import pandas as pd
import matplotlib.pyplot as plt
import seaborn as sns
import os

from dataset import AQITransformerDataset, get_transforms
from model import AQIFormer

def evaluate_model(csv_path, img_dir, model_weights_path):
    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    print(f"Using device: {device}")
    
    # We need to recreate the exact same train/val/test split to get the exact same test dataset
    # This must match the splitting logic in train.py precisely
    df = pd.read_csv(csv_path)
    
    # 70-15-15 Split
    train_df, temp_df = train_test_split(df, test_size=0.30, random_state=42, stratify=df['AQI_Class'])
    val_df, test_df = train_test_split(temp_df, test_size=0.50, random_state=42, stratify=temp_df['AQI_Class'])
    
    print(f"Test Set Size: {len(test_df)} samples")
    
    train_csv = 'train_data.csv'
    test_csv = 'test_data.csv'
    
    train_df.to_csv(train_csv, index=False)
    test_df.to_csv(test_csv, index=False)
    
    train_transform, val_transform = get_transforms()
    
    # We need train_dataset just to fit the scalers/encoders
    train_dataset = AQITransformerDataset(train_csv, img_dir, transform=train_transform, is_train=True)
    
    test_dataset = AQITransformerDataset(
        test_csv, img_dir, transform=val_transform, is_train=False, 
        scaler=train_dataset.scaler, 
        season_encoder=train_dataset.season_encoder, 
        don_encoder=train_dataset.don_encoder
    )
    
    test_loader = DataLoader(test_dataset, batch_size=16, shuffle=False, num_workers=2)
    
    # Load Model
    model = AQIFormer().to(device)
    if os.path.exists(model_weights_path):
        model.load_state_dict(torch.load(model_weights_path, map_location=device))
        print(f"Loaded weights from {model_weights_path}")
    else:
        print(f"Error: Could not find weights at {model_weights_path}. Did you finish training?")
        return
        
    model.eval()
    criterion = nn.CrossEntropyLoss()
    
    test_loss = 0.0
    all_preds = []
    all_labels = []
    
    print("\n--- Evaluating on Test Dataset (15% Unseen Data) ---")
    with torch.no_grad():
        for front_img, rear_img, weather_data, aqi_label, season_label, don_label in tqdm(test_loader, desc="Testing"):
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
            test_loss += total_loss.item()
            
            _, preds = torch.max(aqi_logits, 1)
            
            all_preds.extend(preds.cpu().numpy())
            all_labels.extend(aqi_label.cpu().numpy())
            
    # Metrics Calculation
    test_acc = accuracy_score(all_labels, all_preds)
    test_f1 = f1_score(all_labels, all_preds, average=None)
    test_f1_macro = f1_score(all_labels, all_preds, average='macro')
    
    print(f"\nFinal Test Loss: {test_loss / len(test_loader):.4f}")
    print(f"Final Test Accuracy: {test_acc:.4f}")
    print(f"Final Test F1 Scores (Per Class): {test_f1}")
    print(f"Final Test F1 Macro: {test_f1_macro:.4f}")
    
    print("\nClassification Report:")
    print(classification_report(all_labels, all_preds))
    
    # Plot Confusion Matrix
    cm = confusion_matrix(all_labels, all_preds)
    plt.figure(figsize=(10, 8))
    sns.heatmap(cm, annot=True, fmt='d', cmap='Blues')
    plt.title('Confusion Matrix on 15% Unseen Test Data')
    plt.ylabel('True AQI Class')
    plt.xlabel('Predicted AQI Class')
    plt.tight_layout()
    plt.savefig('test_confusion_matrix.png')
    plt.close()
    
    # Get precision, recall, f1 for plotting
    report = classification_report(all_labels, all_preds, output_dict=True)
    classes = [str(i) for i in range(6) if str(i) in report]
    
    precisions = [report[c]['precision'] for c in classes]
    recalls = [report[c]['recall'] for c in classes]
    f1s = [report[c]['f1-score'] for c in classes]
    
    # Plot F1 Scores per Class
    plt.figure(figsize=(10, 5))
    plt.bar(classes, f1s, color='skyblue')
    plt.title('Test F1-Score per AQI Class')
    plt.xlabel('AQI Class')
    plt.ylabel('F1 Score')
    plt.ylim(0, 1.05)
    plt.grid(axis='y', linestyle='--', alpha=0.7)
    for i, v in enumerate(f1s):
        plt.text(i, v + 0.02, f"{v:.2f}", ha='center')
    plt.tight_layout()
    plt.savefig('test_f1_scores.png')
    plt.close()
    
    # Plot Precision and Recall per Class
    import numpy as np
    x = np.arange(len(classes))
    width = 0.35
    
    fig, ax = plt.subplots(figsize=(12, 6))
    ax.bar(x - width/2, precisions, width, label='Precision', color='lightgreen')
    ax.bar(x + width/2, recalls, width, label='Recall', color='salmon')
    
    ax.set_ylabel('Scores')
    ax.set_title('Test Precision and Recall per AQI Class')
    ax.set_xticks(x)
    ax.set_xticklabels(classes)
    ax.legend()
    
    for i in range(len(classes)):
        ax.text(x[i] - width/2, precisions[i] + 0.02, f"{precisions[i]:.2f}", ha='center', fontsize=9)
        ax.text(x[i] + width/2, recalls[i] + 0.02, f"{recalls[i]:.2f}", ha='center', fontsize=9)
        
    plt.ylim(0, 1.05)
    plt.grid(axis='y', linestyle='--', alpha=0.7)
    plt.tight_layout()
    plt.savefig('test_precision_recall.png')
    plt.close()

    # Plot Class-Wise Accuracy (Recall / True Positive Rate per class)
    plt.figure(figsize=(10, 5))
    plt.bar(classes, recalls, color='mediumpurple')
    plt.title(f'Test Accuracy per AQI Class (Overall Accuracy: {test_acc*100:.2f}%)')
    plt.xlabel('AQI Class')
    plt.ylabel('Accuracy (True Positive Rate)')
    plt.ylim(0, 1.05)
    plt.grid(axis='y', linestyle='--', alpha=0.7)
    for i, v in enumerate(recalls):
        plt.text(i, v + 0.02, f"{v:.2f}", ha='center')
    plt.tight_layout()
    plt.savefig('test_class_accuracy.png')
    plt.close()
    
    print("==================================================")
    print(f"🎯 OVERALL TEST ACCURACY: {test_acc*100:.2f}%")
    print("==================================================")
    
    print("Saved evaluation graphs: test_confusion_matrix.png, test_f1_scores.png, test_precision_recall.png, test_class_accuracy.png")


if __name__ == '__main__':
    # In Colab, update to your actual CSV path
    CSV_PATH = '/content/drive/MyDrive/ESW/prepared_dataset_colab.csv' 
    IMG_DIR = '' 
    WEIGHTS_PATH = 'aqiformer_best.pth'
    
    evaluate_model(CSV_PATH, IMG_DIR, WEIGHTS_PATH)
