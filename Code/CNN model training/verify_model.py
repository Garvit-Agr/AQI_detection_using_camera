import torch
from model import DualViewAQIModel

def verify_model():
    print("Initializing DualViewAQIModel...")
    # Initialize the model
    model = DualViewAQIModel(num_classes=6)
    
    # Check if GPU is available
    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    print(f"Using device: {device}")
    
    model = model.to(device)
    model.train() # Set to train mode
    
    # Create dummy tensors representing a batch of data
    batch_size = 16
    
    # Images are 3 channels, 224x224
    front_img_dummy = torch.randn(batch_size, 3, 224, 224).to(device)
    rear_img_dummy = torch.randn(batch_size, 3, 224, 224).to(device)
    
    # Weather data: 4 parameters (Temperature, Humidity, Season, Day_or_Night)
    weather_data_dummy = torch.randn(batch_size, 4).to(device)
    
    print(f"Input tensors created:")
    print(f"- Front Image: {front_img_dummy.shape}")
    print(f"- Rear Image:  {rear_img_dummy.shape}")
    print(f"- Weather:     {weather_data_dummy.shape}")
    
    print("\nPerforming forward pass...")
    try:
        logits = model(front_img_dummy, rear_img_dummy, weather_data_dummy)
        print("Forward pass successful!")
        print(f"Output shape: {logits.shape} (Expected: [{batch_size}, 6])")
        
        if logits.shape == (batch_size, 6):
            print("Output dimensions match the expected [Batch Size, Num Classes].")
        else:
            print("WARNING: Output dimensions do not match expectations.")
            
        # Display memory usage on CUDA
        if device.type == 'cuda':
            print("\nCUDA Memory Summary:")
            print(f"Allocated: {torch.cuda.memory_allocated() / 1024**2:.2f} MB")
            print(f"Cached:    {torch.cuda.memory_reserved() / 1024**2:.2f} MB")
            
    except Exception as e:
        print(f"\nForward pass failed with error:\n{e}")

if __name__ == "__main__":
    verify_model()
