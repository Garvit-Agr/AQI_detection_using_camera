#!/bin/bash
# Simple script to bundle the converted model and labels for Android

echo "Bundling resnet18.zip..."

mkdir -p resnet18
cd resnet18

# Copy the DLC model and labels we generated in Part 1
cp ../../../Part1_Setup_and_Model_Conversion/model_float.dlc ./model.dlc
cp ../../../Part1_Setup_and_Model_Conversion/imagenet_slim_labels.txt ./labels.txt 2>/dev/null || echo "Labels missing, skipping"

# Create the zip file
zip -r resnet18.zip ./*
mkdir -p ../app/src/main/res/raw/
cp resnet18.zip ../app/src/main/res/raw/

cd ..
rm -rf ./resnet18
echo "Done! resnet18.zip is now in app/src/main/res/raw/"
