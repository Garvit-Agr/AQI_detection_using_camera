//==============================================================================
//
//  Copyright (c) 2019-2023 Qualcomm Technologies, Inc.
//  All Rights Reserved.
//  Confidential and Proprietary - Qualcomm Technologies, Inc.
//
//==============================================================================

#include <inttypes.h>

#include <cstring>
#include <map>
#include <mutex>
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
//#include "QnnProfile.h"
//#include "QnnError.h"
//#include "QnnSystemContext.h"
#include "../include/QnnTypeMacros.hpp"
//#include "QnnTypes.h"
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

sample_app::QnnSampleApp::QnnSampleApp(QnnFunctionPointers qnnFunctionPointers,
                                       void* backendLibraryHandle,
                                       iotensor::OutputDataType outputDataType,
                                       iotensor::InputDataType inputDataType,
                                       sample_app::ProfilingLevel profilingLevel)
    : m_qnnFunctionPointers(qnnFunctionPointers),
      m_outputDataType(outputDataType),
      m_inputDataType(inputDataType),
      m_profilingLevel(profilingLevel),
      m_cachedBinaryPath("libmodel-MiDAS_quant.serialized.bin"),
      m_backendLibraryHandle(backendLibraryHandle),
      m_isBackendInitialized(false),
      m_isContextCreated(false) {
  return;
}

sample_app::QnnSampleApp::~QnnSampleApp() {
  // Free Profiling object if it was created
  if (m_graphsInfo) {
    m_qnnFunctionPointers.freeGraphInfoFnHandle(&m_graphsInfo, m_graphsCount);
    m_graphsInfo = nullptr;
    m_graphsCount = 0;
  }

  if (nullptr != m_profileBackendHandle) {
//    LOGI("Freeing backend profile object.");
    if (QNN_PROFILE_NO_ERROR !=
        m_qnnFunctionPointers.qnnInterface.profileFree(m_profileBackendHandle)) {
//      LOGE("Could not free backend profile handle.");
    }
    m_profileBackendHandle = nullptr;
  }

  // Free context if not already done
  if (m_isContextCreated) {
//    LOGI("Freeing context");
    if (QNN_CONTEXT_NO_ERROR !=
        m_qnnFunctionPointers.qnnInterface.contextFree(m_context, nullptr)) {
//      LOGE("Could not free context");
    }
  }

  m_isContextCreated = false;
  // Terminate backend
  if (m_isBackendInitialized && nullptr != m_qnnFunctionPointers.qnnInterface.backendFree) {
//    LOGI("Freeing backend");
    if (QNN_BACKEND_NO_ERROR != m_qnnFunctionPointers.qnnInterface.backendFree(m_backendHandle)) {
//      LOGE("Could not free backend");
    }
  }
  m_isBackendInitialized = false;
  // Terminate logging in the backend
  if (nullptr != m_qnnFunctionPointers.qnnInterface.logFree && nullptr != m_logHandle) {
    if (QNN_SUCCESS != m_qnnFunctionPointers.qnnInterface.logFree(m_logHandle)) {
//      LOGW("Unable to terminate logging in the backend.");
    }
  }

  //qnn_wrapper_api::freeGraphsInfo(&m_graphsInfo, m_graphsCount);
  m_graphsInfo = nullptr;
  return;
}

std::string sample_app::QnnSampleApp::getBackendBuildId() {
  char* backendBuildId{nullptr};
  if (QNN_SUCCESS !=
      m_qnnFunctionPointers.qnnInterface.backendGetBuildId((const char**)&backendBuildId)) {
//    LOGE("Unable to get build Id from the backend.");
  }
  return (backendBuildId == nullptr ? std::string("") : std::string(backendBuildId));
}

// Initialize QnnSampleApp. Things it does:
//  1. Create output directory
//  2. Read all input list paths provided
//      during creation.
sample_app::StatusCode sample_app::QnnSampleApp::initialize() {
  // initialize logging in the backend
  if (log::isLogInitialized()) {
    auto logCallback = log::getLogCallback();
    auto logLevel    = log::getLogLevel();
//    LOGI("Initializing logging in the backend. Callback: [%p], Log Level: [%d]",
//             logCallback,
//             logLevel);
    if (QNN_SUCCESS !=
        m_qnnFunctionPointers.qnnInterface.logCreate(logCallback, logLevel, &m_logHandle)) {
//      LOGI("Unable to initialize logging in the backend.");
    }
  } else {
//    LOGI("Logging not available in the backend.");
  }
  return StatusCode::SUCCESS;
}

sample_app::StatusCode sample_app::QnnSampleApp::initializeProfiling() {
  if (ProfilingLevel::OFF != m_profilingLevel) {
//    LOGI("Profiling turned on; level = %d", m_profilingLevel);
    if (ProfilingLevel::BASIC == m_profilingLevel) {
//      LOGI("Basic profiling requested. Creating Qnn Profile object.");
      if (QNN_PROFILE_NO_ERROR !=
          m_qnnFunctionPointers.qnnInterface.profileCreate(
              m_backendHandle, QNN_PROFILE_LEVEL_BASIC, &m_profileBackendHandle)) {
//        LOGI("Unable to create profile handle in the backend.");
        return StatusCode::FAILURE;
      }
    } else if (ProfilingLevel::DETAILED == m_profilingLevel) {
//      LOGI("Detailed profiling requested. Creating Qnn Profile object.");
      if (QNN_PROFILE_NO_ERROR !=
          m_qnnFunctionPointers.qnnInterface.profileCreate(
              m_backendHandle, QNN_PROFILE_LEVEL_DETAILED, &m_profileBackendHandle)) {
//        LOGE("Unable to create profile handle in the backend.");
        return StatusCode::FAILURE;
      }
    }
  }
  return StatusCode::SUCCESS;
}

// Simple method to report error from app to lib.
int32_t sample_app::QnnSampleApp::reportError(const std::string& err) {
//  LOGE("%s", err.c_str());
  return EXIT_FAILURE;
}

// Initialize a QnnBackend.
sample_app::StatusCode sample_app::QnnSampleApp::initializeBackend() {
  auto qnnStatus = m_qnnFunctionPointers.qnnInterface.backendCreate(
      m_logHandle, (const QnnBackend_Config_t**)m_backendConfig, &m_backendHandle);
  if (QNN_BACKEND_NO_ERROR != qnnStatus) {
//    QNN_ERROR("Could not initialize backend due to error = %d", qnnStatus);
//    LOGE("Could not initialize backend due to error");
    return StatusCode::FAILURE;
  }
//  LOGI("Initialize Backend Returned Status success");
  m_isBackendInitialized = true;
  return StatusCode::SUCCESS;
}

// Terminate the backend after done.
sample_app::StatusCode sample_app::QnnSampleApp::terminateBackend() {
  if ((m_isBackendInitialized && nullptr != m_qnnFunctionPointers.qnnInterface.backendFree) &&
      QNN_BACKEND_NO_ERROR != m_qnnFunctionPointers.qnnInterface.backendFree(m_backendHandle)) {
//    LOGE("Could not terminate backend");
    return StatusCode::FAILURE;
  }
  m_isBackendInitialized = false;
  return StatusCode::SUCCESS;
}

// Create a Context in a backend.
sample_app::StatusCode sample_app::QnnSampleApp::createContext() {
  if (QNN_CONTEXT_NO_ERROR != m_qnnFunctionPointers.qnnInterface.contextCreate(
                                  m_backendHandle,
                                  m_deviceHandle,
                                  (const QnnContext_Config_t**)&m_contextConfig,
                                  &m_context)) {
//    LOGE("Could not create context");
    return StatusCode::FAILURE;
  }
  m_isContextCreated = true;
  return StatusCode::SUCCESS;
}

// Free context after done.
sample_app::StatusCode sample_app::QnnSampleApp::freeContext() {
  if (QNN_CONTEXT_NO_ERROR !=
      m_qnnFunctionPointers.qnnInterface.contextFree(m_context, m_profileBackendHandle)) {
//    LOGE("Could not free context");
    return StatusCode::FAILURE;
  }
  m_isContextCreated = false;
  return StatusCode::SUCCESS;
}

// Calls composeGraph function in QNN's model.so.
// composeGraphs is supposed to populate graph related
// information in m_graphsInfo and m_graphsCount.
// m_debug is the option supplied to composeGraphs to
// say that all intermediate tensors including output tensors
// are expected to be read by the app.
sample_app::StatusCode sample_app::QnnSampleApp::composeGraphs() {
  auto returnStatus = StatusCode::SUCCESS;
    __android_log_print(ANDROID_LOG_ERROR, "QNN ", "composing\n");
  if (qnn_wrapper_api::ModelError_t::MODEL_NO_ERROR !=
      m_qnnFunctionPointers.composeGraphsFnHandle(
          m_backendHandle,
          m_qnnFunctionPointers.qnnInterface,
          m_context,
          (const qnn_wrapper_api::GraphConfigInfo_t**)m_graphConfigsInfo,
          m_graphConfigsInfoCount,
          &m_graphsInfo,
          &m_graphsCount,
          false
          //log::getLogCallback(),
          //log::getLogLevel()
          )) {
      __android_log_print(ANDROID_LOG_ERROR, "QNN ", "Failed in composeGraphs()");
    returnStatus = StatusCode::FAILURE;
  }
  return returnStatus;
}

sample_app::StatusCode sample_app::QnnSampleApp::finalizeGraphs() {
  for (size_t graphIdx = 0; graphIdx < m_graphsCount; graphIdx++) {
    if (QNN_GRAPH_NO_ERROR !=
        m_qnnFunctionPointers.qnnInterface.graphFinalize(
            (*m_graphsInfo)[graphIdx].graph, m_profileBackendHandle, nullptr)) {
      return StatusCode::FAILURE;
    }
  }
  if (ProfilingLevel::OFF != m_profilingLevel) {
    extractBackendProfilingInfo(m_profileBackendHandle);
  }
  auto returnStatus = StatusCode::SUCCESS;
  if (!m_saveBinaryName.empty()) {
      __android_log_print(ANDROID_LOG_ERROR, "QNN ",  "Entering save binary\n");
    returnStatus = saveBinary();
  }
  return returnStatus;
}

sample_app::StatusCode sample_app::QnnSampleApp::createFromBinary(char* buffer, long bufferSize) {
  if (nullptr == m_qnnFunctionPointers.qnnSystemInterface.systemContextCreate ||
      nullptr == m_qnnFunctionPointers.qnnSystemInterface.systemContextGetBinaryInfo ||
      nullptr == m_qnnFunctionPointers.qnnSystemInterface.systemContextFree) {
      __android_log_print(ANDROID_LOG_ERROR, "QNN ", "QNN System function pointers are not populated\n");
    return StatusCode::FAILURE;
  }

  if (0 == bufferSize) {
      __android_log_print(ANDROID_LOG_ERROR, "QNN ", "Received path to an empty file. Nothing to deserialize\n");
    return StatusCode::FAILURE;
  }
  if (!buffer) {
      __android_log_print(ANDROID_LOG_ERROR, "QNN ", "Failed to allocate memory.\n");
    return StatusCode::FAILURE;
  }

  // inspect binary info
  auto returnStatus = StatusCode::SUCCESS;
  QnnSystemContext_Handle_t sysCtxHandle{nullptr};
  if (QNN_SUCCESS != m_qnnFunctionPointers.qnnSystemInterface.systemContextCreate(&sysCtxHandle)) {
      __android_log_print(ANDROID_LOG_ERROR, "QNN ", "Could not create system handle.\n");
    returnStatus = StatusCode::FAILURE;
  }
  const QnnSystemContext_BinaryInfo_t* binaryInfo{nullptr};
  Qnn_ContextBinarySize_t binaryInfoSize{0};
  if (StatusCode::SUCCESS == returnStatus &&
      QNN_SUCCESS != m_qnnFunctionPointers.qnnSystemInterface.systemContextGetBinaryInfo(
                         sysCtxHandle,
                         static_cast<void*>(buffer),
                         bufferSize,
                         &binaryInfo,
                         &binaryInfoSize)) {
      __android_log_print(ANDROID_LOG_ERROR, "QNN ", "Failed to get context binary info\n");
    returnStatus = StatusCode::FAILURE;
  }

  // fill GraphInfo_t based on binary info
  if (StatusCode::SUCCESS == returnStatus &&
      !copyMetadataToGraphsInfo(binaryInfo, m_graphsInfo, m_graphsCount)) {
      __android_log_print(ANDROID_LOG_ERROR, "QNN ", "Failed to copy metadata.\n");
    returnStatus = StatusCode::FAILURE;
  }
  m_qnnFunctionPointers.qnnSystemInterface.systemContextFree(sysCtxHandle);
  sysCtxHandle = nullptr;

  if (StatusCode::SUCCESS == returnStatus &&
      nullptr == m_qnnFunctionPointers.qnnInterface.contextCreateFromBinary) {
      __android_log_print(ANDROID_LOG_ERROR, "QNN ", "contextCreateFromBinaryFnHandle is nullptr.\n");
    returnStatus = StatusCode::FAILURE;
  }
  if (StatusCode::SUCCESS == returnStatus &&
      m_qnnFunctionPointers.qnnInterface.contextCreateFromBinary(
          m_backendHandle,
          m_deviceHandle,
          (const QnnContext_Config_t**)&m_contextConfig,
          static_cast<void*>(buffer),
          bufferSize,
          &m_context,
          m_profileBackendHandle)) {
      __android_log_print(ANDROID_LOG_ERROR, "QNN ", "Could not create context from binary.\n");
    returnStatus = StatusCode::FAILURE;
  }
  if (ProfilingLevel::OFF != m_profilingLevel) {
    extractBackendProfilingInfo(m_profileBackendHandle);
  }
  m_isContextCreated = true;
  if (StatusCode::SUCCESS == returnStatus) {
    for (size_t graphIdx = 0; graphIdx < m_graphsCount; graphIdx++) {
      if (nullptr == m_qnnFunctionPointers.qnnInterface.graphRetrieve) {
          __android_log_print(ANDROID_LOG_ERROR, "QNN ", "graphRetrieveFnHandle is nullptr.\n");
        returnStatus = StatusCode::FAILURE;
        break;
      }
      if (QNN_SUCCESS !=
          m_qnnFunctionPointers.qnnInterface.graphRetrieve(
              m_context, (*m_graphsInfo)[graphIdx].graphName, &((*m_graphsInfo)[graphIdx].graph))) {
          __android_log_print(ANDROID_LOG_ERROR, "QNN ", "Unable to retrieve graph handle for graph Idx.\n");
        returnStatus = StatusCode::FAILURE;
      }
    }
  }
  if (StatusCode::SUCCESS != returnStatus) {
    //qnn_wrapper_api::freeGraphsInfo(&m_graphsInfo, m_graphsCount);
  }
  return returnStatus;
}

sample_app::StatusCode sample_app::QnnSampleApp::saveBinary() {
  if (m_saveBinaryName.empty()) {
//    LOGE("No name provided to save binary file.");
    return StatusCode::FAILURE;
  }
  if (nullptr == m_qnnFunctionPointers.qnnInterface.contextGetBinarySize ||
      nullptr == m_qnnFunctionPointers.qnnInterface.contextGetBinary) {
//    LOGE("contextGetBinarySizeFnHandle or contextGetBinaryFnHandle is nullptr.");
    return StatusCode::FAILURE;
  }
  uint64_t requiredBufferSize{0};
  if (QNN_CONTEXT_NO_ERROR !=
      m_qnnFunctionPointers.qnnInterface.contextGetBinarySize(m_context, &requiredBufferSize)) {
//    LOGE("Could not get the required binary size.");
    return StatusCode::FAILURE;
  }
  std::unique_ptr<uint8_t[]> saveBuffer(new uint8_t[requiredBufferSize]);
  if (nullptr == saveBuffer) {
//    LOGE("Could not allocate buffer to save binary.");
    return StatusCode::FAILURE;
  }
  uint64_t writtenBufferSize{0};
  if (QNN_CONTEXT_NO_ERROR !=
      m_qnnFunctionPointers.qnnInterface.contextGetBinary(m_context,
                                                          reinterpret_cast<void*>(saveBuffer.get()),
                                                          requiredBufferSize,
                                                          &writtenBufferSize)) {
//    LOGE("Could not get binary.");
    return StatusCode::FAILURE;
  }
  if (requiredBufferSize < writtenBufferSize) {
    return StatusCode::FAILURE;
  }
  auto dataUtilStatus = tools::datautil::writeBinaryToFile(
      m_outputPath, m_saveBinaryName + ".bin", (uint8_t*)saveBuffer.get(), writtenBufferSize);
  if (tools::datautil::StatusCode::SUCCESS != dataUtilStatus) {
//    LOGE("Error while writing binary to file.");
    return StatusCode::FAILURE;
  }
  return StatusCode::SUCCESS;
}

sample_app::StatusCode sample_app::QnnSampleApp::extractBackendProfilingInfo(
    Qnn_ProfileHandle_t profileHandle) {
  if (nullptr == m_profileBackendHandle) {
//    LOGE("Backend Profile handle is nullptr; may not be initialized.");
    return StatusCode::FAILURE;
  }
  const QnnProfile_EventId_t* profileEvents{nullptr};
  uint32_t numEvents{0};
  if (QNN_PROFILE_NO_ERROR != m_qnnFunctionPointers.qnnInterface.profileGetEvents(
                                  profileHandle, &profileEvents, &numEvents)) {
//    LOGE("Failure in profile get events.");
    return StatusCode::FAILURE;
  }
//  LOGI("ProfileEvents: [%p], numEvents: [%d]", profileEvents, numEvents);
  for (size_t event = 0; event < numEvents; event++) {
    extractProfilingEvent(*(profileEvents + event));
    extractProfilingSubEvents(*(profileEvents + event));
  }
  return StatusCode::SUCCESS;
}

sample_app::StatusCode sample_app::QnnSampleApp::extractProfilingSubEvents(
    QnnProfile_EventId_t profileEventId) {
  const QnnProfile_EventId_t* profileSubEvents{nullptr};
  uint32_t numSubEvents{0};
  if (QNN_PROFILE_NO_ERROR != m_qnnFunctionPointers.qnnInterface.profileGetSubEvents(
                                  profileEventId, &profileSubEvents, &numSubEvents)) {
//    LOGE("Failure in profile get sub events.");
    return StatusCode::FAILURE;
  }
//  QNN_DEBUG("ProfileSubEvents: [%p], numSubEvents: [%d]", profileSubEvents, numSubEvents);
  for (size_t subEvent = 0; subEvent < numSubEvents; subEvent++) {
    extractProfilingEvent(*(profileSubEvents + subEvent));
    extractProfilingSubEvents(*(profileSubEvents + subEvent));
  }
  return StatusCode::SUCCESS;
}

namespace {
struct ProfStat { double sum = 0; long n = 0; uint32_t unit = 0; };
std::mutex g_profMtx;
std::map<std::string, ProfStat> g_prof;            // key: identifier|unit
std::vector<std::string> g_profOrder;              // first-seen order, so the report follows the graph
}

std::string sample_app::profileReport() {
  std::lock_guard<std::mutex> lock(g_profMtx);
  std::string out = "event,unit,executions,average\n";
  static const char* units[] = {"", "us", "bytes", "cycles", "count", "object", "none"};
  for (const auto& key : g_profOrder) {
    const ProfStat& s = g_prof[key];
    std::string name = key.substr(0, key.rfind('|'));
    for (auto& c : name) if (c == ',') c = ';';
    char row[64];
    snprintf(row, sizeof(row), ",%s,%ld,%.1f\n", s.unit < 7 ? units[s.unit] : "backend", s.n, s.n ? s.sum / s.n : 0.0);
    out += name + row;
  }
  return out;
}

void sample_app::profileReset() {
  std::lock_guard<std::mutex> lock(g_profMtx);
  g_prof.clear();
  g_profOrder.clear();
}

sample_app::StatusCode sample_app::QnnSampleApp::extractProfilingEvent(
    QnnProfile_EventId_t profileEventId) {
  QnnProfile_EventData_t eventData;
  if (QNN_PROFILE_NO_ERROR !=
      m_qnnFunctionPointers.qnnInterface.profileGetEventData(profileEventId, &eventData)) {
//    LOGE("Failure in profile get event type.");
    return StatusCode::FAILURE;
  }
  std::string key = std::string(eventData.identifier ? eventData.identifier : "event " + std::to_string(eventData.type))
                    + "|" + std::to_string(eventData.unit);
  std::lock_guard<std::mutex> lock(g_profMtx);
  auto it = g_prof.find(key);
  if (it == g_prof.end()) { g_profOrder.push_back(key); it = g_prof.emplace(key, ProfStat{}).first; }
  it->second.sum += (double) eventData.value;
  it->second.n++;
  it->second.unit = eventData.unit;
  return StatusCode::SUCCESS;
}

sample_app::StatusCode sample_app::QnnSampleApp::verifyFailReturnStatus(Qnn_ErrorHandle_t errCode) {
  auto returnStatus = sample_app::StatusCode::FAILURE;
  switch (errCode) {
    case QNN_COMMON_ERROR_SYSTEM_COMMUNICATION:
      returnStatus = sample_app::StatusCode::FAILURE_SYSTEM_COMMUNICATION_ERROR;
      break;
    case QNN_COMMON_ERROR_SYSTEM:
      returnStatus = sample_app::StatusCode::FAILURE_SYSTEM_ERROR;
      break;
    case QNN_COMMON_ERROR_NOT_SUPPORTED:
      returnStatus = sample_app::StatusCode::QNN_FEATURE_UNSUPPORTED;
      break;
    default:
      break;
  }
  return returnStatus;
}

sample_app::StatusCode sample_app::QnnSampleApp::isDevicePropertySupported() {
  if (nullptr != m_qnnFunctionPointers.qnnInterface.propertyHasCapability) {
    auto qnnStatus =
        m_qnnFunctionPointers.qnnInterface.propertyHasCapability(QNN_PROPERTY_GROUP_DEVICE);
    if (QNN_PROPERTY_NOT_SUPPORTED == qnnStatus) {
//      LOGI("Device property is not supported");
    }
    if (QNN_PROPERTY_ERROR_UNKNOWN_KEY == qnnStatus) {
//      LOGI("Device property is not known to backend");
      return StatusCode::FAILURE;
    }
  }
  return StatusCode::SUCCESS;
}

sample_app::StatusCode sample_app::QnnSampleApp::createDevice() {
  if (nullptr != m_qnnFunctionPointers.qnnInterface.deviceCreate) {
    auto qnnStatus =
        m_qnnFunctionPointers.qnnInterface.deviceCreate(m_logHandle, nullptr, &m_deviceHandle);
    if (QNN_SUCCESS != qnnStatus && QNN_DEVICE_ERROR_UNSUPPORTED_FEATURE != qnnStatus) {
//      LOGE("Failed to create device");
      return verifyFailReturnStatus(qnnStatus);
    }
  }
  return StatusCode::SUCCESS;
}

sample_app::StatusCode sample_app::QnnSampleApp::freeDevice() {
  if (nullptr != m_qnnFunctionPointers.qnnInterface.deviceFree) {
    auto qnnStatus = m_qnnFunctionPointers.qnnInterface.deviceFree(m_deviceHandle);
    if (QNN_SUCCESS != qnnStatus && QNN_DEVICE_ERROR_UNSUPPORTED_FEATURE != qnnStatus) {
//      LOGE("Failed to free device");
      return verifyFailReturnStatus(qnnStatus);
    }
  }
  return StatusCode::SUCCESS;
}

sample_app::StatusCode fillDims(std::vector<size_t>& dims,uint32_t* inDimensions, uint32_t rank) {
  if (nullptr == inDimensions) {
  QNN_ERROR("input dimensions is nullptr");
    __android_log_print(ANDROID_LOG_ERROR, "QNN ", "******************************************************************** input dimensions is nullptr\n");
  return sample_app::StatusCode::FAILURE;
  }
  for (size_t r = 0; r < rank; r++) {
  dims.push_back(inDimensions[r]);
  }
  return sample_app::StatusCode::SUCCESS;
}

// float -> IEEE half, rounded to nearest even (inputs of FP16 graphs)
static uint16_t floatToHalf(float f) {
    uint32_t x; memcpy(&x, &f, 4);
    uint32_t sign = (x >> 16) & 0x8000;
    int32_t exp = (int32_t) ((x >> 23) & 0xFF) - 127 + 15;
    uint32_t man = x & 0x7FFFFF;
    if (((x >> 23) & 0xFF) == 0xFF) return (uint16_t) (sign | 0x7C00 | (man ? 0x200 : 0));   // inf / nan
    if (exp >= 31) return (uint16_t) (sign | 0x7C00);                                          // too big: inf
    if (exp <= 0) {                                                                             // subnormal or 0
        if (exp < -10) return (uint16_t) sign;
        man |= 0x800000;
        uint32_t shift = (uint32_t) (14 - exp);
        uint32_t h = man >> shift, rem = man & ((1u << shift) - 1), half = 1u << (shift - 1);
        if (rem > half || (rem == half && (h & 1))) h++;
        return (uint16_t) (sign | h);
    }
    uint32_t h = sign | ((uint32_t) exp << 10) | (man >> 13), rem = man & 0x1FFF;
    if (rem > 0x1000 || (rem == 0x1000 && (h & 1))) h++;                                     // may carry into exp: fine
    return (uint16_t) h;
}

sample_app::StatusCode copyFromFloatToNative(float* floatBuffer,
                                             Qnn_Tensor_t* tensor) {
    if (nullptr == floatBuffer || nullptr == tensor) {
        QNN_ERROR("copyFromFloatToNative(): received a nullptr");
        return sample_app::StatusCode::FAILURE;
    }

    sample_app::StatusCode returnStatus = sample_app::StatusCode::SUCCESS;
    std::vector<size_t> dims;
    fillDims(dims, QNN_TENSOR_GET_DIMENSIONS(tensor), QNN_TENSOR_GET_RANK(tensor));

    switch (QNN_TENSOR_GET_DATA_TYPE(tensor)) {
        case QNN_DATATYPE_UFIXED_POINT_8:
            __android_log_print(ANDROID_LOG_ERROR, "QNN ","ufp8\n");
            datautil::floatToTfN<uint8_t>(static_cast<uint8_t*>(QNN_TENSOR_GET_CLIENT_BUF(tensor).data),
                                          floatBuffer,
                                          QNN_TENSOR_GET_QUANT_PARAMS(tensor).scaleOffsetEncoding.offset,
                                          QNN_TENSOR_GET_QUANT_PARAMS(tensor).scaleOffsetEncoding.scale,
                                          datautil::calculateElementCount(dims));
            break;

        case QNN_DATATYPE_UFIXED_POINT_16:
            __android_log_print(ANDROID_LOG_ERROR, "QNN ","ufp16\n");
            datautil::floatToTfN<uint16_t>(static_cast<uint16_t*>(QNN_TENSOR_GET_CLIENT_BUF(tensor).data),
                                           floatBuffer,
                                           QNN_TENSOR_GET_QUANT_PARAMS(tensor).scaleOffsetEncoding.offset,
                                           QNN_TENSOR_GET_QUANT_PARAMS(tensor).scaleOffsetEncoding.scale,
                                           datautil::calculateElementCount(dims));
            break;

        case QNN_DATATYPE_UINT_8:
            __android_log_print(ANDROID_LOG_ERROR, "QNN ","uint8\n");
            if (datautil::StatusCode::SUCCESS !=
                datautil::castFromFloat<uint8_t>(
                        static_cast<uint8_t*>(QNN_TENSOR_GET_CLIENT_BUF(tensor).data),
                        floatBuffer,
                        datautil::calculateElementCount(dims))) {
                QNN_ERROR("failure in castFromFloat<uint8_t>");
                returnStatus = sample_app::StatusCode::FAILURE;
            }
            break;

        case QNN_DATATYPE_UINT_16:
            __android_log_print(ANDROID_LOG_ERROR, "QNN ","uint16\n");
            if (datautil::StatusCode::SUCCESS !=
                datautil::castFromFloat<uint16_t>(
                        static_cast<uint16_t*>(QNN_TENSOR_GET_CLIENT_BUF(tensor).data),
                        floatBuffer,
                        datautil::calculateElementCount(dims))) {
                QNN_ERROR("failure in castFromFloat<uint16_t>");
                returnStatus = sample_app::StatusCode::FAILURE;
            }
            break;

        case QNN_DATATYPE_UINT_32:
            __android_log_print(ANDROID_LOG_ERROR, "QNN ","uint32\n");
            if (datautil::StatusCode::SUCCESS !=
                datautil::castFromFloat<uint32_t>(
                        static_cast<uint32_t*>(QNN_TENSOR_GET_CLIENT_BUF(tensor).data),
                        floatBuffer,
                        datautil::calculateElementCount(dims))) {
                QNN_ERROR("failure in castFromFloat<uint32_t>");
                returnStatus = sample_app::StatusCode::FAILURE;
            }
            break;

        case QNN_DATATYPE_INT_8:
            __android_log_print(ANDROID_LOG_ERROR, "QNN ","int8\n");
            if (datautil::StatusCode::SUCCESS !=
                datautil::castFromFloat<int8_t>(
                        static_cast<int8_t*>(QNN_TENSOR_GET_CLIENT_BUF(tensor).data),
                        floatBuffer,
                        datautil::calculateElementCount(dims))) {
                QNN_ERROR("failure in castFromFloat<int8_t>");
                returnStatus = sample_app::StatusCode::FAILURE;
            }
            break;

        case QNN_DATATYPE_INT_16:
            __android_log_print(ANDROID_LOG_ERROR, "QNN ","int16\n");
            if (datautil::StatusCode::SUCCESS !=
                datautil::castFromFloat<int16_t>(
                        static_cast<int16_t*>(QNN_TENSOR_GET_CLIENT_BUF(tensor).data),
                        floatBuffer,
                        datautil::calculateElementCount(dims))) {
                QNN_ERROR("failure in castFromFloat<int16_t>");
                returnStatus = sample_app::StatusCode::FAILURE;
            }
            break;

        case QNN_DATATYPE_INT_32:
            __android_log_print(ANDROID_LOG_ERROR, "QNN ","int32\n");
            if (datautil::StatusCode::SUCCESS !=
                datautil::castFromFloat<int32_t>(
                        static_cast<int32_t*>(QNN_TENSOR_GET_CLIENT_BUF(tensor).data),
                        floatBuffer,
                        datautil::calculateElementCount(dims))) {
                QNN_ERROR("failure in castFromFloat<int32_t>");
                __android_log_print(ANDROID_LOG_ERROR, "QNN ","\"failure in castFromFloat<int32_t>\"\n");
                returnStatus = sample_app::StatusCode::FAILURE;
            }
            break;

        case QNN_DATATYPE_BOOL_8:
            __android_log_print(ANDROID_LOG_ERROR, "QNN ","bool8\n");
            if (datautil::StatusCode::SUCCESS !=
                datautil::castFromFloat<uint8_t>(
                        static_cast<uint8_t*>(QNN_TENSOR_GET_CLIENT_BUF(tensor).data),
                        floatBuffer,
                        datautil::calculateElementCount(dims))) {
                QNN_ERROR("failure in castFromFloat<bool>");
                returnStatus = sample_app::StatusCode::FAILURE;
            }
            break;

        case QNN_DATATYPE_FLOAT_32:
            __android_log_print(ANDROID_LOG_DEBUG, "QNN ","float32 copyFromFloatToNative\n");
            memcpy(QNN_TENSOR_GET_CLIENT_BUF(tensor).data,
                   floatBuffer,
                   datautil::calculateElementCount(dims) * sizeof(float));
            break;

        case QNN_DATATYPE_FLOAT_16: {          // FP16 models (Transformer + ML on the GPU)
            uint16_t* out = static_cast<uint16_t*>(QNN_TENSOR_GET_CLIENT_BUF(tensor).data);
            size_t n = datautil::calculateElementCount(dims);
            for (size_t i = 0; i < n; i++) out[i] = floatToHalf(floatBuffer[i]);
            break;
        }

        default:
            QNN_ERROR("Datatype not supported yet! Type = %d", (int)QNN_TENSOR_GET_DATA_TYPE(tensor));
            __android_log_print(ANDROID_LOG_ERROR, "QNN ", "copyFromFloatToNative -> Datatype not supported yet! Type = %d\n", (int)QNN_TENSOR_GET_DATA_TYPE(tensor));
            returnStatus = sample_app::StatusCode::FAILURE;
            break;
    }
    return returnStatus;
}


// executeGraphs() that is currently used by qnn-sample-app's main.cpp.
// This function runs all the graphs present in model.so by reading
// inputs from input_list based files and writes output to .raw files.
sample_app::StatusCode sample_app::QnnSampleApp::executeGraphs(float32_t* input_buffer,cv::Mat output_buffer[2],std::vector<size_t> output_dims[2]) {
  auto returnStatus = StatusCode::SUCCESS;
  __android_log_print(ANDROID_LOG_DEBUG, "QNN ", "execute is running\n");
  __android_log_print(ANDROID_LOG_ERROR, "QNN ", "graphs = %d\n",m_graphsCount);

  for (size_t graphIdx = 0; graphIdx < m_graphsCount; graphIdx++) {
    Qnn_Tensor_t* inputs  = nullptr;
    Qnn_Tensor_t* outputs = nullptr;
    __android_log_print(ANDROID_LOG_ERROR, "QNN ", "Setting up io tensors\n");

    if (iotensor::StatusCode::SUCCESS !=
        m_ioTensor.setupInputAndOutputTensors(&inputs, &outputs, (*m_graphsInfo)[graphIdx])) {
      returnStatus = StatusCode::FAILURE;
      __android_log_print(ANDROID_LOG_ERROR, "QNN ", "input  fail\n");
      break;
    }
    __android_log_print(ANDROID_LOG_ERROR, "QNN ", "graphs = %d\n",m_graphsCount);
    auto graphInfo     = (*m_graphsInfo)[graphIdx];
        ///////////
        if (nullptr == inputs) {
          QNN_ERROR("inputs is nullptr");
          return StatusCode::FAILURE;
        }
        auto inputCount = graphInfo.numInputTensors;

        __android_log_print(ANDROID_LOG_ERROR, "QNN ", "inputCount = %d\n",inputCount);
        for (size_t inputIdx = 0; inputIdx < inputCount; inputIdx++) {
          if (m_inputDataType == iotensor::InputDataType::FLOAT &&
              QNN_TENSOR_GET_DATA_TYPE(inputs) != QNN_DATATYPE_FLOAT_32) {
            float32_t * fileToBuffer = input_buffer;

            returnStatus = copyFromFloatToNative(reinterpret_cast<float32_t *>(fileToBuffer), inputs); // Copy uint8_t* image to input
          }
          //TODO for multi input
          if (StatusCode::SUCCESS != returnStatus) {
//            LOGE("populateInputTensorFromFiles failed for input ");
            return returnStatus;
          }

        }
        __android_log_print(ANDROID_LOG_ERROR, "QNN ", "populateInputTensor done\n");

        if(QNN_TENSOR_GET_DATA_TYPE(outputs) == QNN_DATATYPE_UFIXED_POINT_8)
            __android_log_print(ANDROID_LOG_ERROR, "QNN ", "output dtype is QNN_DATATYPE_UFIXED_POINT_8\n");


      float32_t * bufferToWrite0 = reinterpret_cast<float32_t*>(QNN_TENSOR_GET_CLIENT_BUF(outputs).data);
        ///////////
        if (StatusCode::SUCCESS == returnStatus) {
          Qnn_ErrorHandle_t executeStatus = QNN_GRAPH_NO_ERROR;
          executeStatus =
              m_qnnFunctionPointers.qnnInterface.graphExecute(graphInfo.graph,
                                                              inputs,
                                                              graphInfo.numInputTensors,
                                                              outputs,
                                                              graphInfo.numOutputTensors,
                                                              m_profileBackendHandle,
                                                              nullptr);
          if (QNN_GRAPH_NO_ERROR != executeStatus) {
              __android_log_print(ANDROID_LOG_ERROR, "QNN ", "executeStatus %d",executeStatus);
            returnStatus = StatusCode::FAILURE;
          }
          if (StatusCode::SUCCESS == returnStatus) {
          //////////////////
          if (nullptr == outputs) {
//            LOGE("Received nullptr");
            return StatusCode::FAILURE;
          }

          ///////////////////////TODO
//        returnStatus =returnStatus = convertAndWriteOutputTensorInFloat(
//          &(outputs[outputIdx]), outputPaths, outputFile, outputBatchSize);


      for (size_t outputIdx = 0; outputIdx < graphInfo.numOutputTensors; outputIdx++) {

          Qnn_Tensor_t* output = &outputs[outputIdx];
          fillDims(output_dims[outputIdx], QNN_TENSOR_GET_DIMENSIONS(output), QNN_TENSOR_GET_RANK(output));
          for(int dimi=0;dimi<output_dims[outputIdx].size();dimi++){
              __android_log_print(ANDROID_LOG_ERROR, "QNN ", "output_dims[%d][%d] = %d\n", outputIdx, dimi, output_dims[outputIdx][dimi]);
          }
          float32_t* floatBuffer = nullptr;
          size_t elementCount = datautil::calculateElementCount(output_dims[outputIdx]);
          float32_t** buffer = &floatBuffer;

          *buffer = (float32_t*)malloc(elementCount * sizeof(float32_t));
          if (nullptr == *buffer) {
              __android_log_print(ANDROID_LOG_ERROR, "QNN ", "mem alloc failed for *buffer\n");
              return StatusCode::FAILURE;
          }

          if (StatusCode::SUCCESS != returnStatus) {
              __android_log_print(ANDROID_LOG_ERROR, "QNN ", "failure in allocateBuffer<float>\n");
              return StatusCode::FAILURE;
          }

          Qnn_Tensor_t* tensor = output;
          float32_t** out = &floatBuffer;
            switch (QNN_TENSOR_GET_DATA_TYPE(tensor)) {
              case QNN_DATATYPE_UFIXED_POINT_8:
                if (datautil::StatusCode::SUCCESS !=
                    datautil::tfNToFloat<uint8_t>(
                            *out,
                            reinterpret_cast<uint8_t*>(QNN_TENSOR_GET_CLIENT_BUF(tensor).data),
                            QNN_TENSOR_GET_QUANT_PARAMS(tensor).scaleOffsetEncoding.offset,
                            QNN_TENSOR_GET_QUANT_PARAMS(tensor).scaleOffsetEncoding.scale,
                            elementCount)) {
                  QNN_ERROR("failure in tfNToFloat<uint8_t>");
                  returnStatus = StatusCode::FAILURE;
                }
                    break;

              case QNN_DATATYPE_UFIXED_POINT_16:
                if (datautil::StatusCode::SUCCESS !=
                    datautil::tfNToFloat<uint16_t>(
                            *out,
                            reinterpret_cast<uint16_t*>(QNN_TENSOR_GET_CLIENT_BUF(tensor).data),
                            QNN_TENSOR_GET_QUANT_PARAMS(tensor).scaleOffsetEncoding.offset,
                            QNN_TENSOR_GET_QUANT_PARAMS(tensor).scaleOffsetEncoding.scale,
                            elementCount)) {
                  QNN_ERROR("failure in tfNToFloat<uint8_t>");
                  returnStatus = StatusCode::FAILURE;
                }
                    break;

              case QNN_DATATYPE_UINT_8:
                if (datautil::StatusCode::SUCCESS !=
                    datautil::castToFloat<uint8_t>(
                            *out,
                            reinterpret_cast<uint8_t*>(QNN_TENSOR_GET_CLIENT_BUF(tensor).data),
                            elementCount)) {
                  QNN_ERROR("failure in castToFloat<uint8_t>");
                  returnStatus = StatusCode::FAILURE;
                }
                    break;

              case QNN_DATATYPE_UINT_16:
                if (datautil::StatusCode::SUCCESS !=
                    datautil::castToFloat<uint16_t>(
                            *out,
                            reinterpret_cast<uint16_t*>(QNN_TENSOR_GET_CLIENT_BUF(tensor).data),
                            elementCount)) {
                  QNN_ERROR("failure in castToFloat<uint16_t>");
                  returnStatus = StatusCode::FAILURE;
                }
                    break;

              case QNN_DATATYPE_UINT_32:
                if (datautil::StatusCode::SUCCESS !=
                    datautil::castToFloat<uint32_t>(
                            *out,
                            reinterpret_cast<uint32_t*>(QNN_TENSOR_GET_CLIENT_BUF(tensor).data),
                            elementCount)) {
                  QNN_ERROR("failure in castToFloat<uint32_t>");
                  returnStatus = StatusCode::FAILURE;
                }
                    break;

              case QNN_DATATYPE_INT_8:
                if (datautil::StatusCode::SUCCESS !=
                    datautil::castToFloat<int8_t>(
                            *out,
                            reinterpret_cast<int8_t*>(QNN_TENSOR_GET_CLIENT_BUF(tensor).data),
                            elementCount)) {
                  QNN_ERROR("failure in castToFloat<int8_t>");
                  returnStatus = StatusCode::FAILURE;
                }
                    break;

              case QNN_DATATYPE_INT_16:
                if (datautil::StatusCode::SUCCESS !=
                    datautil::castToFloat<int16_t>(
                            *out,
                            reinterpret_cast<int16_t*>(QNN_TENSOR_GET_CLIENT_BUF(tensor).data),
                            elementCount)) {
                  QNN_ERROR("failure in castToFloat<int16_t>");
                  returnStatus = StatusCode::FAILURE;
                }
                    break;

              case QNN_DATATYPE_INT_32:
                if (datautil::StatusCode::SUCCESS !=
                    datautil::castToFloat<int32_t>(
                            *out,
                            reinterpret_cast<int32_t*>(QNN_TENSOR_GET_CLIENT_BUF(tensor).data),
                            elementCount)) {
                  QNN_ERROR("failure in castToFloat<int32_t>");
                  returnStatus = StatusCode::FAILURE;
                }
                    break;

              case QNN_DATATYPE_BOOL_8:
                if (datautil::StatusCode::SUCCESS !=
                    datautil::castToFloat<uint8_t>(
                            *out,
                            reinterpret_cast<uint8_t*>(QNN_TENSOR_GET_CLIENT_BUF(tensor).data),
                            elementCount)) {
                  QNN_ERROR("failure in castToFloat<bool>");
                  returnStatus = StatusCode::FAILURE;
                }
                    break;

              default:
                float *in = reinterpret_cast<float32_t*>(QNN_TENSOR_GET_CLIENT_BUF(tensor).data);
                float32_t* output_1 = *out;
                if (nullptr == *out || nullptr == in) {
                  QNN_ERROR("Received a nullptr");
                  return StatusCode::FAILURE;
                }

                for (size_t i = 0; i < elementCount; i++) {
                  output_1[i] = in[i];
                 }
                 __android_log_print(ANDROID_LOG_ERROR, "QNN ", "Datatype not supported yet 0x%x\n", QNN_TENSOR_GET_DATA_TYPE(tensor));
                 QNN_ERROR("Datatype not supported yet!");
                 returnStatus = StatusCode::SUCCESS;
                    break;
            }
            if (StatusCode::SUCCESS != returnStatus) {
              __android_log_print(ANDROID_LOG_ERROR, "QNN ", "freeing *out\n");
              QNN_DEBUG("freeing *out");
              if (*out != nullptr) {
                free(*out);
                *out = nullptr;
              }
            }
        ///////////////////////////
          if (StatusCode::SUCCESS != returnStatus) {
              __android_log_print(ANDROID_LOG_ERROR, "QNN ", "failure in convertToFloat\n");
              QNN_ERROR("failure in convertToFloat");
              return StatusCode::FAILURE;
          }

          float32_t* bufferToWrite = reinterpret_cast<float32_t*>(floatBuffer);
//            datautil::writeBatchDataToFile(
//                    outputPaths, fileName, dims, QNN_DATATYPE_FLOAT_32, bufferToWrite, outputBatchSize))

          //////////////////////////////
          size_t length = elementCount * sizeof(float32_t);
          __android_log_print(ANDROID_LOG_DEBUG, "QNN ", "after output length = %d\n",length);
          __android_log_print(ANDROID_LOG_ERROR, "QNN ", "Number of outputTensors = %d\n",  graphInfo.numOutputTensors);

          std::string outputFilePrefix;
          if (nullptr != QNN_TENSOR_GET_NAME(outputs[outputIdx]) &&
              strlen(QNN_TENSOR_GET_NAME(outputs[outputIdx])) > 0) {
              outputFilePrefix = std::string(QNN_TENSOR_GET_NAME(outputs[outputIdx]));
          }

          //output_buffer[outputIdx]  = cv::Mat(output_dims[outputIdx][1], output_dims[outputIdx][2], CV_32FC1, reinterpret_cast<uchar*>(bufferToWrite));
          output_buffer[outputIdx] = cv::Mat(output_dims[outputIdx][1], output_dims[outputIdx][2], CV_32FC1);
          if (bufferToWrite != nullptr) {
             if (output_buffer[outputIdx].data == nullptr) {
                 __android_log_print(ANDROID_LOG_ERROR, "QNN ", "mat.data is NULL\n");
                 break;
             }

             std::memcpy(output_buffer[outputIdx].ptr<float32_t>(), static_cast<float32_t*>(bufferToWrite),
                         output_dims[outputIdx][1] * output_dims[outputIdx][2] * sizeof(float32_t));

             free(bufferToWrite);
          }

      }
          //////////////////

          }
        }
        if (StatusCode::SUCCESS != returnStatus) {
          break;
        }

    auto tearReturnStatus = static_cast<StatusCode>(m_ioTensor.tearDownInputAndOutputTensors(
            inputs, outputs, graphInfo.numInputTensors, graphInfo.numOutputTensors));
    if (StatusCode::SUCCESS == tearReturnStatus) {
      __android_log_print(ANDROID_LOG_ERROR, "QNN ", "tearReturnStatus executed successfully\n");
      break;
    }
  }
    __android_log_print(ANDROID_LOG_ERROR, "QNN ", "executegraph done returnstatus %d\n", returnStatus);
  return returnStatus;
}


sample_app::StatusCode sample_app::QnnSampleApp::deinitialize() {
  auto returnStatus = StatusCode::SUCCESS;
  // Free Profiling object if it was created
  if (m_graphsInfo) {
    m_qnnFunctionPointers.freeGraphInfoFnHandle(&m_graphsInfo, m_graphsCount);
    m_graphsInfo = nullptr;
    m_graphsCount = 0;
  }

  if (nullptr != m_profileBackendHandle) {
    if (QNN_PROFILE_NO_ERROR !=
       m_qnnFunctionPointers.qnnInterface.profileFree(m_profileBackendHandle)) {
       //LOGE("Could not free backend profile handle.");
    }
    m_profileBackendHandle = nullptr;
  }
  // Free context if not already done

  if (m_isContextCreated) {
    //  LOGI("Freeing context");
    if (QNN_CONTEXT_NO_ERROR !=
        m_qnnFunctionPointers.qnnInterface.contextFree(m_context, nullptr)) {
       //LOGE("Could not free context");
       }
  }

  m_isContextCreated = false;
  // Terminate backend
  if (m_isBackendInitialized && nullptr != m_qnnFunctionPointers.qnnInterface.backendFree) {
    //  LOGI("Freeing backend");

    if (QNN_BACKEND_NO_ERROR != m_qnnFunctionPointers.qnnInterface.backendFree(m_backendHandle)) {
      //LOGE("Could not free backend");
    }
  }
  m_isBackendInitialized = false;

  // Terminate logging in the backend
  if (nullptr != m_qnnFunctionPointers.qnnInterface.logFree && nullptr != m_logHandle) {
    if (QNN_SUCCESS != m_qnnFunctionPointers.qnnInterface.logFree(m_logHandle)) {
       //LOGW("Unable to terminate logging in the backend.");
    }
  }

  if (nullptr != m_qnnFunctionPointers.qnnInterface.deviceFree) {
    auto qnnStatus = m_qnnFunctionPointers.qnnInterface.deviceFree(m_deviceHandle);
    if (QNN_SUCCESS != qnnStatus && QNN_DEVICE_ERROR_UNSUPPORTED_FEATURE != qnnStatus) {
     //  LOGE("Failed to free device");
     return verifyFailReturnStatus(qnnStatus);
    }
  }


  return returnStatus;
}



// Frees the input/output tensors set up for one run when it goes out of scope (on every return path).
// Without it each model run leaked its tensors (~1.2 MB), which filled the memory during a benchmark.
namespace {
struct TensorTeardown {
    iotensor::IOTensor& io;
    Qnn_Tensor_t*& in;
    Qnn_Tensor_t*& out;
    size_t nIn, nOut;
    ~TensorTeardown() { io.tearDownInputAndOutputTensors(in, out, nIn, nOut); }
};
}

sample_app::StatusCode sample_app::QnnSampleApp::executeAQIGraphs(std::vector<float32_t*> input_buffers, float32_t* output_buffer, std::vector<size_t>& output_dims) {
    auto returnStatus = StatusCode::SUCCESS;
    
    if (m_graphsCount == 0 || m_graphsInfo == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, "QNN", "Invalid m_graphsCount or m_graphsInfo");
        return StatusCode::FAILURE;
    }
    
    for (size_t graphIdx = 0; graphIdx < m_graphsCount; graphIdx++) {
        
        auto graphInfo = (*m_graphsInfo)[graphIdx];
        
        Qnn_Tensor_t* inputs = nullptr;
        Qnn_Tensor_t* outputs = nullptr;
        
        if (iotensor::StatusCode::SUCCESS != m_ioTensor.setupInputAndOutputTensors(&inputs, &outputs, graphInfo)) {
            __android_log_print(ANDROID_LOG_ERROR, "QNN", "setupInputAndOutputTensors failed");
            return StatusCode::FAILURE;
        }
        
        if (nullptr == inputs || nullptr == outputs) {
            __android_log_print(ANDROID_LOG_ERROR, "QNN", "inputs or outputs is nullptr");
            return StatusCode::FAILURE;
        }
        TensorTeardown teardown{m_ioTensor, inputs, outputs, graphInfo.numInputTensors, graphInfo.numOutputTensors};
        
        auto inputCount = graphInfo.numInputTensors;
        
        if (inputCount != input_buffers.size()) {
            __android_log_print(ANDROID_LOG_ERROR, "QNN", "input count mismatch");
            return StatusCode::FAILURE;
        }
        
        for (size_t inputIdx = 0; inputIdx < inputCount; inputIdx++) {
            returnStatus = copyFromFloatToNative(input_buffers[inputIdx], &inputs[inputIdx]);
            if (StatusCode::SUCCESS != returnStatus) {
                __android_log_print(ANDROID_LOG_ERROR, "QNN", "copyFromFloatToNative failed for idx=%zu", inputIdx);
                return returnStatus;
            }
        }
        Qnn_ErrorHandle_t executeStatus = m_qnnFunctionPointers.qnnInterface.graphExecute(
            graphInfo.graph, inputs, graphInfo.numInputTensors,
            outputs, graphInfo.numOutputTensors, m_profileBackendHandle, nullptr);
            
        if (QNN_GRAPH_NO_ERROR != executeStatus) return StatusCode::FAILURE;
        
        Qnn_Tensor_t* output = &outputs[0];
        fillDims(output_dims, QNN_TENSOR_GET_DIMENSIONS(output), QNN_TENSOR_GET_RANK(output));
        size_t elementCount = datautil::calculateElementCount(output_dims);
        
        if (QNN_TENSOR_GET_DATA_TYPE(output) == QNN_DATATYPE_FLOAT_32) {
            float32_t* in_buf = reinterpret_cast<float32_t*>(QNN_TENSOR_GET_CLIENT_BUF(output).data);
            for(size_t i=0; i<elementCount; i++) {
                output_buffer[i] = in_buf[i];
            }
        }
    }
    return StatusCode::SUCCESS;
}


// Multi-output variant used by the Transformer + ML model (aqi_logits, season_logits, time_logits, last_token).
// Every output tensor is converted to float (handles float32/float16/quantized types) and returned with its name.
static float halfToFloat(uint16_t h) {
    uint32_t sign = (h >> 15) & 1, exp = (h >> 10) & 0x1F, man = h & 0x3FF, bits;
    if (exp == 0) {
        if (man == 0) bits = sign << 31;
        else { exp = 1; while (!(man & 0x400)) { man <<= 1; exp--; } man &= 0x3FF; bits = (sign << 31) | ((exp + 112) << 23) | (man << 13); }
    } else if (exp == 31) bits = (sign << 31) | 0x7F800000 | (man << 13);
    else bits = (sign << 31) | ((exp + 112) << 23) | (man << 13);
    float f; memcpy(&f, &bits, 4); return f;
}

sample_app::StatusCode sample_app::QnnSampleApp::executeAQIGraphsMulti(std::vector<float32_t*> input_buffers,
                                                                       std::vector<std::string>& outputNames,
                                                                       std::vector<std::vector<float>>& outputData) {
    if (m_graphsCount == 0 || m_graphsInfo == nullptr) return StatusCode::FAILURE;
    auto graphInfo = (*m_graphsInfo)[0];
    Qnn_Tensor_t* inputs = nullptr;
    Qnn_Tensor_t* outputs = nullptr;
    if (iotensor::StatusCode::SUCCESS != m_ioTensor.setupInputAndOutputTensors(&inputs, &outputs, graphInfo)) {
        __android_log_print(ANDROID_LOG_ERROR, "QNN", "Multi: setupInputAndOutputTensors failed");
        return StatusCode::FAILURE;
    }
    if (nullptr == inputs || nullptr == outputs) return StatusCode::FAILURE;
    TensorTeardown teardown{m_ioTensor, inputs, outputs, graphInfo.numInputTensors, graphInfo.numOutputTensors};
    if (graphInfo.numInputTensors != input_buffers.size()) {
        __android_log_print(ANDROID_LOG_ERROR, "QNN", "Multi: input count mismatch (%u vs %zu)", graphInfo.numInputTensors, input_buffers.size());
        return StatusCode::FAILURE;
    }
    for (size_t i = 0; i < input_buffers.size(); i++) {
        if (StatusCode::SUCCESS != copyFromFloatToNative(input_buffers[i], &inputs[i])) return StatusCode::FAILURE;
    }
    Qnn_ErrorHandle_t execErr = m_qnnFunctionPointers.qnnInterface.graphExecute(
            graphInfo.graph, inputs, graphInfo.numInputTensors, outputs, graphInfo.numOutputTensors, m_profileBackendHandle, nullptr);
    if (QNN_GRAPH_NO_ERROR != execErr) {
        __android_log_print(ANDROID_LOG_ERROR, "QNN", "Multi: graphExecute failed, error=%" PRIu64, (uint64_t)execErr);
        return StatusCode::FAILURE;
    }
    if (ProfilingLevel::OFF != m_profilingLevel) extractBackendProfilingInfo(m_profileBackendHandle);
    outputNames.clear();
    outputData.clear();
    for (uint32_t o = 0; o < graphInfo.numOutputTensors; o++) {
        Qnn_Tensor_t* t = &outputs[o];
        std::vector<size_t> dims;
        fillDims(dims, QNN_TENSOR_GET_DIMENSIONS(t), QNN_TENSOR_GET_RANK(t));
        size_t n = datautil::calculateElementCount(dims);
        std::vector<float> v(n, 0.f);
        void* raw = QNN_TENSOR_GET_CLIENT_BUF(t).data;
        auto q = QNN_TENSOR_GET_QUANT_PARAMS(t).scaleOffsetEncoding;
        switch (QNN_TENSOR_GET_DATA_TYPE(t)) {
            case QNN_DATATYPE_FLOAT_32: memcpy(v.data(), raw, n * sizeof(float)); break;
            case QNN_DATATYPE_FLOAT_16: for (size_t i = 0; i < n; i++) v[i] = halfToFloat(static_cast<uint16_t*>(raw)[i]); break;
            case QNN_DATATYPE_UFIXED_POINT_8:  datautil::tfNToFloat<uint8_t>(v.data(), static_cast<uint8_t*>(raw), q.offset, q.scale, n); break;
            case QNN_DATATYPE_UFIXED_POINT_16: datautil::tfNToFloat<uint16_t>(v.data(), static_cast<uint16_t*>(raw), q.offset, q.scale, n); break;
            case QNN_DATATYPE_SFIXED_POINT_8:  for (size_t i = 0; i < n; i++) v[i] = (static_cast<int8_t*>(raw)[i] + q.offset) * q.scale; break;
            case QNN_DATATYPE_SFIXED_POINT_16: for (size_t i = 0; i < n; i++) v[i] = (static_cast<int16_t*>(raw)[i] + q.offset) * q.scale; break;
            default:
                __android_log_print(ANDROID_LOG_ERROR, "QNN", "Multi: unsupported output dtype %d", (int)QNN_TENSOR_GET_DATA_TYPE(t));
                return StatusCode::FAILURE;
        }
        const char* nm = QNN_TENSOR_GET_NAME(t);
        outputNames.push_back(nm ? nm : "");
        outputData.push_back(std::move(v));
    }
    return StatusCode::SUCCESS;
}
