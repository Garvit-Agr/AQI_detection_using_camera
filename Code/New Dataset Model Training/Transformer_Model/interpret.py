import torch
import cv2
import numpy as np
import matplotlib.pyplot as plt
from pytorch_grad_cam import GradCAM
from pytorch_grad_cam.utils.image import show_cam_on_image
import os
from sklearn.metrics import accuracy_score

from model import DualViewAQIModel
from dataset import get_dataloaders

CSV_FILE = 'New_TRAQID/New_TRAQID.csv'
IMG_DIR = 'New_TRAQID'
DEVICE = torch.device("cuda" if torch.cuda.is_available() else "cpu")
NUM_CLASSES = 6

class FrontCamWrapper(torch.nn.Module):
    """
    Wrapper model to allow Grad-CAM to only calculate gradients with respect
    to the front image, while keeping rear image and weather fixed.
    """
    def __init__(self, base_model, fixed_rear, fixed_weather):
        super().__init__()
        self.base_model = base_model
        self.fixed_rear = fixed_rear
        self.fixed_weather = fixed_weather
        
    def forward(self, front_img):
        return self.base_model(front_img, self.fixed_rear, self.fixed_weather)

class RearCamWrapper(torch.nn.Module):
    """
    Wrapper for rear image Grad-CAM.
    """
    def __init__(self, base_model, fixed_front, fixed_weather):
        super().__init__()
        self.base_model = base_model
        self.fixed_front = fixed_front
        self.fixed_weather = fixed_weather
        
    def forward(self, rear_img):
        return self.base_model(self.fixed_front, rear_img, self.fixed_weather)

def analyze_weather_importance(model):
    """
    Analyzes the absolute weights of the first layer in the Weather MLP
    to determine which of the 4 features the model relies on most.
    Features: [Temp, Humidity, Season, TimeOfDay]
    """
    print("\n--- Weather Feature Importance ---")
    # Get the weights of the first Linear layer in the weather_mlp
    try:
        weights = model.weather_branch.weather_mlp[0].weight.data.cpu().numpy()
        importance = np.mean(np.abs(weights), axis=0)
    except AttributeError:
        # Transformer Model: Extracts weights from WeatherAwareAttention's MLP
        # The input is [tokens, weather_features], so weather features are the last 4 columns
        weights = model.weather_attention.mlp[0].weight.data.cpu().numpy()
        importance = np.mean(np.abs(weights[:, -4:]), axis=0)
    
    features = ['Temperature', 'Humidity', 'Season', 'Time of Day']
    
    plt.figure(figsize=(8, 5))
    plt.bar(features, importance, color=['orange', 'blue', 'green', 'purple'])
    plt.title('Feature Importance in Weather Branch')
    plt.ylabel('Average Absolute Weight')
    plt.savefig('weather_importance.png')
    plt.close()
    
    for feat, imp in zip(features, importance):
        print(f"{feat}: {imp:.4f}")

def generate_gradcam(model, test_loader, num_images=5):
    """
    Generates Grad-CAM heatmaps for the front and rear images of a few test samples.
    """
    print("\n--- Generating Grad-CAM Heatmaps ---")
    
    # We target the last convolutional layer of the ResNet-50 backbone
    # In torchvision's resnet50, layer4 is the final conv block before pooling
    front_target_layers = [model.front_branch.backbone[-1]]
    rear_target_layers = [model.rear_branch.backbone[-1]]
    
    # Fetch a single batch from the test loader
    data_iter = iter(test_loader)
    front_imgs, rear_imgs, weather, labels = next(data_iter)
    
    for i in range(num_images):
        f_img = front_imgs[i].unsqueeze(0).to(DEVICE)
        r_img = rear_imgs[i].unsqueeze(0).to(DEVICE)
        w_data = weather[i].unsqueeze(0).to(DEVICE)
        label = labels[i].item()
        
        # 1. Front Image Grad-CAM
        front_wrapper = FrontCamWrapper(model, r_img, w_data)
        cam_front = GradCAM(model=front_wrapper, target_layers=front_target_layers)
        
        # Calculate grayscale CAM
        grayscale_cam_f = cam_front(input_tensor=f_img, targets=None)[0, :]
        
        # Un-normalize image for display
        rgb_img_f = f_img.squeeze().cpu().numpy().transpose(1, 2, 0)
        mean = np.array([0.485, 0.456, 0.406])
        std = np.array([0.229, 0.224, 0.225])
        rgb_img_f = std * rgb_img_f + mean
        rgb_img_f = np.clip(rgb_img_f, 0, 1)
        
        # Overlay heatmap
        cam_image_f = show_cam_on_image(rgb_img_f, grayscale_cam_f, use_rgb=True)
        
        # 2. Rear Image Grad-CAM
        rear_wrapper = RearCamWrapper(model, f_img, w_data)
        cam_rear = GradCAM(model=rear_wrapper, target_layers=rear_target_layers)
        
        grayscale_cam_r = cam_rear(input_tensor=r_img, targets=None)[0, :]
        
        rgb_img_r = r_img.squeeze().cpu().numpy().transpose(1, 2, 0)
        rgb_img_r = std * rgb_img_r + mean
        rgb_img_r = np.clip(rgb_img_r, 0, 1)
        
        cam_image_r = show_cam_on_image(rgb_img_r, grayscale_cam_r, use_rgb=True)
        
        # Plot side by side
        fig, axs = plt.subplots(1, 2, figsize=(10, 5))
        axs[0].imshow(cam_image_f)
        axs[0].set_title(f"Front Camera Focus\nTrue Label: {label}")
        axs[0].axis('off')
        
        axs[1].imshow(cam_image_r)
        axs[1].set_title(f"Rear Camera Focus\nTrue Label: {label}")
        axs[1].axis('off')
        
        plt.tight_layout()
        save_path = f"gradcam_sample_{i+1}.png"
        plt.savefig(save_path)
        plt.close()
        print(f"Saved {save_path}")

def evaluate_test_set(model, test_loader):
    print("\n--- Evaluating on Test Set (15% Unseen Data) ---")
    model.eval()
    all_preds = []
    all_labels = []
    
    with torch.no_grad():
        for front_img, rear_img, weather, labels in test_loader:
            front_img = front_img.to(DEVICE)
            rear_img = rear_img.to(DEVICE)
            weather = weather.to(DEVICE)
            
            # Note: No autocast here to keep it simple, or we can use it if needed
            outputs = model(front_img, rear_img, weather)
            _, preds = torch.max(outputs, 1)
            
            all_preds.extend(preds.cpu().numpy())
            all_labels.extend(labels.numpy())
            
    test_acc = accuracy_score(all_labels, all_preds) * 100
    print(f"Final Test Accuracy: {test_acc:.2f}%")
    
    # Plot Confusion Matrix
    from sklearn.metrics import confusion_matrix
    import seaborn as sns
    cm = confusion_matrix(all_labels, all_preds)
    plt.figure(figsize=(8, 6))
    class_names = ['Good', 'Satisfactory', 'Moderate', 'Poor', 'Very Poor', 'Severe']
    sns.heatmap(cm, annot=True, fmt='d', cmap='Blues', xticklabels=class_names, yticklabels=class_names)
    plt.title('Confusion Matrix on Test Set')
    plt.ylabel('True Label')
    plt.xlabel('Predicted Label')
    plt.tight_layout()
    plt.savefig('confusion_matrix.png')
    plt.close()
    print("Saved confusion_matrix.png")

def main():
    print("Loading model and data...")
    # Load model
    model = DualViewAQIModel(num_classes=NUM_CLASSES).to(DEVICE)
    
    # Check if best_model.pth exists from training
    if os.path.exists('best_model.pth'):
        model.load_state_dict(torch.load('best_model.pth', map_location=DEVICE))
        print("Loaded 'best_model.pth' successfully.")
    else:
        print("WARNING: 'best_model.pth' not found. Using untrained weights.")
    
    model.eval()
    
    _, _, test_loader = get_dataloaders(CSV_FILE, IMG_DIR, batch_size=8)
    
    # 1. Evaluate Test Set Accuracy
    evaluate_test_set(model, test_loader)

    # 2. Weather Feature Importance
    analyze_weather_importance(model)
    
    # 3. Generate Grad-CAM Heatmaps
    generate_gradcam(model, test_loader, num_images=5)

if __name__ == '__main__':
    main()
