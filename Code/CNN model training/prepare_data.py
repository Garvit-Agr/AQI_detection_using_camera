import os
import pandas as pd
import glob

def prepare_dataset():
    base_dir = os.path.abspath(os.path.join(os.path.dirname(__file__), '..'))
    dataset_dir = os.path.join(base_dir, "TRAQID 2")
    csv_path = os.path.join(dataset_dir, "dataset.csv")
    front_dir = os.path.join(dataset_dir, "front")
    rear_dir = os.path.join(dataset_dir, "rear")
    
    # Read the original CSV
    df = pd.read_csv(csv_path)
    
    # AQI category to integer mapping
    aqi_mapping = {
        'Good': 0,
        'Satisfactory': 1,
        'Moderate': 2,
        'Poor': 3,
        'Very Poor': 4,
        'Severe': 5
    }
    
    # List all available images
    front_images = glob.glob(os.path.join(front_dir, "*.jpg"))
    rear_images = glob.glob(os.path.join(rear_dir, "*.jpg"))
    
    # Extract the image IDs from the filenames (e.g., 000001_16.jpg -> 16)
    # They are formatted as {index}_{image_id}.jpg
    front_map = {int(os.path.basename(p).split('_')[1].split('.')[0]): p for p in front_images}
    rear_map = {int(os.path.basename(p).split('_')[1].split('.')[0]): p for p in rear_images}
    
    # Find rows in the CSV that have both front and rear images
    valid_rows = []
    
    for _, row in df.iterrows():
        img_id = int(row['Image'])
        if img_id in front_map and img_id in rear_map:
            # We have a match
            valid_rows.append({
                'Front_Image': front_map[img_id],
                'Rear_Image': rear_map[img_id],
                'Temperature': row['Temperature'],
                'Humidity': row['Humidity'],
                'Season': row['Season'],
                'Day_or_Night': row['Day_or_Night'],
                'AQI_Class': aqi_mapping[row['aqi_cat']]
            })
            
    # Create the cleaned dataframe
    cleaned_df = pd.DataFrame(valid_rows)
    output_path = os.path.join(base_dir, "prepared_dataset.csv")
    cleaned_df.to_csv(output_path, index=False)
    print(f"Prepared dataset saved to {output_path} with {len(cleaned_df)} samples.")

if __name__ == "__main__":
    prepare_dataset()
