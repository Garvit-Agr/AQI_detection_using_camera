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
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.RadioGroup;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.ScrollView;
import java.io.BufferedReader;
import android.util.Log;
import java.io.File;
import java.io.FileReader;
import java.io.InputStream;
import java.io.FileOutputStream;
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
import java.util.Collections;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.BackgroundColorSpan;

public class HomeScreenActivity extends AppCompatActivity {

    static {
        runtime_var = 'D'; // Default to Hexagon NPU / DSP
        dlc_name = "libqnn_transformer_ml.so";   // Transformer + ML is the standard model
        System.loadLibrary("objectdetectionYoloNas"); // Keeping the same library name if using QIDK boilerplate
    }

    public static char runtime_var;
    /** Set by LiveActivity: it loaded its own model on the NPU, so ours must be reloaded before the next run. */
    public static volatile boolean npuModelChangedElsewhere = false;
    public static String dlc_name;
    
    private QNNHelper qnnHelper = null;
    private String currentLoadedBackend = null;
    private String currentLoadedModel = null;
    // Set only by the adb test hook: QNN profiling level for the next benchmark (0 off, 1 basic, 2 detailed per op)
    // and how many test samples it uses (0 = all).
    private int profileLevel = 0, benchLimit = 0;
    private String currentLoadedPerf = null;
    
    private static final int PICK_IMAGE_FRONT = 1;
    private static final int PICK_IMAGE_REAR = 2;

    Spinner modelSpinner;
    ChoiceGroup backendChoice;   // NPU | GPU | CPU
    ChoiceGroup powerChoice;     // Auto | Burst | Power saver
    ChoiceGroup taskChoice;      // Run model | Random image | Benchmark
    
    View btnSelectFront;   // the Front image tile
    View btnSelectRear;    // the Rear image tile
    Button btnRunModel;
    Button btnTestRandom;
    Button btnClearData;
    Button btnBenchmarkAccuracy;
    Spinner pipelineSpinner;     // NPU | GPU | CPU (one at a time) | NPU + CPU | NPU + GPU + CPU
    ResultView resultView;
    String expectedCategory = null;
    
    ImageView ivFront;
    ImageView ivRear;
    TextView tvResult;
    ScrollView scrollView;
    
    EditText etTemp;
    EditText etHum;
    ChoiceGroup spinnerDay;      // Day / Night buttons
    ChoiceGroup spinnerSeason;   // Summer / Winter / Monsoon buttons
    
    Bitmap frontBitmap;
    Bitmap rearBitmap;

    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        OpenCVLoader.initDebug();
        setContentView(R.layout.activity_home_screen);

        modelSpinner = findViewById(R.id.model_spinner);
        backendChoice = new ChoiceGroup(findViewById(R.id.seg_backend),
                new int[]{R.id.rb_npu, R.id.rb_gpu, R.id.rb_cpu}, new String[]{"NPU", "GPU", "CPU"});
        powerChoice = new ChoiceGroup(findViewById(R.id.seg_power),
                new int[]{R.id.rb_auto, R.id.rb_burst, R.id.rb_saver},
                new String[]{"Auto", "Burst", "Power saver"});

        
        btnSelectFront = findViewById(R.id.tile_front);
        btnSelectRear = findViewById(R.id.tile_rear);
        btnRunModel = findViewById(R.id.btn_run_model);
        btnTestRandom = findViewById(R.id.btn_test_random);
        taskChoice = new ChoiceGroup(findViewById(R.id.seg_task),
                new int[]{R.id.rb_task_run, R.id.rb_task_random, R.id.rb_task_bench},
                new String[]{"Run model", "Random image", "Benchmark"});
        taskChoice.setListener(this::showTask);
        setUpCutoff();
        showTask(0);
        btnClearData = findViewById(R.id.btn_clear_data);
        btnBenchmarkAccuracy = findViewById(R.id.btn_benchmark_accuracy);
        pipelineSpinner = findViewById(R.id.pipeline_spinner);
        
        ivFront = findViewById(R.id.iv_front);
        ivRear = findViewById(R.id.iv_rear);
        tvResult = findViewById(R.id.tv_result);
        scrollView = findViewById(R.id.scroll_view);
        
        etTemp = findViewById(R.id.et_temp);
        etHum = findViewById(R.id.et_hum);
        spinnerDay = new ChoiceGroup((RadioGroup) findViewById(R.id.tg_day),
                new int[]{R.id.btn_day, R.id.btn_night}, new String[]{"Day", "Night"});
        spinnerSeason = new ChoiceGroup((RadioGroup) findViewById(R.id.tg_season),
                new int[]{R.id.btn_summer, R.id.btn_winter, R.id.btn_monsoon}, new String[]{"Summer", "Winter", "Monsoon"});
        resultView = new ResultView(this, (LinearLayout) findViewById(R.id.result_container));
        // Hide the status line when it is empty, so it leaves no gap above a result
        tvResult.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence c, int a, int b, int d) { }
            public void onTextChanged(CharSequence c, int a, int b, int d) { }
            public void afterTextChanged(android.text.Editable e) { tvResult.setVisibility(e.length() == 0 ? View.GONE : View.VISIBLE); }
        });

        setupSpinner();
        if (getIntent() != null && getIntent().getBooleanExtra("bench_only", false)) benchmarkOnly();
        startBenchFromIntent(getIntent());


        
        btnSelectFront.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
            startActivityForResult(intent, PICK_IMAGE_FRONT);
        });

        
        btnTestRandom.setOnClickListener(v -> {
            hideKeyboard();
            resultView.clear();
            new Thread(() -> {
                try {
                    File testSplitFile = new File(getFilesDir().getAbsolutePath() + "/test_split.csv");
                    File csvFile = testSplitFile.exists() ? testSplitFile : new File(getFilesDir().getAbsolutePath() + "/New_TRAQID.csv");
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
                    
                    float seasonVal = 2.0f; // Monsoon
                    if (seasonStr.equalsIgnoreCase("Summer")) seasonVal = 0.0f;
                    else if (seasonStr.equalsIgnoreCase("Winter")) seasonVal = 1.0f;
                    
                    float donVal = donStr.equalsIgnoreCase("Night") ? 1.0f : 0.0f;
                    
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
                            // Map to spinner indices (Summer=0, Winter=1, Monsoon=2)
                            int seasonIdx = 2; // Monsoon default
                            if (finalSeasonVal == 0.0f) seasonIdx = 0; // Summer
                            else if (finalSeasonVal == 1.0f) seasonIdx = 1; // Winter
                            spinnerSeason.setSelection(seasonIdx);
                            
                            // Day: 0=Day, 1=Night
                            int dayIdx = (finalDonVal == 1.0f) ? 1 : 0;
                            spinnerDay.setSelection(dayIdx);
                            expectedCategory = aqiCat;
                            tvResult.setText("Loaded test sample " + imageId + " (true label: " + expectedCategory + "). Running...");
                            btnRunModel.performClick();             // show the photos and weather, then run on them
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
        
        btnClearData.setOnClickListener(v -> {
            frontBitmap = null;
            rearBitmap = null;
            ivFront.setImageBitmap(null);
            ivRear.setImageBitmap(null);
            
            etTemp.setText("");
            etHum.setText("");
            
            spinnerSeason.setSelection(2); // Monsoon
            spinnerDay.setSelection(0);
            
            expectedCategory = null;
            tvResult.setText("Choose images and run the model.");
            resultView.clear();
        });

        // Drive mode and the live pipeline load their own model on the NPU, so free ours first
        findViewById(R.id.btn_live_pipeline).setOnClickListener(v -> openFreeingNpu(v, LivePipelineActivity.class));
        findViewById(R.id.btn_project_demo).setOnClickListener(v -> openFreeingNpu(v, DemoActivity.class));
        findViewById(R.id.btn_recorded_drive).setOnClickListener(v -> openFreeingNpu(v, RecordedDriveActivity.class));
        findViewById(R.id.btn_latency_test).setOnClickListener(v -> openFreeingNpu(v, LatencyTestActivity.class));
        findViewById(R.id.btn_drive_mode).setOnClickListener(v -> {
            v.setEnabled(false);
            new Thread(() -> {
                if (qnnHelper != null) {
                    qnnHelper.unloadQNN();
                    qnnHelper = null;
                    currentLoadedBackend = null;
                    currentLoadedModel = null;
                    currentLoadedPerf = null;
                }
                runOnUiThread(() -> {
                    v.setEnabled(true);
                    startActivity(new Intent(this, DriveActivity.class));
                });
            }).start();
        });

        btnBenchmarkAccuracy.setOnClickListener(v -> {
            hideKeyboard();
            resultView.clear();
            String procLabel = ((runtime_var == 'D') ? "NPU" : (runtime_var == 'G') ? "GPU" : "CPU");
            tvResult.setText("Initializing Benchmark on " + procLabel + " (15% Test Split)...");
            new Thread(() -> {
                try {
                    File testSplitFile = new File(getFilesDir().getAbsolutePath() + "/test_split.csv");
                    if (!testSplitFile.exists()) {
                        try (InputStream is = getAssets().open("test_split.csv");
                             FileOutputStream fos = new FileOutputStream(testSplitFile)) {
                            byte[] buf = new byte[8192];
                            int len;
                            while ((len = is.read(buf)) != -1) {
                                fos.write(buf, 0, len);
                            }
                        } catch (Exception ignored) {}
                    }
                    File csvFile = testSplitFile.exists() ? testSplitFile : new File(getFilesDir().getAbsolutePath() + "/New_TRAQID.csv");
                    if (!csvFile.exists()) {
                        runOnUiThread(() -> tvResult.setText("CSV not found at " + csvFile.getAbsolutePath() + "\nPlease ensure dataset is pushed to app storage."));
                        return;
                    }

                    String backend = ((runtime_var == 'D') ? "libQnnHtp.so" : (runtime_var == 'G') ? "libQnnGpu.so" : "libQnnCpu.so");
                    final int profiling = profileLevel;
                    if (profiling > 0) {                 // profiling is set when the model loads, so load it again
                        QNNHelper.setProfilingLevel(profiling);
                        currentLoadedModel = null;
                    }
                    if (qnnHelper == null || !backend.equals(currentLoadedBackend) || !dlc_name.equals(currentLoadedModel) || !selectedPerfProfile().equals(currentLoadedPerf)) {
                        if (qnnHelper != null) {
                            runOnUiThread(() -> tvResult.setText("Switching Backend..."));
                            qnnHelper.unloadQNN();
                            qnnHelper = null;
                        }
                        qnnHelper = new QNNHelper(getApplication());
                        runOnUiThread(() -> tvResult.setText("Loading AQI Model onto " + procLabel + "..."));
                        String perfProfile = selectedPerfProfile();
                        boolean isLoaded = qnnHelper.loadingMODELS(backend, dlc_name, perfProfile);
                        if (!isLoaded) {
                            runOnUiThread(() -> tvResult.setText(loadErrorText()));
                            qnnHelper = null;
                            return;
                        }
                        currentLoadedBackend = backend;
                        currentLoadedModel = dlc_name;
                        currentLoadedPerf = perfProfile;
                    }

                    runOnUiThread(() -> tvResult.setText("Reading Dataset Annotations..."));
                    List<String> allLines = new ArrayList<>();
                    try (BufferedReader br = new BufferedReader(new FileReader(csvFile))) {
                        String line;
                        boolean first = true;
                        while ((line = br.readLine()) != null) {
                            if (first) { first = false; continue; }
                            if (!line.trim().isEmpty()) {
                                allLines.add(line);
                            }
                        }
                    }

                    if (allLines.isEmpty()) {
                        runOnUiThread(() -> tvResult.setText("Dataset CSV is empty!"));
                        return;
                    }

                    Collections.shuffle(allLines, new Random());
                    if (benchLimit > 0 && benchLimit < allLines.size()) allLines = new ArrayList<>(allLines.subList(0, benchLimit));

                    long benchmarkStartTime = System.currentTimeMillis();
                    int targetSamples = allLines.size();
                    int evaluated = 0;
                    int correct = 0;

                    String[] categories = {"Good", "Satisfactory", "Moderate", "Poor", "Very Poor", "Severe"};
                    int[] classTotal = new int[6];
                    int[] classCorrect = new int[6];

                    String frontDir = getFilesDir().getAbsolutePath() + "/New_front/";
                    String rearDir = getFilesDir().getAbsolutePath() + "/New_rear/";

                    // Run the benchmark through the assembly line (see BenchmarkPipeline).
                    final boolean useParallel = pipelineSpinner.getSelectedItemPosition() >= 3;
                    qnnHelper.setTta(true);
                    // Temperature before and after the run (see PowerMonitor)
                    // NPU + GPU together: load a second copy of the model on the GPU (only with the parallel pipeline on the NPU)
                    boolean wantGpu = pipelineSpinner.getSelectedItemPosition() == 4 && runtime_var == 'D';
                    boolean gpuReady = false;
                    if (wantGpu) {
                        runOnUiThread(() -> tvResult.setText("Loading a second copy of the model on the GPU..."));
                        gpuReady = qnnHelper.loadSecond("libQnnGpu.so");
                    }
                    final boolean useGpu = gpuReady;
                    final boolean gpuFailed = wantGpu && !gpuReady;
                    BenchmarkPipeline pipeline = new BenchmarkPipeline(frontDir, rearDir, qnnHelper);
                    // Graphs: once a second, the temperatures, NPU busy, samples finished and accuracy so far
                    final java.util.List<BenchmarkGraph.Point> points = new java.util.ArrayList<>();
                    // Auto power mode: Burst, Power saver from the slider's temperature on the NPU, Burst again under
                    // 95% of it (checked each second)
                    final boolean auto = autoPower();
                    final float hotC = autoHotC, coolC = autoHotC * AUTO_BACK;
                    final boolean[] saver = new boolean[1];
                    if (auto) qnnHelper.setPerfProfile("burst");
                    // Busy graph: only the hardware this Run on mode uses. NPU / GPU = time spent running the model there
                    // (measured in native code); CPU = this app's CPU time over all cores (loading and preparing photos,
                    // or the model itself in CPU mode).
                    final int runOn = pipelineSpinner.getSelectedItemPosition();   // 0 NPU, 1 GPU, 2 CPU, 3 NPU+CPU, 4 NPU+GPU+CPU
                    final boolean showNpu = runOn == 0 || runOn >= 3, showCpu = runOn >= 2, showGpu = runOn == 1 || (runOn == 4 && useGpu);
                    final int cores = Runtime.getRuntime().availableProcessors();
                    Thread sampler = new Thread(() -> {
                        long lastMain = qnnHelper.execNs(QNNHelper.MAIN), lastSecond = qnnHelper.execNs(QNNHelper.SECOND);
                        long lastCpu = cpuTicks();
                        int lastDone = 0; long lastT = System.nanoTime();
                        while (!Thread.currentThread().isInterrupted()) {
                            BenchmarkGraph.Point p = new BenchmarkGraph.Point();
                            p.npuC = PowerMonitor.npuTemp();
                            p.cpuC = PowerMonitor.cpuTemp();
                            p.gpuC = DriveSensors.gpuTemp();
                            if (auto) {
                                boolean want = p.npuC >= hotC || (saver[0] && p.npuC >= coolC);
                                if (want != saver[0] && qnnHelper.setPerfProfile(want ? "power_saver" : "burst")) {
                                    saver[0] = want;
                                }
                                p.profile = saver[0] ? "power_saver" : "burst";
                            }
                            long now = System.nanoTime(), main = qnnHelper.execNs(QNNHelper.MAIN),
                                    second = qnnHelper.execNs(QNNHelper.SECOND), cpu = cpuTicks();
                            double sec = Math.max(1e-3, (now - lastT) / 1e9);
                            int ok = pipeline.liveCorrect.get(), done = pipeline.liveDone.get();   // exact, every sample
                            double mainPct = Math.min(100, 100.0 * (main - lastMain) / 1e9 / sec);
                            if (showNpu) p.npuBusy = mainPct;
                            if (showGpu) p.gpuBusy = runOn == 1 ? mainPct : Math.min(100, 100.0 * (second - lastSecond) / 1e9 / sec);
                            if (showCpu) p.cpuBusy = Math.min(100, 100.0 * (cpu - lastCpu) / CLK_TCK / sec / cores);
                            p.samplesPerSec = (done - lastDone) / sec;
                            p.accuracyPct = done > 0 ? 100.0 * ok / done : 0;
                            lastMain = main; lastSecond = second; lastCpu = cpu; lastDone = done; lastT = now;
                            synchronized (points) { points.add(p); }
                            try { Thread.sleep(1000); } catch (InterruptedException e) { break; }
                        }
                    }, "bench-graph");
                    sampler.start();
                    final long execBefore = qnnHelper.execNs(QNNHelper.MAIN), secondBefore = qnnHelper.execNs(QNNHelper.SECOND), cpuBefore = cpuTicks();
                    BenchmarkPipeline.Stats stats = pipeline.run(allLines, useParallel, useGpu, (done, ok) -> runOnUiThread(() ->
                            tvResult.setText(String.format("Evaluating Accuracy (%s, %s)...\n\nProcessing Sample %d / %d\nMatches: %d / %d (%.1f%%)",
                                    procLabel, useParallel ? "parallel" : "sequential", done, targetSamples, ok, done, (ok * 100.0f) / done))));
                    sampler.interrupt();
                    final java.util.List<BenchmarkGraph.Point> graphPoints;
                    synchronized (points) { graphPoints = new java.util.ArrayList<>(points); }
                    if (auto) qnnHelper.setPerfProfile("burst");               // the next run starts in Burst again
                    evaluated = stats.evaluated;
                    correct = stats.correct;
                    System.arraycopy(stats.classTotal, 0, classTotal, 0, 6);
                    System.arraycopy(stats.classCorrect, 0, classCorrect, 0, 6);
                    if (useGpu) qnnHelper.unloadSecond();
                    // Same measure as the graph: the processor's own model-run time (CPU mode: this app's CPU time)
                    final double wallS = Math.max(1e-3, stats.wallMs / 1000.0);
                    final int npuBusy = (int) Math.round(Math.min(100, runOn == 2
                            ? 100.0 * (cpuTicks() - cpuBefore) / CLK_TCK / wallS / cores
                            : 100.0 * (qnnHelper.execNs(QNNHelper.MAIN) - execBefore) / 1e9 / wallS));

                    if (evaluated == 0) {
                        runOnUiThread(() -> tvResult.setText("Could not find matching images in device storage directory."));
                        return;
                    }

                    ResultView.Bench b = new ResultView.Bench();
                    b.processor = procLabel;
                    b.pipeline = pipelineSpinner.getSelectedItem().toString() + (gpuFailed ? " (GPU could not load, NPU only)" : "");
                    b.evaluated = evaluated;
                    b.correct = correct;
                    b.totalSec = stats.wallMs / 1000.0f;
                    // the model's own run time on that processor (measured in native code), not the CPU's view preparation
                    long mainExecNs = qnnHelper.execNs(QNNHelper.MAIN) - execBefore;
                    b.npuMs = stats.mainSamples > 0 ? mainExecNs / 1e6 / stats.mainSamples : 0;
                    b.gpuMs = useGpu && stats.secondSamples > 0 ? (qnnHelper.execNs(QNNHelper.SECOND) - secondBefore) / 1e6 / stats.secondSamples : 0;
                    b.npuSamples = stats.mainSamples;
                    b.gpuSamples = stats.secondSamples;
                    b.loaders = stats.loadersUsed;
                    b.npuBusy = npuBusy;
                    System.arraycopy(classTotal, 0, b.classTotal, 0, 6);
                    System.arraycopy(classCorrect, 0, b.classCorrect, 0, 6);
                    saveBenchLog(b, graphPoints, auto ? hotC : 0);
                    if (profiling > 0) {                 // save the profile, then back to normal (unprofiled) runs
                        saveProfile(profiling);
                        QNNHelper.setProfilingLevel(0);
                        currentLoadedModel = null;
                        profileLevel = 0;
                    }
                    benchLimit = 0;

                    runOnUiThread(() -> {
                        tvResult.setText("");
                        resultView.showBenchmark(b);
                        if (graphPoints.size() >= 2)
                            resultView.append(new BenchmarkGraph(HomeScreenActivity.this, graphPoints), (int) (760 * getResources().getDisplayMetrics().density));
                        if (scrollView != null) {
                            scrollView.post(() -> scrollView.fullScroll(View.FOCUS_DOWN));
                        }
                    });

                } catch (Exception e) {
                    e.printStackTrace();
                    runOnUiThread(() -> tvResult.setText("Error during benchmark: " + e.getMessage()));
                }
            }).start();
        });
        
        btnRunModel.setOnClickListener(v -> {
            hideKeyboard();
            resultView.clear();
            if (frontBitmap == null && rearBitmap == null) {
                tvResult.setText("Please select at least one image (Front or Rear).");
                return;
            }
            
            if (frontBitmap == null) {
                // Duplicate the rear image into the front image slot
                frontBitmap = rearBitmap.copy(rearBitmap.getConfig(), true);
                ivFront.setImageBitmap(frontBitmap);
            }
            
            if (rearBitmap == null) {
                // Duplicate the front image into the rear image slot
                rearBitmap = frontBitmap.copy(frontBitmap.getConfig(), true);
                ivRear.setImageBitmap(rearBitmap);
            }
            
            tvResult.setText("Loading AQI Model...");
            
            new Thread(() -> {
                try {
                    String backend = ((runtime_var == 'D') ? "libQnnHtp.so" : (runtime_var == 'G') ? "libQnnGpu.so" : "libQnnCpu.so");
                    if (qnnHelper == null || !backend.equals(currentLoadedBackend) || !dlc_name.equals(currentLoadedModel) || !selectedPerfProfile().equals(currentLoadedPerf)) {
                        if (qnnHelper != null) {
                            runOnUiThread(() -> tvResult.setText("Switching Backend..."));
                            qnnHelper.unloadQNN();
                            qnnHelper = null;
                        }
                        qnnHelper = new QNNHelper(getApplication());
                        String targetLabel = (runtime_var == 'D' ? "NPU" : runtime_var == 'G' ? "GPU" : "CPU");
                        runOnUiThread(() -> tvResult.setText("Loading AQI Model into Memory (" + targetLabel + ")..."));
                        String perfProfile = selectedPerfProfile();
                        boolean isLoaded = qnnHelper.loadingMODELS(backend, dlc_name, perfProfile);
                        
                        if (!isLoaded) {
                            runOnUiThread(() -> tvResult.setText(loadErrorText()));
                            qnnHelper = null;
                            return;
                        }
                        currentLoadedBackend = backend;
                        currentLoadedModel = dlc_name;
                        currentLoadedPerf = perfProfile;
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
                    
                    if (temp < -94.0f || temp > 53.0f) {
                        runOnUiThread(() -> tvResult.setText("Temperature value is out of range! Allowed: -94 to 53 °C"));
                        return;
                    }
                    if (hum < 9.0f || hum > 76.0f) {
                        runOnUiThread(() -> tvResult.setText("Humidity value is out of range! Allowed: 9 to 76 %"));
                        return;
                    }
                    try {
                        String selSeason = spinnerSeason.getSelectedItem().toString();
                        if (selSeason.equalsIgnoreCase("Summer")) season = 0.0f;
                        else if (selSeason.equalsIgnoreCase("Winter")) season = 1.0f;
                        else season = 2.0f; // Monsoon
                    } catch (Exception e) {}
                    try {
                        String selDay = spinnerDay.getSelectedItem().toString();
                        day = selDay.equals("Night") ? 1.0f : 0.0f;
                    } catch (Exception e) {}
                    
                    // Scale numerical features using StandardScaler properties from training
                    float scaledTemp = (temp - 30.99f) / 5.61f;
                    float scaledHum = (hum - 38.61f) / 13.62f;
                    
                    float[] weatherData = {scaledTemp, scaledHum, season, day};
                    
                    runOnUiThread(() -> tvResult.setText("Running AQI Inference..."));
                    long startTime = System.currentTimeMillis();
                    qnnHelper.setTta(true);
                    float[] aqiProbs = qnnHelper.inferAQIAuto(frontMat, rearMat, weatherData);
                    long endTime = System.currentTimeMillis();
                    

                    
                    runOnUiThread(() -> {
                        if (aqiProbs != null && aqiProbs.length == 6) {
                            // The model outputs raw logits, so we apply Softmax to convert them to probabilities
                            float maxLogit = aqiProbs[0];
                            for (int i = 1; i < 6; i++) {
                                if (aqiProbs[i] > maxLogit) {
                                    maxLogit = aqiProbs[i];
                                }
                            }
                            
                            float sumExp = 0.0f;
                            float[] softmaxProbs = new float[6];
                            for (int i = 0; i < 6; i++) {
                                softmaxProbs[i] = (float) Math.exp(aqiProbs[i] - maxLogit);
                                sumExp += softmaxProbs[i];
                            }
                            for (int i = 0; i < 6; i++) {
                                softmaxProbs[i] /= sumExp;
                            }

                            int maxIndex = 0;
                            for (int i = 1; i < 6; i++) if (softmaxProbs[i] > softmaxProbs[maxIndex]) maxIndex = i;
                            String modelName = dlc_name.contains("transformer_ml") ? "Transformer + ML"
                                    : dlc_name.contains("resnet") ? "ResNet-50" : dlc_name.contains("mobilenet") ? "MobileNetV3" : "Transformer";
                            String proc = (runtime_var == 'D') ? "NPU" : (runtime_var == 'G') ? "GPU" : "CPU";
                            tvResult.setText("");
                            resultView.showPrediction(softmaxProbs, maxIndex, expectedCategory, modelName + " + TTA", proc, endTime - startTime);
                            if (scrollView != null) {
                                scrollView.post(() -> scrollView.fullScroll(View.FOCUS_DOWN));
                            }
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

    /** NPU power mode chosen, as the QNN performance profile name. GPU/CPU keep high_perf. Auto starts in Burst. */
    private String selectedPerfProfile() {
        if (runtime_var != 'D') return "high_perf";
        int i = powerChoice.getSelectedIndex();
        return i == 2 ? "power_saver" : "burst";
    }

    /** Auto: Burst, but Power saver once the NPU reaches autoHotC (the slider), until it is under AUTO_BACK of it. */
    static final float AUTO_BACK = 0.95f, AUTO_MAX_C = 100f;   // 5% below: short Power saver stretches, many switches
    private float autoHotC = 90f;
    private int cutoffMinC;

    /** The cutoff slider: shown for Auto only, from the NPU's temperature right now up to 100 °C. */
    private void setUpCutoff() {
        android.widget.SeekBar sb = findViewById(R.id.sb_cutoff);
        sb.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar b, int progress, boolean fromUser) {
                if (fromUser) autoHotC = cutoffMinC + progress;
                ((TextView) findViewById(R.id.tv_cutoff)).setText(String.format("%.0f °C", autoHotC));
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar b) { }
            @Override public void onStopTrackingTouch(android.widget.SeekBar b) { }
        });
        powerChoice.setListener(i -> refreshCutoff());
        refreshCutoff();
    }

    /** Reads the NPU temperature now and sets the slider's range from it to 100 °C. */
    private void refreshCutoff() {
        boolean auto = powerChoice.getSelectedIndex() == 0;
        findViewById(R.id.row_cutoff).setVisibility(auto ? View.VISIBLE : View.GONE);
        if (!auto) return;
        float now = PowerMonitor.npuTemp();
        cutoffMinC = (int) Math.min(AUTO_MAX_C - 1, Math.ceil(now > 0 ? now : 40));
        autoHotC = Math.max(cutoffMinC, Math.min(AUTO_MAX_C, autoHotC));
        android.widget.SeekBar sb = findViewById(R.id.sb_cutoff);
        sb.setMax((int) AUTO_MAX_C - cutoffMinC);
        sb.setProgress((int) (autoHotC - cutoffMinC));
        ((TextView) findViewById(R.id.tv_cutoff)).setText(String.format("%.0f °C", autoHotC));
        ((TextView) findViewById(R.id.tv_cutoff_range)).setText(String.format("NPU now %.1f °C · max %.0f °C", now, AUTO_MAX_C));
    }

    private boolean autoPower() { return runtime_var == 'D' && powerChoice.getSelectedIndex() == 0; }

    @Override
    protected void onResume() {
        super.onResume();
        if (powerChoice != null) refreshCutoff();                // the slider starts from the temperature right now
        if (npuModelChangedElsewhere) {      // the live page used the NPU: force a fresh load on the next run
            npuModelChangedElsewhere = false;
            qnnHelper = null;
            currentLoadedBackend = null;
            currentLoadedModel = null;
            currentLoadedPerf = null;
        }
    }

    private void hideKeyboard() {
        View view = getCurrentFocus();
        if (view != null) {
            android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
            }
            view.clearFocus();
        }
    }

    private void setupSpinner() {
        String[] models = {"ResNet-50", "MobileNetV3", "Transformer", "Transformer + ML"};
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this,
                R.layout.spinner_item,
                models
        );
        adapter.setDropDownViewResource(R.layout.spinner_dropdown_item);
        modelSpinner.setAdapter(adapter);
        modelSpinner.setSelection(3);   // Transformer + ML default

        ArrayAdapter<String> pipelines = new ArrayAdapter<>(this, R.layout.spinner_item,
                new String[]{"NPU", "GPU", "CPU", "NPU + CPU", "NPU + GPU + CPU"});
        pipelines.setDropDownViewResource(R.layout.spinner_dropdown_item);
        pipelineSpinner.setAdapter(pipelines);
        pipelineSpinner.setSelection(3);   // NPU + CPU default
        // Run on also picks the processor; the NPU power mode only shows for the modes that use the NPU: NPU, GPU or CPU alone (one sample at a time), or the parallel NPU modes
        pipelineSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                int processor = position == 1 ? 1 : position == 2 ? 2 : 0;   // 0 NPU, 1 GPU, 2 CPU
                backendChoice.setSelection(processor);
                runtime_var = processor == 1 ? 'G' : processor == 2 ? 'C' : 'D';
                findViewById(R.id.row_power).setVisibility(processor == 0 ? View.VISIBLE : View.GONE);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) { }
        });

        spinnerSeason.setSelection(2); // Monsoon default

        modelSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position == 0) {
                    dlc_name = "libqnn_resnet.so";
                } else if (position == 1) {
                    dlc_name = "libqnn_mobilenet.so";
                } else if (position == 2) {
                    dlc_name = "libqnn_transformer.so";
                } else {
                    dlc_name = "libqnn_transformer_ml.so";   // AQIFormer (NPU/GPU/CPU) + tree meta-classifier
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
                dlc_name = "libqnn_transformer_ml.so";
            }
        });

        runtime_var = 'D';
        backendChoice.setListener(position -> {
            if (position == 0) {
                runtime_var = 'D'; // NPU
            } else if (position == 1) {
                runtime_var = 'G'; // GPU
            } else {
                runtime_var = 'C'; // CPU
            }
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (qnnHelper != null) {
            qnnHelper.unloadQNN();
            qnnHelper = null;
        }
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

    /**
     * Writes one benchmark run to files/bench_logs/: a summary line, then one row per second (temperatures, power mode,
     * busy % per processor, samples finished, accuracy so far). For comparing runs off the device.
     */
    private void saveBenchLog(ResultView.Bench b, java.util.List<BenchmarkGraph.Point> pts, float cutoffC) {
        try {
            File dir = new File(getExternalFilesDir(null), "bench_logs");
            dir.mkdirs();
            String stamp = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(new java.util.Date());
            try (java.io.PrintWriter w = new java.io.PrintWriter(new File(dir, "bench_" + stamp + ".csv"))) {
                w.printf(java.util.Locale.US, "# model=%s run_on=%s power=%s cutoff_c=%.0f samples=%d correct=%d total_s=%.2f "
                                + "throughput=%.2f npu_ms=%.2f gpu_ms=%.2f npu_samples=%d gpu_samples=%d loaders=%d busy=%d%n",
                        dlc_name, b.pipeline, String.valueOf(powerChoice.getSelectedItem()), cutoffC, b.evaluated, b.correct,
                        b.totalSec, b.throughput(), b.npuMs, b.gpuMs, b.npuSamples, b.gpuSamples, b.loaders, b.npuBusy);
                w.println("t_s,npu_c,cpu_c,gpu_c,profile,npu_busy,gpu_busy,cpu_busy,samples_per_s,accuracy");
                for (int i = 0; i < pts.size(); i++) {
                    BenchmarkGraph.Point p = pts.get(i);
                    w.printf(java.util.Locale.US, "%d,%.1f,%.1f,%.1f,%s,%.1f,%.1f,%.1f,%.1f,%.2f%n", i, p.npuC, p.cpuC, p.gpuC,
                            p.profile == null ? "" : p.profile, p.npuBusy, p.gpuBusy, p.cpuBusy, p.samplesPerSec, p.accuracyPct);
                }
            }
        } catch (Exception e) {
            Log.w("HomeScreen", "could not save the benchmark log", e);
        }
    }

    /** Writes the QNN profile of the last benchmark to files/npu_profile/ (per-op NPU cycles, accelerator time ...). */
    private void saveProfile(int level) {
        try {
            File dir = new File(getExternalFilesDir(null), "npu_profile");
            dir.mkdirs();
            String stamp = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(new java.util.Date());
            try (java.io.PrintWriter w = new java.io.PrintWriter(new File(dir, "profile_" + stamp + ".csv"))) {
                w.printf("# model=%s run_on=%s power=%s level=%s%n", dlc_name, pipelineSpinner.getSelectedItem(),
                        powerChoice.getSelectedItem(), level == 2 ? "detailed" : "basic");
                w.print(QNNHelper.profileReport());
            }
        } catch (Exception e) {
            Log.w("HomeScreen", "could not save the NPU profile", e);
        }
    }

    /**
     * Test hook (adb): start a benchmark with the given settings, e.g.
     * am start -n .../.HomeScreenActivity --ei bench_model 3 --ei bench_run_on 3 --ei bench_power 0 --ef bench_cutoff 70
     * model 0 ResNet-50, 1 MobileNetV3, 2 Transformer, 3 Transformer + ML; run_on 0 NPU, 1 GPU, 2 CPU, 3 NPU + CPU,
     * 4 NPU + GPU + CPU; power 0 Auto, 1 Burst, 2 Power saver.
     * Optional: --ei bench_limit N (only N test samples), --ei npu_profile 1|2 (QNN profile, basic or detailed per op,
     * saved to files/npu_profile/).
     */
    private void startBenchFromIntent(android.content.Intent i) {
        if (i == null || !i.hasExtra("bench_run_on")) return;
        modelSpinner.setSelection(i.getIntExtra("bench_model", 3));
        pipelineSpinner.setSelection(i.getIntExtra("bench_run_on", 3));
        powerChoice.setSelection(i.getIntExtra("bench_power", 0));
        if (i.hasExtra("bench_cutoff")) autoHotC = i.getFloatExtra("bench_cutoff", 90f);
        benchLimit = i.getIntExtra("bench_limit", 0);
        profileLevel = i.getIntExtra("npu_profile", 0);
        taskChoice.setSelection(2);
        i.removeExtra("bench_run_on");
        btnBenchmarkAccuracy.postDelayed(() -> btnBenchmarkAccuracy.performClick(), 1500);   // after the spinners apply
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        startBenchFromIntent(intent);
    }

    /** Run model: pick photos and weather by hand. Random image: a test sample, shown and run. Benchmark: the test set. */
    private void showTask(int task) {
        findViewById(R.id.input_sections).setVisibility(task == 2 ? View.GONE : View.VISIBLE);
        btnRunModel.setVisibility(task == 0 ? View.VISIBLE : View.GONE);
        btnTestRandom.setVisibility(task == 1 ? View.VISIBLE : View.GONE);
        findViewById(R.id.btn_benchmark_accuracy).setVisibility(task == 2 ? View.VISIBLE : View.GONE);
        if (task == 0) expectedCategory = null;             // photos picked by hand have no known answer
    }

    /** The Benchmark page: the final model on the test set, with only the run-on and power choices and the graphs. */
    private void benchmarkOnly() {
        for (int id : new int[]{R.id.btn_drive_mode, R.id.btn_live_pipeline, R.id.btn_project_demo, R.id.btn_recorded_drive,
                R.id.btn_latency_test, R.id.model_spinner, R.id.seg_task}) hideCard(findViewById(id));
        LinearLayout root = (LinearLayout) scrollView.getChildAt(0);
        for (int i = 0; i < root.getChildCount(); i++) {
            View c = root.getChildAt(i);
            if (!(c instanceof TextView)) continue;
            String t = ((TextView) c).getText().toString();
            if (i == 0) ((TextView) c).setText("Benchmark");
            else if (t.equals("Model") || t.equals("Task")) c.setVisibility(View.GONE);
        }
        dlc_name = "libqnn_transformer_ml.so";
        taskChoice.setSelection(2);
        showTask(2);
        btnClearData.setVisibility(View.GONE);
        btnBenchmarkAccuracy.setText("Start");
        tvResult.setText("");
    }

    private static void hideCard(View v) {
        while (v != null && !(v instanceof com.google.android.material.card.MaterialCardView)) {
            v = v.getParent() instanceof View ? (View) v.getParent() : null;
        }
        if (v != null) v.setVisibility(View.GONE);
    }

    private static final long CLK_TCK = android.system.Os.sysconf(android.system.OsConstants._SC_CLK_TCK);

    /** CPU time this app has used so far, all threads, in clock ticks (user + system, from /proc/self/stat). */
    private static long cpuTicks() {
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader("/proc/self/stat"))) {
            String line = r.readLine();
            String[] f = line.substring(line.lastIndexOf(')') + 2).split(" ");   // fields after the process name
            return Long.parseLong(f[11]) + Long.parseLong(f[12]);                // utime, stime
        } catch (Exception e) {
            return 0;
        }
    }

    private void openFreeingNpu(View v, Class<?> page) {
        v.setEnabled(false);
        new Thread(() -> {
            if (qnnHelper != null) {
                qnnHelper.unloadQNN();
                qnnHelper = null;
                currentLoadedBackend = null;
                currentLoadedModel = null;
                currentLoadedPerf = null;
            }
            runOnUiThread(() -> {
                v.setEnabled(true);
                startActivity(new Intent(this, page));
            });
        }).start();
    }

    /** Why the model did not load, in words the user can act on. */
    private String loadErrorText() {
        if (dlc_name.contains("transformer_ml") && runtime_var == 'C')
            return "Transformer + ML runs on the NPU (INT8) and the GPU (FP16), not on the CPU: the CPU back-end runs "
                    + "neither. Choose NPU, GPU or NPU + CPU, or ResNet-50 / MobileNetV3 for the CPU.";
        return "Error loading model!";
    }


}
