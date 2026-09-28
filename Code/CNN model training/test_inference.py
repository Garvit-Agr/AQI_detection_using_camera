import os
import torch
from PIL import Image
import pandas as pd
from model import DualViewAQIModel
from dataset import get_transforms

def test_single_prediction():
    # 1. Setup paths
    base_dir = os.path.abspath(os.path.join(os.path.dirname(__file__), '..'))
    csv_file_path = os.path.join(base_dir, 'prepared_dataset.csv')
    
    # Try looking for the weights in a few places
    model_weights_path = os.path.join(base_dir, 'best_aqi_model.pth')
    if not os.path.exists(model_weights_path):
        model_weights_path = 'best_aqi_model.pth' # Current dir
        
    if not os.path.exists(model_weights_path):
        print(f"Could not find best_aqi_model.pth! Make sure it's in the project folder.")
        return

    # 2. Setup Device and Model
    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    print(f"Using device: {device}")
    
    model = DualViewAQIModel(num_classes=6)
    model.load_state_dict(torch.load(model_weights_path, map_location=device))
    model.to(device)
    model.eval()
    print("Model weights loaded successfully.")
    
    # 3. Load a test sample
    if not os.path.exists(csv_file_path):
        print("Could not find prepared_dataset.csv!")
        return
        
    df = pd.read_csv(csv_file_path)
    # Let's pick a random row instead of the first one to make it interesting
    sample = df.sample(1).iloc[0]
    
    front_img_path = sample['Front_Image']
    rear_img_path = sample['Rear_Image']
    actual_label = sample['AQI_Class']
    
    # Weather values
    weather_data = torch.tensor([[
        sample['Temperature'], 
        sample['Humidity'], 
        0.0, # Season placeholder
        0.0  # Day/Night placeholder
    ]], dtype=torch.float32).to(device)

    # 4. Process Images
    _, val_transform = get_transforms()
    
    # Check if images exist (Colab uses different absolute paths, so fallback to local if needed)
    if not os.path.exists(front_img_path):
        # Fallback for local testing if path is from Colab
        img_name = os.path.basename(front_img_path)
        front_img_path = os.path.join(base_dir, 'TRAQID 2', 'front', img_name)
        rear_img_path = os.path.join(base_dir, 'TRAQID 2', 'rear', os.path.basename(rear_img_path))
        
    if not os.path.exists(front_img_path):
        print(f"Error: Could not find image at {front_img_path}")
        return

    front_img = Image.open(front_img_path).convert('RGB')
    rear_img = Image.open(rear_img_path).convert('RGB')
    
    front_tensor = val_transform(front_img).unsqueeze(0).to(device)
    rear_tensor = val_transform(rear_img).unsqueeze(0).to(device)

    # 5. Run Inference
    print("\nRunning Inference on a random image from the dataset...")
    with torch.no_grad():
        output = model(front_tensor, rear_tensor, weather_data)
        probabilities = torch.nn.functional.softmax(output, dim=1)[0]
        predicted_class = torch.argmax(probabilities).item()
        
    # Mapping back to words
    aqi_classes = ['Good', 'Satisfactory', 'Moderate', 'Poor', 'Very Poor', 'Severe']
    
    print("\n--- RESULTS ---")
    print(f"Actual AQI Category:    {aqi_classes[actual_label]} (Class {actual_label})")
    print(f"Predicted AQI Category: {aqi_classes[predicted_class]} (Class {predicted_class})")
    print("\nClass Probabilities:")
    for i, class_name in enumerate(aqi_classes):
        print(f"  {class_name:15s}: {probabilities[i].item()*100:.2f}%")

if __name__ == '__main__':
    test_single_prediction()
