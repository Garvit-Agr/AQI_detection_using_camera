//============================================================================
// Copyright (c) 2024 Qualcomm Innovation Center, Inc. All rights reserved.
// SPDX-License-Identifier: BSD-3-Clause-Clear
//============================================================================

package com.qcom.aistack_objdetect;

import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import androidx.appcompat.app.AppCompatActivity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.RadioGroup;
import android.widget.Spinner;
import android.widget.TextView;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import android.graphics.BitmapFactory;
import android.widget.Toast;
import java.io.IOException;
import org.opencv.android.OpenCVLoader;
import org.opencv.core.Mat;
import org.opencv.android.Utils;
import java.util.Arrays;

public class HomeScreenActivity extends AppCompatActivity {

    static {
        runtime_var = 'C';
        dlc_name = "libqnn_resnet.so";
        System.loadLibrary("objectdetectionYoloNas"); // Keeping the same library name if using QIDK boilerplate
    }

    public static char runtime_var;
    public static String dlc_name;
    
    private static final int PICK_IMAGE_FRONT = 1;
    private static final int PICK_IMAGE_REAR = 2;

    Spinner modelSpinner;
    Spinner backendSpinner;
    
    Button btnSelectFront;
    Button btnSelectRear;
    Button btnRunModel;
    Button btnTestRandom;
    String expectedCategory = null;
    
    ImageView ivFront;
    ImageView ivRear;
    TextView tvResult;
    
    EditText etTemp;
    EditText etHum;
    Spinner spinnerDay;
    Spinner spinnerSeason;
    
    Bitmap frontBitmap;
    Bitmap rearBitmap;

    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        OpenCVLoader.initDebug();
        setContentView(R.layout.activity_home_screen);

        modelSpinner = findViewById(R.id.model_spinner);
        backendSpinner = findViewById(R.id.backend_spinner);

        
        btnSelectFront = findViewById(R.id.btn_select_front);
        btnSelectRear = findViewById(R.id.btn_select_rear);
        btnRunModel = findViewById(R.id.btn_run_model);
        btnTestRandom = findViewById(R.id.btn_test_random);
        
        ivFront = findViewById(R.id.iv_front);
        ivRear = findViewById(R.id.iv_rear);
        tvResult = findViewById(R.id.tv_result);
        
        etTemp = findViewById(R.id.et_temp);
        etHum = findViewById(R.id.et_hum);
        spinnerDay = findViewById(R.id.spinner_day);
        spinnerSeason = findViewById(R.id.spinner_season);

        setupSpinner();


        
        btnSelectFront.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
            startActivityForResult(intent, PICK_IMAGE_FRONT);
        });

        
        btnTestRandom.setOnClickListener(v -> {
            new Thread(() -> {
                try {
                    File csvFile = new File(getFilesDir().getAbsolutePath() + "/New_TRAQID.csv");
                    if (!csvFile.exists()) {
                        runOnUiThread(() -> tvResult.setText("CSV not found at " + csvFile.getAbsolutePath()));
                        return;
                    }
                    
                    List<String> lines = new ArrayList<>();
                    try (BufferedReader br = new BufferedReader(new FileReader(csvFile))) {
                        String line;
                        boolean first = true;
                        while ((line = br.readLine()) != null) {
                            if (first) { first = false; continue; }
                            lines.add(line);
                        }
                    }
                    
                    if (lines.isEmpty()) {
                        runOnUiThread(() -> tvResult.setText("CSV is empty!"));
                        return;
                    }
                    
                    String randomLine = lines.get(new Random().nextInt(lines.size()));
                    String[] parts = randomLine.split(",");
                    // created_at(0),Image(1),PM2.5(2),PM10(3),Temperature(4),Humidity(5),aqi(6),Season(7),Day_or_Night(8),aqi_cat(9)
                    
                    String imageId = parts[1];
                    String temp = parts[4];
                    String hum = parts[5];
                    String seasonStr = parts[7];
                    String donStr = parts[8];
                    String aqiCat = parts[9];
                    
                    float seasonVal = 0; // Monsoon
                    if (seasonStr.equalsIgnoreCase("Summer")) seasonVal = 1;
                    else if (seasonStr.equalsIgnoreCase("Winter")) seasonVal = 2;
                    
                    float donVal = donStr.equalsIgnoreCase("Night") ? 1 : 0;
                    
                    String frontPath = getFilesDir().getAbsolutePath() + "/New_front/" + imageId + ".png";
                    String rearPath = getFilesDir().getAbsolutePath() + "/New_rear/" + imageId + ".png";
                    
                    Bitmap fBitmap = BitmapFactory.decodeFile(frontPath);
                    Bitmap rBitmap = BitmapFactory.decodeFile(rearPath);
                    
                    float finalSeasonVal = seasonVal;
                    float finalDonVal = donVal;
                    
                    runOnUiThread(() -> {
                        if (fBitmap != null && rBitmap != null) {
                            frontBitmap = fBitmap;
                            rearBitmap = rBitmap;
                            ivFront.setImageBitmap(frontBitmap);
                            ivRear.setImageBitmap(rearBitmap);
                            etTemp.setText(temp);
                            etHum.setText(hum);
                            // Map to spinner indices
                            // Season: 0=Monsoon, 1=Summer, 2=Winter
                            int seasonIdx = 0;
                            if (finalSeasonVal == 1.0f) seasonIdx = 1;
                            else if (finalSeasonVal == 2.0f) seasonIdx = 2;
                            spinnerSeason.setSelection(seasonIdx);
                            
                            // Day: 0=Day, 1=Night
                            int dayIdx = (finalDonVal == 1.0f) ? 1 : 0;
                            spinnerDay.setSelection(dayIdx);
                            expectedCategory = aqiCat;
                            tvResult.setText("Loaded Image ID: " + imageId + "\nExpected: " + expectedCategory);
                        } else {
                            tvResult.setText("Failed to load images for ID: " + imageId);
                        }
                    });
                    
                } catch (Exception e) {
                    e.printStackTrace();
                    runOnUiThread(() -> tvResult.setText("Error loading random data: " + e.getMessage()));
                }
            }).start();
        });

        btnSelectRear.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
            startActivityForResult(intent, PICK_IMAGE_REAR);
        });
        
        btnRunModel.setOnClickListener(v -> {
            if (frontBitmap == null || rearBitmap == null) {
                tvResult.setText("Please select both front and rear images.");
                return;
            }
            tvResult.setText("Loading AQI Model...");
            
            new Thread(() -> {
                try {
                    QNNHelper qnnHelper = new QNNHelper(getApplication());
                    String backend = (runtime_var == 'D') ? "libQnnHtp.so" : (runtime_var == 'G') ? "libQnnGpu.so" : "libQnnCpu.so";
                    runOnUiThread(() -> tvResult.setText("Loading AQI Model into Memory..."));
                    boolean isLoaded = qnnHelper.loadingMODELS(backend, dlc_name, "high_perf");
                    
                    if (!isLoaded) {
                        runOnUiThread(() -> tvResult.setText("Error loading model!"));
                        return;
                    }
                    
                    runOnUiThread(() -> tvResult.setText("Preprocessing Images..."));
                    Mat frontMat = new Mat();
                    Utils.bitmapToMat(frontBitmap, frontMat);
                    
                    Mat rearMat = new Mat();
                    Utils.bitmapToMat(rearBitmap, rearMat);
                    
                    float temp = 25.0f;
                    float hum = 60.0f;
                    float season = 0.0f;
                    float day = 0.0f;
                    
                    try { if (!etTemp.getText().toString().isEmpty()) temp = Float.parseFloat(etTemp.getText().toString()); } catch (Exception e) {}
                    try { if (!etHum.getText().toString().isEmpty()) hum = Float.parseFloat(etHum.getText().toString()); } catch (Exception e) {}
                    try {
                        String selSeason = spinnerSeason.getSelectedItem().toString();
                        if (selSeason.equals("Monsoon")) season = 0.0f;
                        else if (selSeason.equals("Summer")) season = 1.0f;
                        else if (selSeason.equals("Winter")) season = 2.0f;
                    } catch (Exception e) {}
                    try {
                        String selDay = spinnerDay.getSelectedItem().toString();
                        day = selDay.equals("Night") ? 1.0f : 0.0f;
                    } catch (Exception e) {}
                    
                    float[] weatherData = {temp, hum, season, day};
                    
                    runOnUiThread(() -> tvResult.setText("Running AQI Inference..."));
                    long startTime = System.currentTimeMillis();
                    float[] aqiProbs = qnnHelper.inferAQI(frontMat.getNativeObjAddr(), rearMat.getNativeObjAddr(), weatherData);
                    long endTime = System.currentTimeMillis();
                    
                    runOnUiThread(() -> tvResult.setText("Unloading Model..."));
                    qnnHelper.unloadQNN();
                    
                    runOnUiThread(() -> {
                        if (aqiProbs != null && aqiProbs.length == 5) {
                            // The model outputs raw logits, so we apply Softmax to convert them to probabilities
                            float maxLogit = aqiProbs[0];
                            for (int i = 1; i < 5; i++) {
                                if (aqiProbs[i] > maxLogit) {
                                    maxLogit = aqiProbs[i];
                                }
                            }
                            
                            float sumExp = 0.0f;
                            float[] softmaxProbs = new float[5];
                            for (int i = 0; i < 5; i++) {
                                softmaxProbs[i] = (float) Math.exp(aqiProbs[i] - maxLogit);
                                sumExp += softmaxProbs[i];
                            }
                            for (int i = 0; i < 5; i++) {
                                softmaxProbs[i] /= sumExp;
                            }

                            String[] categories = {"Good", "Satisfactory", "Moderate", "Poor", "Severe"};
                            int maxIndex = 0;
                            float maxProb = softmaxProbs[0];
                            for (int i = 1; i < 5; i++) {
                                if (softmaxProbs[i] > maxProb) {
                                    maxProb = softmaxProbs[i];
                                    maxIndex = i;
                                }
                            }
                            
                            String predCat = categories[maxIndex];
                            String matchStr = "";
                            if (expectedCategory != null) {
                                boolean isCorrect = predCat.equalsIgnoreCase(expectedCategory);
                                matchStr = "\n\nActual Category: " + expectedCategory + "\nMatch: " + (isCorrect ? "✅ Correct" : "❌ Wrong");
                            }
                            
                            String resultStr = String.format(
                                    "--- Model Predictions ---\n\n" +
                                    "Predicted Category: %s\n" +
                                    "Confidence: %.2f%%" + matchStr + "\n\n" +
                                    "Class Probabilities:\n" +
                                    "Good: %.2f%%\n" +
                                    "Satisfactory: %.2f%%\n" +
                                    "Moderate: %.2f%%\n" +
                                    "Poor: %.2f%%\n" +
                                    "Severe: %.2f%%\n\n" +
                                    "--- Performance ---\n" +
                                    "Inference Time: %d ms",
                                    predCat, maxProb * 100,
                                    softmaxProbs[0] * 100, softmaxProbs[1] * 100, softmaxProbs[2] * 100, softmaxProbs[3] * 100, softmaxProbs[4] * 100,
                                    (endTime - startTime));
                            tvResult.setText(resultStr);
                        } else {
                            tvResult.setText("Inference returned invalid output.");
                        }
                    });
                } catch (Exception e) {
                    e.printStackTrace();
                    runOnUiThread(() -> tvResult.setText("Error during inference."));
                }
            }).start();
        });
    }

    private void setupSpinner() {
        String[] models = {"ResNet-50", "MobileNetV3", "AQIformer"};
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this,
                R.layout.spinner_item,
                models
        );
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        modelSpinner.setAdapter(adapter);

        String[] backends = {"CPU", "GPU"};
        ArrayAdapter<String> backendAdapter = new ArrayAdapter<>(
                this,
                R.layout.spinner_item,
                backends
        );
        backendAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        backendSpinner.setAdapter(backendAdapter);

        String[] days = {"Day", "Night"};
        ArrayAdapter<String> dayAdapter = new ArrayAdapter<>(this, R.layout.spinner_item, days);
        dayAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerDay.setAdapter(dayAdapter);

        String[] seasons = {"Monsoon", "Summer", "Winter"};
        ArrayAdapter<String> seasonAdapter = new ArrayAdapter<>(this, R.layout.spinner_item, seasons);
        seasonAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerSeason.setAdapter(seasonAdapter);

        modelSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position == 0) {
                    dlc_name = "libqnn_resnet.so";
                } else if (position == 1) {
                    dlc_name = "libqnn_mobilenet.so";
                } else {
                    dlc_name = "libqnn_transformer.so";
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
                dlc_name = "libqnn_resnet.so";
            }
        });

        backendSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position == 0) {
                    runtime_var = 'C';
                } else if (position == 1) {
                    runtime_var = 'G';
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
                runtime_var = 'C';
            }
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try {
                Bitmap bitmap = MediaStore.Images.Media.getBitmap(getContentResolver(), uri);
                                if (requestCode == PICK_IMAGE_FRONT) {
                    frontBitmap = bitmap;
                    ivFront.setImageBitmap(bitmap);
                    expectedCategory = null;
                } else if (requestCode == PICK_IMAGE_REAR) {
                    rearBitmap = bitmap;
                    ivRear.setImageBitmap(bitmap);
                }
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
    }

    public void startMainActivity() {
        Intent i = new Intent(this, MainActivity.class);
        Bundle args = new Bundle();
        args.putChar("key", runtime_var);
        args.putCharSequence("selected_dlc_name", dlc_name);
        i.putExtras(args);
        startActivity(i);
    }
}
