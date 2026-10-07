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
    nativeLibPath += ";/data/local/tmp/mv_dlc;/vendor/lib/rfsa/adsp;/vendor/dsp/cdsp;/system/lib/rfsa/adsp;/system/vendor/lib/rfsa/adsp;/dsp";

    __android_log_print(ANDROID_LOG_INFO, "QNN ", "ADSP Lib Path = %s \n", nativeLibPath.c_str());
    std::cout << "ADSP Lib Path = " << nativeLibPath << std::endl;

    return setenv("ADSP_LIBRARY_PATH", nativeLibPath.c_str(), 1 /*override*/) == 0;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_qcom_aistack_1objdetect_QNNHelper_queryRuntimes(
        JNIEnv* env,
        jobject /* this */,
        jstring native_dir_path) {

    const char *cstr = env->GetStringUTFChars(native_dir_path, nullptr);
    env->ReleaseStringUTFChars(native_dir_path, cstr);

    std::string runT_Status;
    std::string nativeLibPath = std::string(cstr);

//    runT_Status += "\nLibs Path : " + nativeLibPath + "\n";

    if (!SetAdspLibraryPath(nativeLibPath)) {
        __android_log_print(ANDROID_LOG_INFO, "QNN ", "Failed to set ADSP Library Path\n");

        runT_Status += "\nFailed to set ADSP Library Path\nTerminating";
        return env->NewStringUTF(runT_Status.c_str());
    }
    else
    {
        __android_log_print(ANDROID_LOG_ERROR, "QNN ", "native_dir_path = %s\n",cstr);
        LOGI("ADSP found");
    }

    // ====================================================================================== //
    runT_Status = "Querying Runtimes : \n\n";
    return env->NewStringUTF(runT_Status.c_str());
}


//initializing network
/* added jstring perf_profile for performance profile
    */
extern "C"
JNIEXPORT jstring JNICALL
Java_com_qcom_aistack_1objdetect_QNNHelper_initQNN(JNIEnv *env, jobject thiz, jobject asset_manager, jstring backend, jstring jmodel_name,jstring nativeDirPath,jstring perf_profile) {
    LOGI("Reading QNN binary ...");
    std::string result;

    const char *cstr = env->GetStringUTFChars(jmodel_name, 0);
    const char *cstr_backend = env->GetStringUTFChars(backend, 0);

    const char *cstr_nativeDirPath = env->GetStringUTFChars(nativeDirPath, nullptr);
    env->ReleaseStringUTFChars(nativeDirPath, cstr_nativeDirPath);

    std::string nativeLibPath = std::string(cstr);
    __android_log_print(ANDROID_LOG_ERROR, "QNN ", "native_dir_path = %s\n",nativeLibPath.c_str());

    /* added for performance profile
    */
    const char* perfProfile_cstr = env->GetStringUTFChars(perf_profile, nullptr); 
    std::string perfLevelStr(perfProfile_cstr);
    env->ReleaseStringUTFChars(perf_profile, perfProfile_cstr);
    
    AAssetManager* mgr = AAssetManager_fromJava(env, asset_manager);
    AAsset* asset_lib = AAssetManager_open(mgr, cstr_backend, AASSET_MODE_UNKNOWN);

    //LOGE("Model env 1 = %s", *cstr);

    //Changing PrePost for different models
    if(strcmp(cstr,"yolo_nas_w8a8.serialized.bin")==0 || strcmp(cstr,"libyolo_nas_w8a8_dsp.so")==0 || strcmp(cstr,"libyolo_nas_w8a8.so")==0){
        modelobj = new YOLONAS_Model();
    }
    else if(strcmp(cstr,"ssd_mobilenetV2_without_ABP-NMS_a8w8.serialized.bin")==0 || strcmp(cstr,"libssd_mobilenetV2_without_ABP-NMS_a8w8.so")==0){
        modelobj = new SSDMobileNetV2_Model();
    }
    else if(strcmp(cstr,"libqnn_resnet.so")==0 || strcmp(cstr,"libqnn_mobilenet.so")==0 || strcmp(cstr,"libqnn_transformer.so")==0){
        modelobj = nullptr; // Not used by AQI inference
    }
    else
    {
        LOGE("Model pre and post is not defined");
        return NULL;
    }

    const char *cstr_model_name =  env->GetStringUTFChars(jmodel_name , 0);
    const char *cstr_backend_name =  env->GetStringUTFChars(backend, 0);

    std::string model_string =  std::string(cstr_model_name);
    std::string backend_string = std::string(cstr_backend_name);
    
    std::string bin_name = (model_string == "libqnn_resnet.so") ? "qnn_resnet.bin" : 
                           (model_string == "libqnn_transformer.so") ? "qnn_transformer.bin" : 
                           "qnn_mobilenet.bin";
    if (model_string != "libqnn_resnet.so" && model_string != "libqnn_mobilenet.so" && model_string != "libqnn_transformer.so") {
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
    
    // Save bin to cache dir and chdir
    std::string bin_path = nativeLibPath + "/" + bin_name;
    FILE* f = fopen(bin_path.c_str(), "wb");
    if (f) {
        fwrite(bin_buffer, 1, bin_size, f);
        fclose(f);
    }
    chdir(nativeLibPath.c_str());

    result += "\n\nBuilding Models Network:\n";
    std::string result_build = build_network(model_string.c_str(),backend_string.c_str(), bin_buffer, bin_size, perfLevelStr); //passed performace level info
    result += result_build;
    if (result_build.find("success") == std::string::npos) {
        LOGE("Failed to build network");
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


extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_qcom_aistack_1objdetect_QNNHelper_inferAQI(JNIEnv *env, jobject thiz, jlong frontMatAddr, jlong rearMatAddr, jfloatArray weatherData) {
    cv::Mat& frontImg = *(cv::Mat*)frontMatAddr;
    cv::Mat& rearImg = *(cv::Mat*)rearMatAddr;
    
    // Convert float[] to std::vector
    jsize len = env->GetArrayLength(weatherData);
    jfloat *body = env->GetFloatArrayElements(weatherData, 0);
    std::vector<float> weather(body, body + len);
    env->ReleaseFloatArrayElements(weatherData, body, 0);
    
    // Preprocess Images to 1x3x224x224 RGB float arrays
    auto preprocess = [](cv::Mat& img) -> std::vector<float32_t> {
        cv::Mat resized, rgb, float_img;
        cv::resize(img, resized, cv::Size(224, 224));
        cv::cvtColor(resized, rgb, cv::COLOR_RGBA2RGB);
    1    rgb.convertTo(float_img, CV_32FC3, 1.0f / 255.0f);
        
        std::vector<float32_t> data(1 * 3 * 224 * 224);
        float mean[3] = {0.485f, 0.456f, 0.406f};
        float std_dev[3] = {0.229f, 0.224f, 0.225f};
        
        // HWC to CHW with ImageNet Normalization
        int idx = 0;
        for (int c = 0; c < 3; ++c) {
            for (int h = 0; h < 224; ++h) {
                for (int w = 0; w < 224; ++w) {
                    float pixel = float_img.at<cv::Vec3f>(h, w)[c];
                    data[idx++] = (pixel - mean[c]) / std_dev[c];
                }
            }
        }
        return data;
    };
    
    std::vector<float32_t> front_data = preprocess(frontImg);
    std::vector<float32_t> rear_data = preprocess(rearImg);
    
    std::vector<float32_t*> inputs = { front_data.data(), rear_data.data(), weather.data() };
    
    std::vector<float32_t> output_buf(6); // 6 classes
    std::vector<size_t> output_dims;
    
    mtx.lock();
    sample_app::StatusCode execStatus = app->executeAQIGraphs(inputs, output_buf.data(), output_dims);
    mtx.unlock();
    
    if (execStatus != sample_app::StatusCode::SUCCESS) {
        LOGE("AQI Inference failed");
        return nullptr;
    }
    
    jfloatArray result = env->NewFloatArray(6);
    env->SetFloatArrayRegion(result, 0, 6, output_buf.data());
    return result;
}
