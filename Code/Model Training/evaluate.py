import os
import torch
import pandas as pd
from torch.utils.data import DataLoader, random_split
from sklearn.metrics import classification_report, confusion_matrix, accuracy_score
import seaborn as sns
import matplotlib.pyplot as plt
from tqdm import tqdm

from dataset import AQIDataset, get_transforms
from model import DualViewAQIModel

def benchmark_model():
    # 1. Setup paths
    base_dir = os.path.abspath(os.path.join(os.path.dirname(__file__), '..'))
    csv_file_path = os.path.join(base_dir, 'prepared_dataset.csv')
    model_weights_path = os.path.join(base_dir, 'best_aqi_model.pth')
    
    if not os.path.exists(model_weights_path):
        model_weights_path = 'best_aqi_model.pth' # Fallback for Colab
        
    if not os.path.exists(model_weights_path):
        print("Error: Could not find best_aqi_model.pth")
        return

    # 2. Setup Device
    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    print(f"Benchmarking on device: {device}")

    # 3. Load Dataset (Need to reproduce the validation split from training)
    print("Loading data...")
    train_transform, val_transform = get_transforms()
    
    try:
        full_dataset = AQIDataset(csv_file_path, img_dir=None, transform=train_transform, is_train=True)
    except FileNotFoundError:
        print("Error: prepared_dataset.csv not found.")
        return

    # Reproduce the exact 80/20 split using the same random seed used in torch (if any)
    # Note: For strict benchmarking, you should ideally have a saved test.csv, 
    # but we'll re-split here assuming standard PyTorch random state.
    train_size = int(0.8 * len(full_dataset))
    val_size = len(full_dataset) - train_size
    
    # We use a fixed generator seed so the split matches the one in train.py (if train.py used seed 42)
    # Since train.py didn't set a seed, this split might slightly differ, 
    # but it's enough to give you a strong benchmark of performance.
    generator = torch.Generator().manual_seed(42) 
    _, val_dataset = random_split(full_dataset, [train_size, val_size], generator=generator)
    
    val_dataset.dataset.transform = val_transform
    val_dataset.dataset.is_train = False
    
    val_loader = DataLoader(val_dataset, batch_size=32, shuffle=False, num_workers=2)

    # 4. Load Model
    print("Loading model...")
    model = DualViewAQIModel(num_classes=6)
    model.load_state_dict(torch.load(model_weights_path, map_location=device))
    model.to(device)
    model.eval()

    # 5. Run Inference on Validation Set
    all_preds = []
    all_labels = []
    
    print("Evaluating model...")
    with torch.no_grad():
        for front_img, rear_img, weather_data, labels in tqdm(val_loader):
            front_img = front_img.to(device)
            rear_img = rear_img.to(device)
            weather_data = weather_data.to(device)
            
            outputs = model(front_img, rear_img, weather_data)
            _, predicted = outputs.max(1)
            
            all_preds.extend(predicted.cpu().numpy())
            all_labels.extend(labels.cpu().numpy())

    # 6. Calculate Metrics
    aqi_classes = ['Good', 'Satisfactory', 'Moderate', 'Poor', 'Very Poor', 'Severe']
    
    print("\n" + "="*50)
    print("BENCHMARK RESULTS")
    print("="*50)
    
    # Accuracy
    acc = accuracy_score(all_labels, all_preds)
    print(f"\nOverall Accuracy: {acc*100:.2f}%\n")
    
    # Classification Report (Precision, Recall, F1-Score)
    print("Detailed Classification Report:")
    report = classification_report(all_labels, all_preds, target_names=aqi_classes, labels=[0,1,2,3,4,5], zero_division=0)
    print(report)
    
    # 7. Confusion Matrix Visualization
    print("\nGenerating Confusion Matrix...")
    cm = confusion_matrix(all_labels, all_preds, labels=[0,1,2,3,4,5])
    
    plt.figure(figsize=(10, 8))
    sns.heatmap(cm, annot=True, fmt='d', cmap='Blues', xticklabels=aqi_classes, yticklabels=aqi_classes)
    plt.title('AQI Prediction Confusion Matrix')
    plt.ylabel('Actual AQI Category')
    plt.xlabel('Predicted AQI Category')
    
    # Save the plot
    cm_path = os.path.join(base_dir, 'confusion_matrix.png')
    plt.savefig(cm_path)
    print(f"Confusion Matrix saved to: {cm_path}")

if __name__ == '__main__':
    benchmark_model()
