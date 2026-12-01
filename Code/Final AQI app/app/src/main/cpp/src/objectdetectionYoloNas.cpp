//============================================================================
// Copyright (c) 2024 Qualcomm Innovation Center, Inc. All rights reserved.
// SPDX-License-Identifier: BSD-3-Clause-Clear
//============================================================================

#include <opencv2/core.hpp>
#include <jni.h>
#include <string>
#include <iostream>
#include <android/asset_manager.h>
#include <android/asset_manager_jni.h>
#include <unistd.h>
#include <atomic>
#include <chrono>

#include "../include/YOLONAS_Model.h"
#include "../include/SSDMobileNetV2_Model.h"
#include <opencv2/imgproc/types_c.h>
#include "../include/inference.h"

#include <inttypes.h>

#include <cstring>
#include <fstream>
#include <iostream>
#include "android/log.h"

#include "DataUtil.hpp"
#include "Logger.hpp"
#include "PAL/Directory.hpp"
#include "PAL/FileOp.hpp"
#include "PAL/Path.hpp"
#include "PAL/StringOp.hpp"
#include "../include/QnnSampleApp.hpp"
#include "QnnSampleAppUtils.hpp"
#include "../include/QnnWrapperUtils.hpp"
#include "../include/QnnTypeMacros.hpp"
#include "IOTensor.hpp"
#include <android/asset_manager.h>
#include <android/asset_manager_jni.h>

#include <opencv2/core/types_c.h>
#include <opencv2/imgproc.hpp>
#include <opencv2/imgproc/types_c.h>
#include <opencv2/gapi/core.hpp>
#include <opencv2/imgcodecs.hpp>

using namespace qnn;
using namespace qnn::tools;
using namespace qnn_wrapper_api;

using namespace qnn::tools;
using namespace cv;

Model *modelobj;

bool SetAdspLibraryPath(std::string nativeLibPath) {
    std::string fullAdspPath = nativeLibPath;
    fullAdspPath += ";/data/local/tmp/dsp_libs;/data/local/tmp/mv_dlc;/vendor/lib/rfsa/adsp;/vendor/dsp/cdsp;/system/lib/rfsa/adsp;/system/vendor/lib/rfsa/adsp;/dsp";

    __android_log_print(ANDROID_LOG_INFO, "QNN ", "ADSP Lib Path = %s \n", fullAdspPath.c_str());
    std::cout << "ADSP Lib Path = " << fullAdspPath << std::endl;

    return setenv("ADSP_LIBRARY_PATH", fullAdspPath.c_str(), 1 /*override*/) == 0;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_qcom_aistack_1objdetect_QNNHelper_queryRuntimes(
        JNIEnv* env,
        jobject /* this */,
        jstring native_dir_path) {

    const char *cstr = env->GetStringUTFChars(native_dir_path, nullptr);
    std::string nativeLibPath = (cstr != nullptr) ? std::string(cstr) : "";
    if (cstr) {
        env->ReleaseStringUTFChars(native_dir_path, cstr);
    }

    std::string runT_Status;

    if (!SetAdspLibraryPath(nativeLibPath)) {
        __android_log_print(ANDROID_LOG_INFO, "QNN ", "Failed to set ADSP Library Path\n");
        runT_Status += "\nFailed to set ADSP Library Path\nTerminating";
        return env->NewStringUTF(runT_Status.c_str());
    } else {
        __android_log_print(ANDROID_LOG_INFO, "QNN ", "ADSP path configured: %s\n", nativeLibPath.c_str());
        LOGI("ADSP found");
    }

    runT_Status = "Querying Runtimes : \n\n";
    return env->NewStringUTF(runT_Status.c_str());
}

//initializing network
/* added jstring perf_profile for performance profile */
extern "C"
JNIEXPORT jstring JNICALL
Java_com_qcom_aistack_1objdetect_QNNHelper_initQNN(JNIEnv *env, jobject thiz, jobject asset_manager, jstring backend, jstring jmodel_name, jstring nativeDirPath, jstring perf_profile) {
    LOGI("Reading QNN binary ...");
    std::string result;

    const char *cstr_model_name = env->GetStringUTFChars(jmodel_name, nullptr);
    const char *cstr_backend_name = env->GetStringUTFChars(backend, nullptr);
    const char *cstr_nativeDirPath = env->GetStringUTFChars(nativeDirPath, nullptr);
    const char *perfProfile_cstr = env->GetStringUTFChars(perf_profile, nullptr);

    std::string model_string = cstr_model_name ? std::string(cstr_model_name) : "";
    std::string backend_string = cstr_backend_name ? std::string(cstr_backend_name) : "";
    std::string nativeLibPath = cstr_nativeDirPath ? std::string(cstr_nativeDirPath) : "";
    std::string perfLevelStr = perfProfile_cstr ? std::string(perfProfile_cstr) : "burst";

    if (cstr_model_name) env->ReleaseStringUTFChars(jmodel_name, cstr_model_name);
    if (cstr_backend_name) env->ReleaseStringUTFChars(backend, cstr_backend_name);
    if (cstr_nativeDirPath) env->ReleaseStringUTFChars(nativeDirPath, cstr_nativeDirPath);
    if (perfProfile_cstr) env->ReleaseStringUTFChars(perf_profile, perfProfile_cstr);

    __android_log_print(ANDROID_LOG_INFO, "QNN ", "native_dir_path = %s\n", nativeLibPath.c_str());

    // CRITICAL: Set ADSP_LIBRARY_PATH before loading backend or building network!
    SetAdspLibraryPath(nativeLibPath);

    AAssetManager* mgr = AAssetManager_fromJava(env, asset_manager);
    AAsset* asset_lib = AAssetManager_open(mgr, backend_string.c_str(), AASSET_MODE_UNKNOWN);

    //Changing PrePost for different models
    if (model_string == "yolo_nas_w8a8.serialized.bin" || model_string == "libyolo_nas_w8a8_dsp.so" || model_string == "libyolo_nas_w8a8.so") {
        modelobj = new YOLONAS_Model();
    } else if (model_string == "ssd_mobilenetV2_without_ABP-NMS_a8w8.serialized.bin" || model_string == "libssd_mobilenetV2_without_ABP-NMS_a8w8.so") {
        modelobj = new SSDMobileNetV2_Model();
    } else if (model_string == "libqnn_resnet.so" || model_string == "libqnn_mobilenet.so" || model_string == "libqnn_transformer.so" || model_string == "libqnn_transformer_ml.so") {
        modelobj = nullptr; // Not used by AQI inference
    } else if (model_string == "libqnn_transformer_ml_fp16.so" || model_string == "libqnn_transformer_single.so"
               || model_string == "libqnn_transformer_single_fp16.so" || model_string == "libqnn_transformer_single_fp32.so") {
        // FP16 Transformer + ML for the GPU, and the single-view network (INT8 NPU, FP16 GPU, FP32 CPU).
        // A model library carries its own weights, so no asset is needed.
        modelobj = nullptr;
        std::string r = build_network(model_string.c_str(), backend_string.c_str(), nullptr, 0, perfLevelStr);
        return env->NewStringUTF(("Building Models Network:\n" + r).c_str());
    } else {
        LOGE("Model pre and post is not defined");
        return NULL;
    }

    std::string bin_name = (model_string == "libqnn_resnet.so") ? "qnn_resnet.bin" : 
                           (model_string == "libqnn_transformer.so") ? "qnn_transformer.bin" : 
                           (model_string == "libqnn_transformer_ml.so") ? "qnn_transformer_ml.bin" : 
                           "qnn_mobilenet.bin";
    if (model_string != "libqnn_resnet.so" && model_string != "libqnn_mobilenet.so" && model_string != "libqnn_transformer.so" && model_string != "libqnn_transformer_ml.so") {
        bin_name = model_string; // fallback for yolo
    }

    AAsset* asset_model = AAssetManager_open(mgr, bin_name.c_str(), AASSET_MODE_UNKNOWN);
    if (NULL == asset_model) {
        LOGE("ASRHelper: Failed to load ASSET %s \n", bin_name.c_str());
        result = "Failed to load ASSET\n";
        return env->NewStringUTF(result.c_str());
    }

    long bin_size = AAsset_getLength(asset_model);
    LOGI("BIN Size = %ld KB\n", bin_size / (1024));
    result += "BIN Size = " + std::to_string(bin_size);
    char* bin_buffer = (char*) malloc(sizeof(char) * bin_size);
    AAsset_read(asset_model, bin_buffer, bin_size);

    result += "\n\nBuilding Models Network:\n";
    std::string result_build = build_network(model_string.c_str(), backend_string.c_str(), bin_buffer, bin_size, perfLevelStr);
    result += result_build;
    if (result_build.find("success") == std::string::npos) {
        LOGE("Failed to build network: %s", result_build.c_str());
    }
    if (bin_buffer != nullptr) {
       free(bin_buffer);
    }

    return env->NewStringUTF(result.c_str());
}

//inference
extern "C"
JNIEXPORT jint JNICALL
Java_com_qcom_aistack_1objdetect_QNNHelper_inferQNN(JNIEnv *env, jobject thiz, jlong inputMat, jint actual_width, jint actual_height,
                                                   jobjectArray jboxcoords, jobjectArray objnames) {

    LOGI("infer QNN S");

    cv::Mat &img = *(cv::Mat*) inputMat;
    std::string bs;
    int numberofobj = 0;
    std::vector<std::vector<float>> BB_coords;
    std::vector<std::string> BB_names;

    bool status = executeModel(img,actual_width, actual_height, numberofobj, BB_coords, BB_names, modelobj);

    if(numberofobj ==0)
    {
        LOGI("No object detected");
    }
    else if (numberofobj == -1){
        LOGE("ERROR in loading model properly");
        return -1;
    }
    else if(status == false)
    {
        LOGE("fatal ERROR");
        return 0;
    }
    else {
        LOGI("number of detected objects: %d",numberofobj);

        for (int z = 0; z < numberofobj; z++){
            jfloatArray boxcoords = (jfloatArray) env->GetObjectArrayElement(jboxcoords, z);
            env->SetObjectArrayElement(objnames, z,env->NewStringUTF(BB_names[z].data()));


            float tempbox[5]; //4 coords and 1 processing time
            for(int k=0;k<5;k++)
                tempbox[k]=BB_coords[z][k];
            env->SetFloatArrayRegion(boxcoords,0,5,tempbox);
        }
    }
    LOGI("returning numberofobj: %d",numberofobj);
    return numberofobj;

}

//inference
extern "C"
JNIEXPORT jint JNICALL
Java_com_qcom_aistack_1objdetect_QNNHelper_deinitQNN() {
    int result = 0;
    result = deinitQNN();
    return result;
}


// Time each model instance spends inside graphExecute (the NPU/GPU itself, not the CPU preparing images), summed.
static std::atomic<long long> g_execNs[2];

static long long nowNs() {
    return std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now().time_since_epoch()).count();
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_qcom_aistack_1objdetect_QNNHelper_execNs(JNIEnv *env, jobject thiz, jint slot) {
    return (jlong) g_execNs[slot == 1 ? 1 : 0].load();
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_qcom_aistack_1objdetect_QNNHelper_inferAQI(JNIEnv *env, jobject thiz, jint slot, jlong frontMatAddr, jlong rearMatAddr, jfloatArray weatherData) {
    // slot 0 = main model instance, slot 1 = second instance (GPU next to the NPU)
    sample_app::QnnSampleApp* inst = (slot == 1) ? app2.get() : app.get();
    std::mutex& lock = (slot == 1) ? mtx2 : mtx;
    if (inst == nullptr) return nullptr;
    cv::Mat& frontImg = *(cv::Mat*)frontMatAddr;
    cv::Mat& rearImg = *(cv::Mat*)rearMatAddr;
    
    // Convert float[] to std::vector
    jsize len = env->GetArrayLength(weatherData);
    jfloat *body = env->GetFloatArrayElements(weatherData, 0);
    std::vector<float> weather(body, body + len);
    env->ReleaseFloatArrayElements(weatherData, body, 0);

    // Zero-Cost Folded Preprocessing: Fold ImageNet (pixel / 255 - mean) / std directly into alpha/beta SIMD linear conversion
    // alpha = 1.0 / (255.0 * std), beta = -mean / std
    // Splits raw UINT8 RGB channels directly and writes directly into output planar buffer via single fused ARM NEON pass.
    // one buffer per thread, so the NPU and GPU worker threads never overwrite each other
    static thread_local std::vector<float32_t> s_front_data(1 * 3 * 224 * 224);
    static thread_local std::vector<float32_t> s_rear_data(1 * 3 * 224 * 224);
    
    // The converted QNN graphs take NHWC input ([1,224,224,3]: R,G,B interleaved per pixel), ImageNet-normalized.
    auto preprocess = [](cv::Mat& img, float32_t* out_ptr) {
        cv::Mat resized, rgb, f32;
        cv::resize(img, resized, cv::Size(224, 224));
        cv::cvtColor(resized, rgb, cv::COLOR_RGBA2RGB);
        rgb.convertTo(f32, CV_32FC3);
        cv::multiply(f32, cv::Scalar(1.0f / (255.0f * 0.229f), 1.0f / (255.0f * 0.224f), 1.0f / (255.0f * 0.225f)), f32);
        cv::add(f32, cv::Scalar(-0.485f / 0.229f, -0.456f / 0.224f, -0.406f / 0.225f), f32);
        memcpy(out_ptr, f32.data, 224 * 224 * 3 * sizeof(float));
    };
    
    preprocess(frontImg, s_front_data.data());
    preprocess(rearImg, s_rear_data.data());
    
    std::vector<float32_t*> inputs = { s_front_data.data(), s_rear_data.data(), weather.data() };
    
    std::vector<float32_t> output_buf(6); // 6 classes
    std::vector<size_t> output_dims;
    
    lock.lock();
    long long t0 = nowNs();
    sample_app::StatusCode execStatus = inst->executeAQIGraphs(inputs, output_buf.data(), output_dims);
    g_execNs[slot == 1 ? 1 : 0] += nowNs() - t0;
    lock.unlock();
    
    if (execStatus != sample_app::StatusCode::SUCCESS) {
        LOGE("AQI Inference failed");
        return nullptr;
    }
    
    jfloatArray result = env->NewFloatArray(6);
    env->SetFloatArrayRegion(result, 0, 6, output_buf.data());
    return result;
}


// Transformer + ML model: runs the AQIFormer graph on the selected backend and returns ALL its outputs packed as
//   [0..5] aqi_logits, [6..8] season_logits, [9..10] time_logits, [11..266] last_token   (267 floats)
// The tree meta-classifier / blending is done on the Java side (AqiPostProcessor).
// The single-image model has one photo input: pass it as front and 0 as rear, the graph then gets {image, weather}.
extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_qcom_aistack_1objdetect_QNNHelper_inferAQIFull(JNIEnv *env, jobject thiz, jint slot, jlong frontMatAddr, jlong rearMatAddr, jfloatArray weatherData) {
    sample_app::QnnSampleApp* inst = (slot == 1) ? app2.get() : app.get();
    std::mutex& lock = (slot == 1) ? mtx2 : mtx;
    if (inst == nullptr) return nullptr;
    cv::Mat& frontImg = *(cv::Mat*)frontMatAddr;

    jsize len = env->GetArrayLength(weatherData);
    jfloat *body = env->GetFloatArrayElements(weatherData, 0);
    std::vector<float> weather(body, body + len);
    env->ReleaseFloatArrayElements(weatherData, body, 0);

    static thread_local std::vector<float32_t> f_data(3 * 224 * 224), r_data(3 * 224 * 224);
    // The converted QNN graph takes NHWC input ([1,224,224,3], interleaved R,G,B per pixel), already ImageNet-normalized.
    auto preprocess = [](cv::Mat& img, float32_t* out_ptr) {
        cv::Mat resized, rgb, f32;
        cv::resize(img, resized, cv::Size(224, 224));
        cv::cvtColor(resized, rgb, cv::COLOR_RGBA2RGB);
        rgb.convertTo(f32, CV_32FC3);
        cv::multiply(f32, cv::Scalar(1.0f / (255.0f * 0.229f), 1.0f / (255.0f * 0.224f), 1.0f / (255.0f * 0.225f)), f32);
        cv::add(f32, cv::Scalar(-0.485f / 0.229f, -0.456f / 0.224f, -0.406f / 0.225f), f32);
        memcpy(out_ptr, f32.data, 224 * 224 * 3 * sizeof(float));
    };
    preprocess(frontImg, f_data.data());
    std::vector<float32_t*> inputs;
    if (rearMatAddr != 0) {
        preprocess(*(cv::Mat*)rearMatAddr, r_data.data());
        inputs = { f_data.data(), r_data.data(), weather.data() };
    } else {
        inputs = { f_data.data(), weather.data() };
    }
    std::vector<std::string> names;
    std::vector<std::vector<float>> outs;

    lock.lock();
    long long t0 = nowNs();
    sample_app::StatusCode st = inst->executeAQIGraphsMulti(inputs, names, outs);
    g_execNs[slot == 1 ? 1 : 0] += nowNs() - t0;
    lock.unlock();
    if (st != sample_app::StatusCode::SUCCESS) {
        LOGE("AQI multi-output inference failed");
        return nullptr;
    }

    // Pack by output NAME so the result does not depend on the order the backend returns tensors in.
    const char* order[4] = {"aqi_logits", "season_logits", "time_logits", "last_token"};
    const size_t sizes[4] = {6, 3, 2, 256};
    std::vector<float> packed;
    for (int k = 0; k < 4; ++k) {
        int found = -1;
        for (size_t i = 0; i < names.size(); ++i) if (names[i].find(order[k]) != std::string::npos) { found = (int)i; break; }
        if (found < 0 || outs[found].size() != sizes[k]) {
            LOGE("Output '%s' missing or wrong size (found=%d)", order[k], found);
            return nullptr;
        }
        packed.insert(packed.end(), outs[found].begin(), outs[found].end());
    }
    jfloatArray result = env->NewFloatArray((jsize)packed.size());
    env->SetFloatArrayRegion(result, 0, (jsize)packed.size(), packed.data());
    return result;
}


// QNN profiling for the next model load: 0 off, 1 basic (accelerator time per run), 2 detailed (+ every op's HTP cycles).
// Detailed profiling slows each run down, so it is only for a profiling benchmark, never for normal use.
extern sample_app::ProfilingLevel parsedProfilingLevel;

extern "C" JNIEXPORT void JNICALL
Java_com_qcom_aistack_1objdetect_QNNHelper_setProfilingLevel(JNIEnv *env, jclass clazz, jint level) {
    parsedProfilingLevel = level == 2 ? sample_app::ProfilingLevel::DETAILED
                         : level == 1 ? sample_app::ProfilingLevel::BASIC : sample_app::ProfilingLevel::OFF;
    sample_app::profileReset();
}

// The profile collected since the last setProfilingLevel, as CSV (see sample_app::profileReport).
extern "C" JNIEXPORT jstring JNICALL
Java_com_qcom_aistack_1objdetect_QNNHelper_profileReport(JNIEnv *env, jclass clazz) {
    return env->NewStringUTF(sample_app::profileReport().c_str());
}

// Loads the same model into the second instance on another backend (e.g. the GPU while the NPU keeps the main one).
extern "C" JNIEXPORT jboolean JNICALL
Java_com_qcom_aistack_1objdetect_QNNHelper_initQNNSecondary(JNIEnv *env, jobject thiz, jstring backend, jstring jmodel_name) {
    const char *b = env->GetStringUTFChars(backend, nullptr);
    const char *m = env->GetStringUTFChars(jmodel_name, nullptr);
    std::string result = build_network_secondary(m, b);
    env->ReleaseStringUTFChars(backend, b);
    env->ReleaseStringUTFChars(jmodel_name, m);
    __android_log_print(ANDROID_LOG_INFO, "QNN", "second instance: %s", result.c_str());
    return result.find("success") != std::string::npos ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_qcom_aistack_1objdetect_QNNHelper_deinitQNNSecondary(JNIEnv *env, jobject thiz) {
    deinitSecondary();
}

// Switches the NPU power profile (burst / balanced / power_saver ...) without reloading the model.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_qcom_aistack_1objdetect_QNNHelper_setPerfProfile(JNIEnv *env, jobject thiz, jstring profile) {
    const char *p = env->GetStringUTFChars(profile, nullptr);
    std::string level = p ? std::string(p) : "balanced";
    if (p) env->ReleaseStringUTFChars(profile, p);
    return setPerfProfileLive(level) ? JNI_TRUE : JNI_FALSE;
}
