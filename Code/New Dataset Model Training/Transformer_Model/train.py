import torch
import torch.nn as nn
import torch.optim as optim
from torch.cuda.amp import autocast, GradScaler
from sklearn.metrics import f1_score, accuracy_score
import matplotlib.pyplot as plt
import numpy as np
import time
import os

from model import DualViewAQIModel
from dataset import get_dataloaders

# Configuration
CSV_FILE = '/home/dell/ESW/New_TRAQID/New_TRAQID.csv' # Path to your metadata csv
IMG_DIR = '/home/dell/ESW/New_TRAQID'                 # Directory containing the 'front' and 'rear' folders
BATCH_SIZE = 32
PHASE1_EPOCHS = 10
PHASE2_EPOCHS = 40
NUM_CLASSES = 6
DEVICE = torch.device("cuda" if torch.cuda.is_available() else "cpu")

def compute_class_weights(dataloader, num_classes):
    """
    Computes class weights to handle severe class imbalance (e.g. rare 'Good' samples).
    """
    print("Computing class weights...")
    class_counts = np.zeros(num_classes)
    for _, _, _, labels in dataloader:
        for label in labels:
            class_counts[label] += 1
            
    # Avoid division by zero
    class_counts = np.maximum(class_counts, 1)
    weights = 1.0 / class_counts
    weights = weights / np.sum(weights) * num_classes
    return torch.tensor(weights, dtype=torch.float32).to(DEVICE)

def plot_metrics(history, save_path='training_curves.png'):
    """
    Plots Loss, Overall Accuracy, and Class-wise F1 scores per epoch.
    """
    epochs = range(1, len(history['train_loss']) + 1)
    
    plt.figure(figsize=(20, 5))
    
    # 1. Loss Plot
    plt.subplot(1, 3, 1)
    plt.plot(epochs, history['train_loss'], label='Train Loss')
    plt.plot(epochs, history['val_loss'], label='Val Loss')
    plt.title('Training and Validation Loss')
    plt.xlabel('Epoch')
    plt.ylabel('Loss')
    plt.legend()
    
    # 2. Accuracy Plot
    plt.subplot(1, 3, 2)
    plt.plot(epochs, history['train_acc'], label='Train Acc')
    plt.plot(epochs, history['val_acc'], label='Val Acc')
    plt.title('Training and Validation Overall Accuracy')
    plt.xlabel('Epoch')
    plt.ylabel('Accuracy (%)')
    plt.legend()
    
    # 3. Class-wise Validation F1 Score
    plt.subplot(1, 3, 3)
    val_f1 = np.array(history['val_f1']) # shape: (epochs, num_classes)
    class_names = ['Good', 'Satisfactory', 'Moderate', 'Poor', 'Very Poor', 'Severe']
    for i in range(NUM_CLASSES):
        plt.plot(epochs, val_f1[:, i], label=class_names[i])
    plt.title('Validation Class-wise F1 Scores')
    plt.xlabel('Epoch')
    plt.ylabel('F1 Score')
    plt.legend(bbox_to_anchor=(1.05, 1), loc='upper left')
    
    plt.tight_layout()
    plt.savefig(save_path)
    plt.close()

def train_one_epoch(model, dataloader, criterion, optimizer, scaler, epoch, phase):
    model.train()
    running_loss = 0.0
    all_preds = []
    all_labels = []
    
    for i, (front_img, rear_img, weather, labels) in enumerate(dataloader):
        front_img = front_img.to(DEVICE)
        rear_img = rear_img.to(DEVICE)
        weather = weather.to(DEVICE)
        labels = labels.to(DEVICE)
        
        optimizer.zero_grad()
        
        # Automatic Mixed Precision for speed and memory efficiency
        with autocast():
            outputs = model(front_img, rear_img, weather)
            loss = criterion(outputs, labels)
            
        scaler.scale(loss).backward()
        scaler.step(optimizer)
        scaler.update()
        
        running_loss += loss.item()
        
        _, preds = torch.max(outputs, 1)
        all_preds.extend(preds.cpu().numpy())
        all_labels.extend(labels.cpu().numpy())
        
    epoch_loss = running_loss / len(dataloader)
    epoch_acc = accuracy_score(all_labels, all_preds) * 100
    epoch_f1 = f1_score(all_labels, all_preds, average=None, labels=range(NUM_CLASSES))
    
    return epoch_loss, epoch_acc, epoch_f1

@torch.no_grad()
def evaluate(model, dataloader, criterion):
    model.eval()
    running_loss = 0.0
    all_preds = []
    all_labels = []
    
    for front_img, rear_img, weather, labels in dataloader:
        front_img = front_img.to(DEVICE)
        rear_img = rear_img.to(DEVICE)
        weather = weather.to(DEVICE)
        labels = labels.to(DEVICE)
        
        with autocast():
            outputs = model(front_img, rear_img, weather)
            loss = criterion(outputs, labels)
            
        running_loss += loss.item()
        
        _, preds = torch.max(outputs, 1)
        all_preds.extend(preds.cpu().numpy())
        all_labels.extend(labels.cpu().numpy())
        
    epoch_loss = running_loss / len(dataloader)
    epoch_acc = accuracy_score(all_labels, all_preds) * 100
    epoch_f1 = f1_score(all_labels, all_preds, average=None, labels=range(NUM_CLASSES))
    
    return epoch_loss, epoch_acc, epoch_f1

def main():
    print(f"Using device: {DEVICE}")
    
    # 1. Prepare Data Loaders
    train_loader, val_loader, test_loader = get_dataloaders(CSV_FILE, IMG_DIR, BATCH_SIZE)
    
    # 2. Initialize Model
    model = DualViewAQIModel(num_classes=NUM_CLASSES).to(DEVICE)
    
    # 3. Setup Loss Function with Class Weights
    class_weights = compute_class_weights(train_loader, NUM_CLASSES)
    criterion = nn.CrossEntropyLoss(weight=class_weights)
    
    # Setup scaler for AMP
    scaler = GradScaler()
    
    # History tracking for plotting
    history = {
        'train_loss': [], 'val_loss': [],
        'train_acc': [], 'val_acc': [],
        'train_f1': [], 'val_f1': []
    }
    
    best_val_loss = float('inf')
    early_stopping_patience = 7
    patience_counter = 0
    
    # ==========================================
    # PHASE 1: Feature Head Warmup (Freeze Backbone)
    # ==========================================
    print("\n--- Starting Phase 1: Feature Head Warmup (10 Epochs) ---")
    
    # Freeze ResNet backbones
    for param in model.front_branch.backbone.parameters():
        param.requires_grad = False
    for param in model.rear_branch.backbone.parameters():
        param.requires_grad = False
        
    # Optimizer for Phase 1 (only newly added layers)
    optimizer = optim.AdamW(filter(lambda p: p.requires_grad, model.parameters()), lr=1e-4, weight_decay=1e-5)
    
    for epoch in range(1, PHASE1_EPOCHS + 1):
        start_time = time.time()
        
        train_loss, train_acc, train_f1 = train_one_epoch(model, train_loader, criterion, optimizer, scaler, epoch, "Phase 1")
        val_loss, val_acc, val_f1 = evaluate(model, val_loader, criterion)
        
        # Save metrics
        history['train_loss'].append(train_loss); history['val_loss'].append(val_loss)
        history['train_acc'].append(train_acc); history['val_acc'].append(val_acc)
        history['train_f1'].append(train_f1); history['val_f1'].append(val_f1)
        
        # Plot every epoch so we can see real-time progress
        plot_metrics(history)
        
        print(f"Phase 1 - Epoch {epoch}/{PHASE1_EPOCHS} | Time: {time.time()-start_time:.2f}s")
        print(f"Train Loss: {train_loss:.4f} | Acc: {train_acc:.2f}%")
        print(f"Val Loss:   {val_loss:.4f} | Acc: {val_acc:.2f}%")
        
    # ==========================================
    # PHASE 2: End-to-End Fine-Tuning
    # ==========================================
    print("\n--- Starting Phase 2: End-to-End Fine-Tuning (40 Epochs) ---")
    
    # Unfreeze everything
    for param in model.parameters():
        param.requires_grad = True
        
    # Optimizer and Scheduler for Phase 2 (lower learning rate)
    optimizer = optim.AdamW(model.parameters(), lr=5e-5, weight_decay=1e-5)
    scheduler = optim.lr_scheduler.CosineAnnealingLR(optimizer, T_max=PHASE2_EPOCHS)
    
    for epoch in range(1, PHASE2_EPOCHS + 1):
        start_time = time.time()
        
        train_loss, train_acc, train_f1 = train_one_epoch(model, train_loader, criterion, optimizer, scaler, epoch, "Phase 2")
        val_loss, val_acc, val_f1 = evaluate(model, val_loader, criterion)
        scheduler.step()
        
        # Save metrics
        history['train_loss'].append(train_loss); history['val_loss'].append(val_loss)
        history['train_acc'].append(train_acc); history['val_acc'].append(val_acc)
        history['train_f1'].append(train_f1); history['val_f1'].append(val_f1)
        
        # Plot every epoch
        plot_metrics(history)
        
        print(f"Phase 2 - Epoch {epoch}/{PHASE2_EPOCHS} | Time: {time.time()-start_time:.2f}s")
        print(f"Train Loss: {train_loss:.4f} | Acc: {train_acc:.2f}%")
        print(f"Val Loss:   {val_loss:.4f} | Acc: {val_acc:.2f}%")
        
        # Early Stopping and Checkpointing
        if val_loss < best_val_loss:
            best_val_loss = val_loss
            torch.save(model.state_dict(), 'best_model.pth')
            print(">> Saved New Best Model!")
            patience_counter = 0
        else:
            patience_counter += 1
            if patience_counter >= early_stopping_patience:
                print(f"Early stopping triggered after {epoch} epochs in Phase 2!")
                break
                
    print("\nTraining Complete! Final graphs saved to 'training_curves.png'")

if __name__ == '__main__':
    main()
