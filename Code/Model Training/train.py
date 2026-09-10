import os
import torch
import torch.nn as nn
import torch.optim as optim
from torch.utils.data import DataLoader, random_split
from torch.cuda.amp import autocast, GradScaler
import numpy as np

# Import our custom modules
from dataset import AQIDataset, get_transforms
from model import DualViewAQIModel

def compute_class_weights(dataset, num_classes=6):
    """
    Computes class weights to handle severe class imbalance in the TRAQID dataset.
    Formula: weight = total_samples / (num_classes * class_samples)
    """
    class_counts = np.zeros(num_classes)
    for _, _, _, label in dataset:
        class_counts[label] += 1
    
    # Avoid division by zero for completely missing classes (shouldn't happen, but safe)
    class_counts[class_counts == 0] = 1 
    
    total_samples = np.sum(class_counts)
    class_weights = total_samples / (num_classes * class_counts)
    
    return torch.tensor(class_weights, dtype=torch.float32)

def train_one_epoch(model, dataloader, criterion, optimizer, scaler, device):
    model.train()
    running_loss = 0.0
    correct = 0
    total = 0
    
    for front_img, rear_img, weather_data, labels in dataloader:
        front_img = front_img.to(device)
        rear_img = rear_img.to(device)
        weather_data = weather_data.to(device)
        labels = labels.to(device)
        
        optimizer.zero_grad()
        
        # Automatic Mixed Precision for faster/memory-efficient training
        with autocast():
            outputs = model(front_img, rear_img, weather_data)
            loss = criterion(outputs, labels)
            
        scaler.scale(loss).backward()
        scaler.step(optimizer)
        scaler.update()
        
        running_loss += loss.item() * front_img.size(0)
        _, predicted = outputs.max(1)
        total += labels.size(0)
        correct += predicted.eq(labels).sum().item()
        
    epoch_loss = running_loss / total
    epoch_acc = 100. * correct / total
    return epoch_loss, epoch_acc

def validate(model, dataloader, criterion, device):
    model.eval()
    running_loss = 0.0
    correct = 0
    total = 0
    
    with torch.no_grad():
        for front_img, rear_img, weather_data, labels in dataloader:
            front_img = front_img.to(device)
            rear_img = rear_img.to(device)
            weather_data = weather_data.to(device)
            labels = labels.to(device)
            
            with autocast():
                outputs = model(front_img, rear_img, weather_data)
                loss = criterion(outputs, labels)
                
            running_loss += loss.item() * front_img.size(0)
            _, predicted = outputs.max(1)
            total += labels.size(0)
            correct += predicted.eq(labels).sum().item()
            
    epoch_loss = running_loss / total
    epoch_acc = 100. * correct / total
    return epoch_loss, epoch_acc

def main():
    # --- Configuration ---
    # The prepared dataset containing absolute image paths and encoded labels
    base_dir = os.path.abspath(os.path.join(os.path.dirname(__file__), '..'))
    csv_file_path = os.path.join(base_dir, 'prepared_dataset.csv')
    
    batch_size = 32
    num_classes = 6
    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    print(f"Using device: {device}")
    
    # Enable cuDNN benchmark for faster training on fixed-size inputs
    if device.type == 'cuda':
        torch.backends.cudnn.benchmark = True
        
    # --- Data Loading ---
    print("Setting up data...")
    train_transform, val_transform = get_transforms()
    
    try:
        # Load dataset (this fits scalers/encoders)
        # We pass None for img_dir because paths are absolute in the CSV
        full_dataset = AQIDataset(csv_file_path, img_dir=None, transform=train_transform, is_train=True)
    except FileNotFoundError:
        print(f"Error: Dataset not found at {csv_file_path}.")
        print("Please run prepare_data.py first to generate the dataset CSV.")
        return

    # Split into train/val (e.g., 80/20 split)
    train_size = int(0.8 * len(full_dataset))
    val_size = len(full_dataset) - train_size
    train_dataset, val_dataset = random_split(full_dataset, [train_size, val_size])
    
    # Fix the transform and scalers for the validation set properly in a real scenario
    # (Here we just use the split for demonstration)
    val_dataset.dataset.transform = val_transform
    val_dataset.dataset.is_train = False # Prevents re-fitting scalers
    
    train_loader = DataLoader(train_dataset, batch_size=batch_size, shuffle=True, num_workers=4, pin_memory=True)
    val_loader = DataLoader(val_dataset, batch_size=batch_size, shuffle=False, num_workers=4, pin_memory=True)
    
    # --- Model Setup ---
    print("Initializing model...")
    model = DualViewAQIModel(num_classes=num_classes).to(device)
    
    # --- Loss Function ---
    print("Computing class weights...")
    class_weights = compute_class_weights(full_dataset, num_classes).to(device)
    print(f"Class Weights: {class_weights}")
    criterion = nn.CrossEntropyLoss(weight=class_weights)
    
    scaler = GradScaler()
    
    # =========================================================================
    # PHASE 1: Feature Head Warmup (Freeze Backbones)
    # =========================================================================
    print("\\n--- Starting Phase 1: Feature Head Warmup (10 Epochs) ---")
    model.freeze_backbones()
    
    # Only optimize parameters that require gradients (the new layers)
    optimizer_p1 = optim.AdamW(filter(lambda p: p.requires_grad, model.parameters()), lr=1e-4, weight_decay=1e-5)
    
    phase1_epochs = 10
    for epoch in range(phase1_epochs):
        train_loss, train_acc = train_one_epoch(model, train_loader, criterion, optimizer_p1, scaler, device)
        val_loss, val_acc = validate(model, val_loader, criterion, device)
        print(f"Phase 1 | Epoch {epoch+1}/{phase1_epochs} | Train Loss: {train_loss:.4f}, Acc: {train_acc:.2f}% | Val Loss: {val_loss:.4f}, Acc: {val_acc:.2f}%")
        
    # =========================================================================
    # PHASE 2: End-to-End Fine-Tuning (Unfreeze Everything)
    # =========================================================================
    print("\\n--- Starting Phase 2: End-to-End Fine-Tuning (40 Epochs) ---")
    model.unfreeze_backbones()
    
    # Optimize all parameters, but with a lower learning rate
    optimizer_p2 = optim.AdamW(model.parameters(), lr=1e-5, weight_decay=1e-5)
    
    # Cosine Annealing Scheduler for Phase 2
    phase2_epochs = 40
    scheduler = optim.lr_scheduler.CosineAnnealingLR(optimizer_p2, T_max=phase2_epochs)
    
    best_val_loss = float('inf')
    
    for epoch in range(phase2_epochs):
        train_loss, train_acc = train_one_epoch(model, train_loader, criterion, optimizer_p2, scaler, device)
        val_loss, val_acc = validate(model, val_loader, criterion, device)
        
        print(f"Phase 2 | Epoch {epoch+1}/{phase2_epochs} | LR: {scheduler.get_last_lr()[0]:.6f} | Train Loss: {train_loss:.4f}, Acc: {train_acc:.2f}% | Val Loss: {val_loss:.4f}, Acc: {val_acc:.2f}%")
        
        # Save best model
        if val_loss < best_val_loss:
            best_val_loss = val_loss
            torch.save(model.state_dict(), 'best_aqi_model.pth')
            print("  --> Model saved!")
            
        scheduler.step()

    print("\\nTraining Complete!")

if __name__ == '__main__':
    main()
