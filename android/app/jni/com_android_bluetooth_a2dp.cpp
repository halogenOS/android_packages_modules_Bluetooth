/*
 * Copyright (C) 2012 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

#define LOG_TAG "bluetooth-a2dp"

#include <bluetooth/log.h>
#include <bluetooth/types/address.h>
#include <jni.h>
#include <nativehelper/JNIHelp.h>
#include <nativehelper/scoped_local_ref.h>

#include <cerrno>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <optional>
#include <shared_mutex>
#include <string>
#include <variant>
#include <vector>

#include "bt_status.h"
#include "btif/include/btif_av.h"
#include "btif/include/btif_util.h"
#include "com_android_bluetooth.h"
#include "hardware/bluetooth.h"
#include "hardware/bt_av.h"

namespace android {

static struct {
  jfieldID mNativeCallback;
} android_bluetooth_A2dpNativeInterface;

static struct {
  jmethodID onConnectionStateChanged;
  jmethodID onAudioStateChanged;
  jmethodID onCodecConfigChanged;
  jmethodID onAudioDelayReported;
  jmethodID isMandatoryCodecPreferred;
  jmethodID onEncoderBitrateChanged;
  jmethodID onSendQueueReading;
} android_bluetooth_A2dpNativeCallback;

static struct {
  jclass clazz;
  jmethodID constructor;
  jmethodID getCodecType;
  jmethodID getExtendedCodecType;
  jmethodID getCodecPriority;
  jmethodID getSampleRate;
  jmethodID getBitsPerSample;
  jmethodID getChannelMode;
  jmethodID getCodecSpecific1;
  jmethodID getCodecSpecific2;
  jmethodID getCodecSpecific3;
  jmethodID getCodecSpecific4;
} android_bluetooth_BluetoothCodecConfig;

static struct {
  jclass clazz;
  jmethodID constructor;
  jmethodID getCodecId;
} android_bluetooth_BluetoothCodecType;

static struct {
  jclass clazz;
  jmethodID constructor;
} android_bluetooth_CodecQualityLevel;

static struct {
  jclass clazz;
  jmethodID constructor;
} android_bluetooth_AudioQualityLevel;

static struct {
  jclass clazz;
  jmethodID constructor;
} android_bluetooth_AudioQualityLevelBitrateFixed;

static struct {
  jobject instance;
} android_bluetooth_AudioQualityLevelBitrateVariable;

static struct {
  jclass clazz;
  jmethodID valueOf;
} java_lang_Long;

static struct {
  jclass clazz;
  jmethodID valueOf;
} java_lang_Integer;

static struct {
  jobject instance;
} android_bluetooth_AudioQualityLevelBitrateAdaptive;

static struct {
  jclass clazz;
  jmethodID constructor;
} android_bluetooth_ReportedLdacBitrateScale;

static struct {
  jclass clazz;
  jmethodID constructor;
} android_bluetooth_SendQueueReading;

static struct {
  jclass clazz;
  jmethodID constructor;
} android_bluetooth_CodecStatusReport;

static struct {
  jclass clazz;
  jmethodID constructor;
} android_bluetooth_EncoderBitrateReadingRunning;

static struct {
  jclass clazz;
  jmethodID constructor;
} android_bluetooth_EncoderBitrateReadingEncodedInHardware;

static struct {
  jobject notActiveDevice;
  jobject unsupportedByCodec;
  jobject noPacketSent;
} android_bluetooth_EncoderBitrateReading;

static struct {
  jobject khz44_1;
  jobject khz48;
} android_bluetooth_LdacRateFamily;

static struct {
  jobject high;
  jobject mid;
  jobject low;
} android_bluetooth_LdacOffloadLevel;

static struct {
  jfieldID at44_1kHz;
  jfieldID at48kHz;
} android_bluetooth_LdacPerRateFamily;

static struct {
  jfieldID min;
  jfieldID max;
} android_bluetooth_LdacFrameRange;

static struct {
  jfieldID bytes;
} android_bluetooth_LdacFrameLength;

static struct {
  jfieldID frameLength;
  jfieldID offloadLevel;
} android_bluetooth_LdacFixedBitrate;

// A field of a Kotlin class that JNI reads, found when the methods are registered.
struct JNIJavaField {
  const char* name;
  const char* signature;
  jfieldID* id;
};

// Finds each of |fields| in the class |className|, and aborts when the class or a field is missing.
template <size_t N>
static void getJavaFieldsOrDie(JNIEnv* env, const char* className,
                               const JNIJavaField (&fields)[N]) {
  ScopedLocalRef<jclass> clazz(env, env->FindClass(className));
  if (clazz.get() == nullptr) {
    log::fatal("Native registration unable to find class '{}' aborting...", className);
  }
  for (const JNIJavaField& field : fields) {
    *field.id = env->GetFieldID(clazz.get(), field.name, field.signature);
    if (*field.id == nullptr) {
      log::fatal("In class {}: Unable to find '{}' with signature={}", className, field.name,
                 field.signature);
    }
  }
}

// A global reference, valid while A2DP is initialized, to the object in the static field fieldName
// of the class className: the instance of a Kotlin object, or a constant of an enum.
struct StaticFieldRef {
  jobject* ref;
  const char* className;
  const char* fieldName;
};

static const StaticFieldRef kStaticFieldRefs[] = {
        {&android_bluetooth_EncoderBitrateReading.notActiveDevice,
         "com/android/bluetooth/audioquality/aidl/EncoderBitrateReading$NotActiveDevice",
         "INSTANCE"},
        {&android_bluetooth_EncoderBitrateReading.unsupportedByCodec,
         "com/android/bluetooth/audioquality/aidl/EncoderBitrateReading$UnsupportedByCodec",
         "INSTANCE"},
        {&android_bluetooth_EncoderBitrateReading.noPacketSent,
         "com/android/bluetooth/audioquality/aidl/EncoderBitrateReading$NoPacketSent", "INSTANCE"},
        {&android_bluetooth_LdacRateFamily.khz44_1,
         "com/android/bluetooth/audioquality/aidl/LdacRateFamily", "KHZ_44_1"},
        {&android_bluetooth_LdacRateFamily.khz48,
         "com/android/bluetooth/audioquality/aidl/LdacRateFamily", "KHZ_48"},
        {&android_bluetooth_LdacOffloadLevel.high,
         "com/android/bluetooth/audioquality/aidl/LdacOffloadLevel", "HIGH"},
        {&android_bluetooth_LdacOffloadLevel.mid,
         "com/android/bluetooth/audioquality/aidl/LdacOffloadLevel", "MID"},
        {&android_bluetooth_LdacOffloadLevel.low,
         "com/android/bluetooth/audioquality/aidl/LdacOffloadLevel", "LOW"},
};

static std::vector<btav_a2dp_codec_info_t> supported_codecs;
static std::shared_timed_mutex interface_mutex;

static jobject mCallbacksObj = nullptr;
static std::shared_timed_mutex callbacks_mutex;

static jobject newBluetoothCodecType(JNIEnv* env, btav_a2dp_codec_index_t codec_type) {
  for (auto const& codec : supported_codecs) {
    if (codec.codec_capabilities.codec_type == codec_type) {
      return env->NewObject(android_bluetooth_BluetoothCodecType.clazz,
                            android_bluetooth_BluetoothCodecType.constructor, codec_type,
                            codec.codec_id, env->NewStringUTF(codec.name.c_str()));
    }
  }

  log::warn("unable to create BluetoothCodecStatus from codec type {}", codec_type);
  return nullptr;
}

struct AudioQualityLevelBitrateFactory {
  JNIEnv* env;

  jobject operator()(const btav_a2dp_fixed_bitrate_t& bitrate) const {
    return env->NewObject(android_bluetooth_AudioQualityLevelBitrateFixed.clazz,
                          android_bluetooth_AudioQualityLevelBitrateFixed.constructor,
                          (jint)bitrate.bits_per_second);
  }

  jobject operator()(const btav_a2dp_variable_bitrate_t& /* bitrate */) const {
    return env->NewLocalRef(android_bluetooth_AudioQualityLevelBitrateVariable.instance);
  }

  jobject operator()(const btav_a2dp_adaptive_bitrate_t& /* bitrate */) const {
    return env->NewLocalRef(android_bluetooth_AudioQualityLevelBitrateAdaptive.instance);
  }
};

// Returns a global reference to the object of the class className in its static field fieldName,
// or nullptr when the class or the field is missing.
static jobject newGlobalStaticFieldRef(JNIEnv* env, const std::string& className,
                                       const char* fieldName) {
  ScopedLocalRef<jclass> clazz(env, env->FindClass(className.c_str()));
  if (clazz.get() == nullptr) {
    return nullptr;
  }
  jfieldID field = env->GetStaticFieldID(clazz.get(), fieldName, ("L" + className + ";").c_str());
  if (field == nullptr) {
    return nullptr;
  }
  ScopedLocalRef<jobject> object(env, env->GetStaticObjectField(clazz.get(), field));
  return env->NewGlobalRef(object.get());
}

// Returns a global reference to the instance of the Kotlin object named className, or nullptr when
// the class or its INSTANCE field is missing.
static jobject newGlobalKotlinObjectRef(JNIEnv* env, const std::string& className) {
  return newGlobalStaticFieldRef(env, className, "INSTANCE");
}

static jintArray newIntArray(JNIEnv* env, const std::vector<jint>& values) {
  jintArray array = env->NewIntArray((jsize)values.size());
  env->SetIntArrayRegion(array, 0, (jsize)values.size(), values.data());
  return array;
}

static jobject newReportedLdacBitrateScaleOrNull(
        JNIEnv* env, const std::optional<btav_a2dp_ldac_bitrate_scale_t>& scale) {
  if (!scale) {
    return nullptr;
  }
  std::vector<jint> bits_per_second_at_44_1_khz;
  std::vector<jint> bits_per_second_at_48_khz;
  for (const btav_a2dp_ldac_frame_bitrate_t& value : scale->values) {
    bits_per_second_at_44_1_khz.push_back(value.bitrate.at_44_1_khz.bits_per_second);
    bits_per_second_at_48_khz.push_back(value.bitrate.at_48_khz.bits_per_second);
  }
  ScopedLocalRef<jintArray> at_44_1_khz(env, newIntArray(env, bits_per_second_at_44_1_khz));
  ScopedLocalRef<jintArray> at_48_khz(env, newIntArray(env, bits_per_second_at_48_khz));
  ScopedLocalRef<jintArray> steps(env, newIntArray(env, scale->step_frame_bytes));
  ScopedLocalRef<jobject> link_max_frame_bytes(
          env, scale->link_max_frame_bytes
                       ? env->CallStaticObjectMethod(java_lang_Integer.clazz,
                                                     java_lang_Integer.valueOf,
                                                     (jint)*scale->link_max_frame_bytes)
                       : nullptr);
  return env->NewObject(
          android_bluetooth_ReportedLdacBitrateScale.clazz,
          android_bluetooth_ReportedLdacBitrateScale.constructor,
          (jint)scale->values.front().frame_bytes, at_44_1_khz.get(), at_48_khz.get(),
          steps.get(), (jint)scale->offload_frame_bytes.high, (jint)scale->offload_frame_bytes.mid,
          (jint)scale->offload_frame_bytes.low, (jint)scale->default_adaptive_range.min_frame_bytes,
          (jint)scale->default_adaptive_range.max_frame_bytes, link_max_frame_bytes.get());
}

static jobject ldacRateFamilyObject(btav_a2dp_ldac_rate_family_t family) {
  switch (family) {
    case btav_a2dp_ldac_rate_family_t::k44_1kHz:
      return android_bluetooth_LdacRateFamily.khz44_1;
    case btav_a2dp_ldac_rate_family_t::k48kHz:
      return android_bluetooth_LdacRateFamily.khz48;
  }
}

static jobject ldacOffloadLevelObject(btav_a2dp_ldac_offload_level_t level) {
  switch (level) {
    case btav_a2dp_ldac_offload_level_t::kHigh:
      return android_bluetooth_LdacOffloadLevel.high;
    case btav_a2dp_ldac_offload_level_t::kMid:
      return android_bluetooth_LdacOffloadLevel.mid;
    case btav_a2dp_ldac_offload_level_t::kLow:
      return android_bluetooth_LdacOffloadLevel.low;
  }
}

struct EncoderBitrateReadingFactory {
  JNIEnv* env;

  jobject operator()(const btav_a2dp_ldac_encoder_reading_t& reading) const {
    ScopedLocalRef<jobject> fixed(env, AudioQualityLevelBitrateFactory{env}(reading.bitrate));
    return env->NewObject(android_bluetooth_EncoderBitrateReadingRunning.clazz,
                          android_bluetooth_EncoderBitrateReadingRunning.constructor, fixed.get(),
                          (jint)reading.sample_rate_hz, ldacRateFamilyObject(reading.rate_family));
  }

  jobject operator()(const btav_a2dp_ldac_offload_reading_t& reading) const {
    return env->NewObject(
            android_bluetooth_EncoderBitrateReadingEncodedInHardware.clazz,
            android_bluetooth_EncoderBitrateReadingEncodedInHardware.constructor,
            (jint)reading.sample_rate_hz, ldacRateFamilyObject(reading.rate_family),
            reading.offload_level ? ldacOffloadLevelObject(*reading.offload_level) : nullptr);
  }

  jobject operator()(btav_a2dp_ldac_reading_unavailable_t reason) const {
    switch (reason) {
      case btav_a2dp_ldac_reading_unavailable_t::kNotActivePeer:
        return env->NewLocalRef(android_bluetooth_EncoderBitrateReading.notActiveDevice);
      case btav_a2dp_ldac_reading_unavailable_t::kUnsupportedByCodec:
        return env->NewLocalRef(android_bluetooth_EncoderBitrateReading.unsupportedByCodec);
      case btav_a2dp_ldac_reading_unavailable_t::kNoPacketSent:
        return env->NewLocalRef(android_bluetooth_EncoderBitrateReading.noPacketSent);
    }
  }
};

static jobject newCodecQualityLevel(JNIEnv* env, const btav_a2dp_codec_quality_level_t& level) {
  ScopedLocalRef<jobject> bitrate(env,
                                  std::visit(AudioQualityLevelBitrateFactory{env}, level.bitrate));
  ScopedLocalRef<jobject> audioQualityLevel(
          env, env->NewObject(android_bluetooth_AudioQualityLevel.clazz,
                              android_bluetooth_AudioQualityLevel.constructor,
                              (jlong)level.quality_mode, bitrate.get()));
  return env->NewObject(android_bluetooth_CodecQualityLevel.clazz,
                        android_bluetooth_CodecQualityLevel.constructor, audioQualityLevel.get(),
                        (jlong)level.codec_specific_1);
}

static jobject newBluetoothCodecConfig(JNIEnv* env, const btav_a2dp_codec_config_t& config) {
  ScopedLocalRef<jobject> codec_type(env, newBluetoothCodecType(env, config.codec_type));
  return env->NewObject(android_bluetooth_BluetoothCodecConfig.clazz,
                        android_bluetooth_BluetoothCodecConfig.constructor, codec_type.get(),
                        (jint)config.codec_priority, (jint)config.sample_rate,
                        (jint)config.bits_per_sample, (jint)config.channel_mode,
                        (jlong)config.codec_specific_1, (jlong)config.codec_specific_2,
                        (jlong)config.codec_specific_3, (jlong)config.codec_specific_4);
}

template <typename Element, typename NewElementObject>
static jobjectArray newObjectArray(JNIEnv* env, jclass element_class,
                                   const std::vector<Element>& elements,
                                   NewElementObject new_element_object) {
  jobjectArray array = env->NewObjectArray((jsize)elements.size(), element_class, nullptr);
  for (size_t i = 0; i < elements.size(); i++) {
    ScopedLocalRef<jobject> element(env, new_element_object(env, elements[i]));
    env->SetObjectArrayElement(array, (jsize)i, element.get());
  }
  return array;
}

static jobject newCodecStatusReport(JNIEnv* env, const btav_a2dp_codec_status_t& status) {
  ScopedLocalRef<jobject> codec_config(env, newBluetoothCodecConfig(env, status.codec_config));
  ScopedLocalRef<jobjectArray> quality_levels(
          env, newObjectArray(env, android_bluetooth_CodecQualityLevel.clazz, status.quality.levels,
                              newCodecQualityLevel));
  ScopedLocalRef<jobject> current_quality_mode(
          env, status.quality.current_quality_mode
                       ? env->CallStaticObjectMethod(java_lang_Long.clazz, java_lang_Long.valueOf,
                                                     (jlong)*status.quality.current_quality_mode)
                       : nullptr);
  ScopedLocalRef<jobject> ldac_bitrate_scale(
          env, newReportedLdacBitrateScaleOrNull(env, status.quality.ldac_bitrate_scale));
  ScopedLocalRef<jobjectArray> local_capabilities(
          env, newObjectArray(env, android_bluetooth_BluetoothCodecConfig.clazz,
                              status.local_capabilities, newBluetoothCodecConfig));
  ScopedLocalRef<jobjectArray> selectable_capabilities(
          env, newObjectArray(env, android_bluetooth_BluetoothCodecConfig.clazz,
                              status.selectable_capabilities, newBluetoothCodecConfig));
  return env->NewObject(android_bluetooth_CodecStatusReport.clazz,
                        android_bluetooth_CodecStatusReport.constructor, codec_config.get(),
                        quality_levels.get(), current_quality_mode.get(), ldac_bitrate_scale.get(),
                        local_capabilities.get(), selectable_capabilities.get());
}

static void bta2dp_connection_state_callback(const RawAddress& bd_addr,
                                             btav_connection_state_t state,
                                             const btav_error_t& error) {
  log::info("{}: state: {}", bd_addr, dump_av_conn_state(state));

  std::shared_lock<std::shared_timed_mutex> lock(callbacks_mutex);
  CallbackEnv sCallbackEnv(__func__);
  if (!sCallbackEnv.valid() || mCallbacksObj == nullptr) {
    return;
  }

  ScopedLocalRef<jbyteArray> addr = addressToJByteArray(sCallbackEnv, bd_addr);
  sCallbackEnv->CallVoidMethod(mCallbacksObj,
                               android_bluetooth_A2dpNativeCallback.onConnectionStateChanged,
                               addr.get(), (jint)state, (jint)error.error_code);
}

static void bta2dp_audio_state_callback(const RawAddress& bd_addr, btav_audio_state_t state) {
  log::info("{}: state: {}", bd_addr, dump_av_audio_state(state));

  std::shared_lock<std::shared_timed_mutex> lock(callbacks_mutex);
  CallbackEnv sCallbackEnv(__func__);
  if (!sCallbackEnv.valid() || mCallbacksObj == nullptr) {
    return;
  }

  ScopedLocalRef<jbyteArray> addr = addressToJByteArray(sCallbackEnv, bd_addr);
  sCallbackEnv->CallVoidMethod(mCallbacksObj,
                               android_bluetooth_A2dpNativeCallback.onAudioStateChanged, addr.get(),
                               (jint)state);
}

static void bta2dp_audio_config_callback(const RawAddress& bd_addr,
                                         const btav_a2dp_codec_status_t& status) {
  log::info("{}: codec: {}, local codecs: {}, selectable codecs: {}", bd_addr,
            status.codec_config.CodecNameStr(),
            btav_a2dp_codec_config_t::PrintCodecs(status.local_capabilities),
            btav_a2dp_codec_config_t::PrintCodecs(status.selectable_capabilities));

  std::shared_lock<std::shared_timed_mutex> lock(callbacks_mutex);
  CallbackEnv sCallbackEnv(__func__);
  if (!sCallbackEnv.valid() || mCallbacksObj == nullptr) {
    return;
  }

  ScopedLocalRef<jobject> report(sCallbackEnv.get(),
                                 newCodecStatusReport(sCallbackEnv.get(), status));
  ScopedLocalRef<jbyteArray> addr = addressToJByteArray(sCallbackEnv, bd_addr);
  sCallbackEnv->CallVoidMethod(mCallbacksObj,
                               android_bluetooth_A2dpNativeCallback.onCodecConfigChanged,
                               addr.get(), report.get());
}

static bool bta2dp_mandatory_codec_preferred_callback(const RawAddress& bd_addr) {
  log::info("{}", bd_addr);

  std::shared_lock<std::shared_timed_mutex> lock(callbacks_mutex);
  CallbackEnv sCallbackEnv(__func__);
  if (!sCallbackEnv.valid() || mCallbacksObj == nullptr) {
    return false;
  }

  ScopedLocalRef<jbyteArray> addr = addressToJByteArray(sCallbackEnv, bd_addr);
  return sCallbackEnv->CallBooleanMethod(
          mCallbacksObj, android_bluetooth_A2dpNativeCallback.isMandatoryCodecPreferred,
          addr.get());
}

static void bta2dp_audio_delay_reported_callback(const RawAddress& bd_addr, int delay) {
  log::info("bd_addr={} delay={}", bd_addr, delay);

  std::shared_lock<std::shared_timed_mutex> lock(callbacks_mutex);
  CallbackEnv sCallbackEnv(__func__);
  if (!sCallbackEnv.valid() || mCallbacksObj == nullptr) {
    return;
  }

  ScopedLocalRef<jbyteArray> addr = addressToJByteArray(sCallbackEnv, bd_addr);
  sCallbackEnv->CallVoidMethod(mCallbacksObj,
                               android_bluetooth_A2dpNativeCallback.onAudioDelayReported,
                               addr.get(), (jint)delay);
}

static void bta2dp_encoder_bitrate_changed_callback(const RawAddress& bd_addr) {
  std::shared_lock<std::shared_timed_mutex> lock(callbacks_mutex);
  CallbackEnv sCallbackEnv(__func__);
  if (!sCallbackEnv.valid() || mCallbacksObj == nullptr) {
    return;
  }

  ScopedLocalRef<jbyteArray> addr = addressToJByteArray(sCallbackEnv, bd_addr);
  sCallbackEnv->CallVoidMethod(
          mCallbacksObj, android_bluetooth_A2dpNativeCallback.onEncoderBitrateChanged, addr.get());
}

static jobject newSendQueueReadingOrNull(
        JNIEnv* env, const std::optional<btav_a2dp_send_queue_reading_t>& reading) {
  if (!reading) {
    return nullptr;
  }
  return env->NewObject(android_bluetooth_SendQueueReading.clazz,
                        android_bluetooth_SendQueueReading.constructor,
                        (jint)reading->peak_packets, (jint)reading->limit_packets,
                        (jboolean)reading->dropped, (jboolean)reading->congested,
                        (jint)reading->window.count());
}

static void bta2dp_send_queue_reading_callback(
        const RawAddress& bd_addr, const std::optional<btav_a2dp_send_queue_reading_t>& reading) {
  std::shared_lock<std::shared_timed_mutex> lock(callbacks_mutex);
  CallbackEnv sCallbackEnv(__func__);
  if (!sCallbackEnv.valid() || mCallbacksObj == nullptr) {
    return;
  }

  ScopedLocalRef<jbyteArray> addr = addressToJByteArray(sCallbackEnv, bd_addr);
  ScopedLocalRef<jobject> reading_object(sCallbackEnv.get(),
                                         newSendQueueReadingOrNull(sCallbackEnv.get(), reading));
  sCallbackEnv->CallVoidMethod(mCallbacksObj,
                               android_bluetooth_A2dpNativeCallback.onSendQueueReading, addr.get(),
                               reading_object.get());
}

static btav_source_callbacks_t sBluetoothA2dpCallbacks = {
        sizeof(sBluetoothA2dpCallbacks),
        bta2dp_connection_state_callback,
        bta2dp_audio_state_callback,
        bta2dp_audio_config_callback,
        bta2dp_mandatory_codec_preferred_callback,
        bta2dp_audio_delay_reported_callback,
        bta2dp_encoder_bitrate_changed_callback,
        bta2dp_send_queue_reading_callback,
};

static std::vector<btav_a2dp_codec_config_t> prepareCodecPreferences(
        JNIEnv* env, jobject /* object */, jobjectArray codecConfigArray) {
  std::vector<btav_a2dp_codec_config_t> codec_preferences;

  int numConfigs = env->GetArrayLength(codecConfigArray);
  for (int i = 0; i < numConfigs; i++) {
    jobject jcodecConfig = env->GetObjectArrayElement(codecConfigArray, i);
    if (jcodecConfig == nullptr) {
      continue;
    }
    if (!env->IsInstanceOf(jcodecConfig, android_bluetooth_BluetoothCodecConfig.clazz)) {
      log::error("Invalid BluetoothCodecConfig instance");
      continue;
    }

    jint codecType =
            env->CallIntMethod(jcodecConfig, android_bluetooth_BluetoothCodecConfig.getCodecType);
    jint codecPriority = env->CallIntMethod(
            jcodecConfig, android_bluetooth_BluetoothCodecConfig.getCodecPriority);
    jint sampleRate =
            env->CallIntMethod(jcodecConfig, android_bluetooth_BluetoothCodecConfig.getSampleRate);
    jint bitsPerSample = env->CallIntMethod(
            jcodecConfig, android_bluetooth_BluetoothCodecConfig.getBitsPerSample);
    jint channelMode =
            env->CallIntMethod(jcodecConfig, android_bluetooth_BluetoothCodecConfig.getChannelMode);
    jlong codecSpecific1 = env->CallLongMethod(
            jcodecConfig, android_bluetooth_BluetoothCodecConfig.getCodecSpecific1);
    jlong codecSpecific2 = env->CallLongMethod(
            jcodecConfig, android_bluetooth_BluetoothCodecConfig.getCodecSpecific2);
    jlong codecSpecific3 = env->CallLongMethod(
            jcodecConfig, android_bluetooth_BluetoothCodecConfig.getCodecSpecific3);
    jlong codecSpecific4 = env->CallLongMethod(
            jcodecConfig, android_bluetooth_BluetoothCodecConfig.getCodecSpecific4);

    btav_a2dp_codec_config_t codec_config = {
            .codec_type = static_cast<btav_a2dp_codec_index_t>(codecType),
            .codec_priority = static_cast<btav_a2dp_codec_priority_t>(codecPriority),
            .sample_rate = static_cast<btav_a2dp_codec_sample_rate_t>(sampleRate),
            .bits_per_sample = static_cast<btav_a2dp_codec_bits_per_sample_t>(bitsPerSample),
            .channel_mode = static_cast<btav_a2dp_codec_channel_mode_t>(channelMode),
            .codec_specific_1 = codecSpecific1,
            .codec_specific_2 = codecSpecific2,
            .codec_specific_3 = codecSpecific3,
            .codec_specific_4 = codecSpecific4};

    codec_preferences.push_back(codec_config);
  }
  return codec_preferences;
}

static void initNative(JNIEnv* env, jobject object, jint maxConnectedAudioDevices,
                       jobjectArray codecConfigArray, jobjectArray codecOffloadingArray) {
  std::unique_lock<std::shared_timed_mutex> interface_lock(interface_mutex);
  std::unique_lock<std::shared_timed_mutex> callbacks_lock(callbacks_mutex);

  const bt_interface_t* btInf = getBluetoothInterface();
  if (btInf == nullptr) {
    log::error("Bluetooth module is not loaded");
    return;
  }

  if (mCallbacksObj != nullptr) {
    log::warn("Cleaning up A2DP callback object");
    env->DeleteGlobalRef(mCallbacksObj);
    mCallbacksObj = nullptr;
  }

  if ((mCallbacksObj = env->NewGlobalRef(env->GetObjectField(
               object, android_bluetooth_A2dpNativeInterface.mNativeCallback))) == nullptr) {
    log::fatal("Failed to allocate Global Ref for A2DP Callbacks");
  }

  android_bluetooth_BluetoothCodecConfig.clazz =
          (jclass)env->NewGlobalRef(env->FindClass("android/bluetooth/BluetoothCodecConfig"));
  if (android_bluetooth_BluetoothCodecConfig.clazz == nullptr) {
    log::error("Failed to allocate Global Ref for BluetoothCodecConfig class");
    return;
  }

  android_bluetooth_BluetoothCodecType.clazz =
          (jclass)env->NewGlobalRef(env->FindClass("android/bluetooth/BluetoothCodecType"));
  if (android_bluetooth_BluetoothCodecType.clazz == nullptr) {
    log::error("Failed to allocate Global Ref for BluetoothCodecType class");
    return;
  }

  android_bluetooth_CodecQualityLevel.clazz =
          (jclass)env->NewGlobalRef(env->FindClass("com/android/bluetooth/a2dp/CodecQualityLevel"));
  android_bluetooth_AudioQualityLevel.clazz = (jclass)env->NewGlobalRef(
          env->FindClass("com/android/bluetooth/audioquality/aidl/AudioQualityLevel"));
  android_bluetooth_AudioQualityLevelBitrateFixed.clazz = (jclass)env->NewGlobalRef(env->FindClass(
          "com/android/bluetooth/audioquality/aidl/AudioQualityLevel$Bitrate$Fixed"));
  android_bluetooth_AudioQualityLevelBitrateVariable.instance = newGlobalKotlinObjectRef(
          env, "com/android/bluetooth/audioquality/aidl/AudioQualityLevel$Bitrate$Variable");
  android_bluetooth_AudioQualityLevelBitrateAdaptive.instance = newGlobalKotlinObjectRef(
          env, "com/android/bluetooth/audioquality/aidl/AudioQualityLevel$Bitrate$Adaptive");
  java_lang_Long.clazz = (jclass)env->NewGlobalRef(env->FindClass("java/lang/Long"));
  android_bluetooth_EncoderBitrateReadingRunning.clazz = (jclass)env->NewGlobalRef(
          env->FindClass("com/android/bluetooth/audioquality/aidl/EncoderBitrateReading$Running"));
  android_bluetooth_EncoderBitrateReadingEncodedInHardware.clazz =
          (jclass)env->NewGlobalRef(env->FindClass("com/android/bluetooth/audioquality/aidl/"
                                                   "EncoderBitrateReading$EncodedInHardware"));
  java_lang_Integer.clazz = (jclass)env->NewGlobalRef(env->FindClass("java/lang/Integer"));
  android_bluetooth_ReportedLdacBitrateScale.clazz = (jclass)env->NewGlobalRef(
          env->FindClass("com/android/bluetooth/a2dp/ReportedLdacBitrateScale"));
  android_bluetooth_SendQueueReading.clazz = (jclass)env->NewGlobalRef(
          env->FindClass("com/android/bluetooth/audioquality/aidl/SendQueueReading"));
  android_bluetooth_CodecStatusReport.clazz =
          (jclass)env->NewGlobalRef(env->FindClass("com/android/bluetooth/a2dp/CodecStatusReport"));
  for (const StaticFieldRef& object : kStaticFieldRefs) {
    *object.ref = newGlobalStaticFieldRef(env, object.className, object.fieldName);
    if (*object.ref == nullptr) {
      log::error("Failed to allocate Global Ref for {} of {}", object.fieldName, object.className);
      return;
    }
  }
  if (android_bluetooth_CodecQualityLevel.clazz == nullptr ||
      android_bluetooth_AudioQualityLevel.clazz == nullptr ||
      android_bluetooth_AudioQualityLevelBitrateFixed.clazz == nullptr ||
      android_bluetooth_AudioQualityLevelBitrateVariable.instance == nullptr ||
      android_bluetooth_AudioQualityLevelBitrateAdaptive.instance == nullptr ||
      java_lang_Long.clazz == nullptr || java_lang_Integer.clazz == nullptr ||
      android_bluetooth_EncoderBitrateReadingRunning.clazz == nullptr ||
      android_bluetooth_EncoderBitrateReadingEncodedInHardware.clazz == nullptr ||
      android_bluetooth_ReportedLdacBitrateScale.clazz == nullptr ||
      android_bluetooth_SendQueueReading.clazz == nullptr ||
      android_bluetooth_CodecStatusReport.clazz == nullptr) {
    log::error("Failed to allocate Global Ref for the codec quality level classes");
    return;
  }

  std::vector<btav_a2dp_codec_config_t> codec_priorities =
          prepareCodecPreferences(env, object, codecConfigArray);

  std::vector<btav_a2dp_codec_config_t> codec_offloading =
          prepareCodecPreferences(env, object, codecOffloadingArray);

  BtStatus status = btif_av_source_init(&sBluetoothA2dpCallbacks, maxConnectedAudioDevices,
                                        codec_priorities, codec_offloading, &supported_codecs);
  if (!status) {
    log::error("Failed to initialize Bluetooth A2DP, status: {}", status);
    return;
  }
}

static void cleanupNative(JNIEnv* env, jobject /* object */) {
  std::unique_lock<std::shared_timed_mutex> interface_lock(interface_mutex);
  std::unique_lock<std::shared_timed_mutex> callbacks_lock(callbacks_mutex);

  const bt_interface_t* btInf = getBluetoothInterface();
  if (btInf == nullptr) {
    log::error("Bluetooth module is not loaded");
    return;
  }

  btif_av_source_cleanup();

  env->DeleteGlobalRef(android_bluetooth_BluetoothCodecConfig.clazz);
  android_bluetooth_BluetoothCodecConfig.clazz = nullptr;

  env->DeleteGlobalRef(android_bluetooth_CodecQualityLevel.clazz);
  android_bluetooth_CodecQualityLevel.clazz = nullptr;
  env->DeleteGlobalRef(android_bluetooth_AudioQualityLevel.clazz);
  android_bluetooth_AudioQualityLevel.clazz = nullptr;
  env->DeleteGlobalRef(android_bluetooth_AudioQualityLevelBitrateFixed.clazz);
  android_bluetooth_AudioQualityLevelBitrateFixed.clazz = nullptr;
  env->DeleteGlobalRef(android_bluetooth_AudioQualityLevelBitrateVariable.instance);
  android_bluetooth_AudioQualityLevelBitrateVariable.instance = nullptr;
  env->DeleteGlobalRef(android_bluetooth_AudioQualityLevelBitrateAdaptive.instance);
  android_bluetooth_AudioQualityLevelBitrateAdaptive.instance = nullptr;
  env->DeleteGlobalRef(java_lang_Long.clazz);
  java_lang_Long.clazz = nullptr;
  env->DeleteGlobalRef(android_bluetooth_EncoderBitrateReadingRunning.clazz);
  android_bluetooth_EncoderBitrateReadingRunning.clazz = nullptr;
  env->DeleteGlobalRef(android_bluetooth_EncoderBitrateReadingEncodedInHardware.clazz);
  android_bluetooth_EncoderBitrateReadingEncodedInHardware.clazz = nullptr;
  env->DeleteGlobalRef(java_lang_Integer.clazz);
  java_lang_Integer.clazz = nullptr;
  env->DeleteGlobalRef(android_bluetooth_ReportedLdacBitrateScale.clazz);
  android_bluetooth_ReportedLdacBitrateScale.clazz = nullptr;
  env->DeleteGlobalRef(android_bluetooth_SendQueueReading.clazz);
  android_bluetooth_SendQueueReading.clazz = nullptr;
  env->DeleteGlobalRef(android_bluetooth_CodecStatusReport.clazz);
  android_bluetooth_CodecStatusReport.clazz = nullptr;
  for (const StaticFieldRef& object : kStaticFieldRefs) {
    env->DeleteGlobalRef(*object.ref);
    *object.ref = nullptr;
  }

  if (mCallbacksObj != nullptr) {
    env->DeleteGlobalRef(mCallbacksObj);
    mCallbacksObj = nullptr;
  }
}

static jobjectArray getSupportedCodecTypesNative(JNIEnv* env) {
  jobjectArray result = env->NewObjectArray(supported_codecs.size(),
                                            android_bluetooth_BluetoothCodecType.clazz, nullptr);

  if (result == nullptr) {
    log::error("Failed to allocate result array of BluetoothCodecType");
    return nullptr;
  }

  for (size_t index = 0; index < supported_codecs.size(); index++) {
    uint64_t codec_id = static_cast<uint64_t>(supported_codecs[index].codec_id);
    jobject codec_type = env->NewObject(android_bluetooth_BluetoothCodecType.clazz,
                                        android_bluetooth_BluetoothCodecType.constructor,
                                        (jint)supported_codecs[index].codec_capabilities.codec_type,
                                        (jlong)codec_id,
                                        env->NewStringUTF(supported_codecs[index].name.c_str()));
    env->SetObjectArrayElement(result, index, codec_type);
  }

  return result;
}

static jboolean connectA2dpNative(JNIEnv* env, jobject /* object */, jbyteArray address) {
  std::shared_lock<std::shared_timed_mutex> lock(interface_mutex);
  RawAddress bd_addr = addressFromJByteArray(env, address);

  log::info("{}", bd_addr);

  BtStatus status = btif_av_source_connect(bd_addr);
  if (!status) {
    log::error("Failed A2DP connection, status: {}", status);
  }
  return status ? JNI_TRUE : JNI_FALSE;
}

static jboolean disconnectA2dpNative(JNIEnv* env, jobject /* object */, jbyteArray address) {
  std::shared_lock<std::shared_timed_mutex> lock(interface_mutex);
  RawAddress bd_addr = addressFromJByteArray(env, address);

  log::info("{}", bd_addr);
  BtStatus status = btif_av_source_disconnect(bd_addr);
  if (!status) {
    log::error("Failed A2DP disconnection, status: {}", status);
  }
  return status ? JNI_TRUE : JNI_FALSE;
}

static jboolean setSilenceDeviceNative(JNIEnv* env, jobject /* object */, jbyteArray address,
                                       jboolean silence) {
  std::shared_lock<std::shared_timed_mutex> lock(interface_mutex);
  RawAddress bd_addr = addressFromJByteArray(env, address);

  log::info("{} silence={}", bd_addr, silence);

  BtStatus status = btif_av_source_set_silence_device(bd_addr, silence);
  if (!status) {
    log::error("Failed A2DP set_silence_device, status: {}", status);
  }
  return status ? JNI_TRUE : JNI_FALSE;
}

static jboolean setActiveDeviceNative(JNIEnv* env, jobject /* object */, jbyteArray address) {
  std::shared_lock<std::shared_timed_mutex> lock(interface_mutex);
  RawAddress bd_addr = addressFromJByteArray(env, address);

  log::info("{}", bd_addr);

  BtStatus status = btif_av_source_set_active_device(bd_addr);
  if (!status) {
    log::error("Failed A2DP set_active_device, status: {}", status);
  }
  return status ? JNI_TRUE : JNI_FALSE;
}

static jboolean setCodecConfigPreferenceNative(JNIEnv* env, jobject object, jbyteArray address,
                                               jobjectArray codecConfigArray) {
  std::shared_lock<std::shared_timed_mutex> lock(interface_mutex);
  RawAddress bd_addr = addressFromJByteArray(env, address);
  std::vector<btav_a2dp_codec_config_t> codec_preferences =
          prepareCodecPreferences(env, object, codecConfigArray);

  log::info("{}: {}", bd_addr, btav_a2dp_codec_config_t::PrintCodecs(codec_preferences));

  BtStatus status = btif_av_source_set_codec_config_preference(bd_addr, codec_preferences);
  if (!status) {
    log::error("Failed codec configuration, status: {}", status);
  }
  return status ? JNI_TRUE : JNI_FALSE;
}

static void setCodecOffloadingPreferenceNative(JNIEnv* env, jobject object,
                                               jobjectArray codecOffloadingArray) {
  std::shared_lock<std::shared_timed_mutex> lock(interface_mutex);
  std::vector<btav_a2dp_codec_config_t> codec_offloading =
          prepareCodecPreferences(env, object, codecOffloadingArray);

  log::info("{}", btav_a2dp_codec_config_t::PrintCodecs(codec_offloading));

  btif_av_source_set_offloading_preference(std::move(codec_offloading));
}

// Gets the LDAC hardware offload level of the LdacOffloadLevel constant |level|, or nothing when
// |level| is none of the constants ldacOffloadLevelObject maps.
static std::optional<btav_a2dp_ldac_offload_level_t> ldacOffloadLevelOf(JNIEnv* env,
                                                                        jobject level) {
  for (btav_a2dp_ldac_offload_level_t offload_level :
       {btav_a2dp_ldac_offload_level_t::kHigh, btav_a2dp_ldac_offload_level_t::kMid,
        btav_a2dp_ldac_offload_level_t::kLow}) {
    if (env->IsSameObject(level, ldacOffloadLevelObject(offload_level))) {
      return offload_level;
    }
  }
  return std::nullopt;
}

// Reads the value for each rate family from the LdacPerRateFamily |values|, through |read_value|.
template <typename T, typename ReadValue>
static btav_a2dp_ldac_per_rate_family_t<T> ldacPerRateFamilyFrom(JNIEnv* env, jobject values,
                                                                 ReadValue read_value) {
  ScopedLocalRef<jobject> at_44_1_khz(
          env, env->GetObjectField(values, android_bluetooth_LdacPerRateFamily.at44_1kHz));
  ScopedLocalRef<jobject> at_48_khz(
          env, env->GetObjectField(values, android_bluetooth_LdacPerRateFamily.at48kHz));
  return {.at_44_1_khz = read_value(env, at_44_1_khz.get()),
          .at_48_khz = read_value(env, at_48_khz.get())};
}

static btav_a2dp_ldac_frame_range_t ldacFrameRangeFrom(JNIEnv* env, jobject range) {
  return {.min_frame_bytes = env->GetIntField(range, android_bluetooth_LdacFrameRange.min),
          .max_frame_bytes = env->GetIntField(range, android_bluetooth_LdacFrameRange.max)};
}

static int ldacFrameBytesFrom(JNIEnv* env, jobject frame_length) {
  return env->GetIntField(frame_length, android_bluetooth_LdacFrameLength.bytes);
}

static jboolean setLdacAdaptiveBitrateNative(JNIEnv* env, jobject /* object */, jbyteArray address,
                                             jobject frameRange) {
  std::shared_lock<std::shared_timed_mutex> lock(interface_mutex);
  btav_a2dp_ldac_adaptive_bitrate_t adaptive = {
          .frame_range = ldacPerRateFamilyFrom<btav_a2dp_ldac_frame_range_t>(env, frameRange,
                                                                             ldacFrameRangeFrom)};
  return btif_av_source_set_ldac_bitrate(addressFromJByteArray(env, address), adaptive) ? JNI_TRUE
                                                                                        : JNI_FALSE;
}

static jboolean setLdacFixedBitrateNative(JNIEnv* env, jobject /* object */, jbyteArray address,
                                          jobject bitrate) {
  std::shared_lock<std::shared_timed_mutex> lock(interface_mutex);
  ScopedLocalRef<jobject> offload_level_object(
          env, env->GetObjectField(bitrate, android_bluetooth_LdacFixedBitrate.offloadLevel));
  std::optional<btav_a2dp_ldac_offload_level_t> offload_level =
          ldacOffloadLevelOf(env, offload_level_object.get());
  if (!offload_level) {
    log::error("did not find an LDAC hardware offload level for the level the app sent");
    return JNI_FALSE;
  }
  ScopedLocalRef<jobject> frame_length(
          env, env->GetObjectField(bitrate, android_bluetooth_LdacFixedBitrate.frameLength));
  btav_a2dp_ldac_fixed_bitrate_t fixed = {
          .frame_bytes = ldacPerRateFamilyFrom<int>(env, frame_length.get(), ldacFrameBytesFrom),
          .offload_level = *offload_level};
  return btif_av_source_set_ldac_bitrate(addressFromJByteArray(env, address), fixed) ? JNI_TRUE
                                                                                     : JNI_FALSE;
}

static jobject getLdacEncoderBitrateNative(JNIEnv* env, jobject /* object */,
                                           jbyteArray address) {
  std::shared_lock<std::shared_timed_mutex> lock(interface_mutex);
  return std::visit(EncoderBitrateReadingFactory{env},
                    btif_av_source_get_ldac_encoder_bitrate(addressFromJByteArray(env, address)));
}

static jobject getLdacOffloadBitrateNative(JNIEnv* env, jobject /* object */,
                                           jbyteArray address) {
  std::shared_lock<std::shared_timed_mutex> lock(interface_mutex);
  return std::visit(EncoderBitrateReadingFactory{env},
                    btif_av_source_get_ldac_offload_bitrate(addressFromJByteArray(env, address)));
}

static jobject getStoredCodecStatusReportNative(JNIEnv* env, jobject /* object */,
                                                jbyteArray address) {
  std::shared_lock<std::shared_timed_mutex> lock(interface_mutex);
  std::optional<btav_a2dp_codec_status_t> status =
          btif_av_source_get_stored_codec_status(addressFromJByteArray(env, address));
  return status ? newCodecStatusReport(env, *status) : nullptr;
}

static void setSendQueueCountingNative(JNIEnv* /* env */, jclass /* clazz */, jboolean counting) {
  btif_av_source_set_send_queue_counting(counting == JNI_TRUE);
}

int register_com_android_bluetooth_a2dp(JNIEnv* env) {
  const JNINativeMethod methods[] = {
          {"initNative",
           "(I[Landroid/bluetooth/BluetoothCodecConfig;"
           "[Landroid/bluetooth/BluetoothCodecConfig;)V",
           (void*)initNative},
          {"cleanupNative", "()V", (void*)cleanupNative},
          {"getSupportedCodecTypesNative", "()[Landroid/bluetooth/BluetoothCodecType;",
           (void*)getSupportedCodecTypesNative},
          {"connectA2dpNative", "([B)Z", (void*)connectA2dpNative},
          {"disconnectA2dpNative", "([B)Z", (void*)disconnectA2dpNative},
          {"setSilenceDeviceNative", "([BZ)Z", (void*)setSilenceDeviceNative},
          {"setActiveDeviceNative", "([B)Z", (void*)setActiveDeviceNative},
          {"setCodecConfigPreferenceNative", "([B[Landroid/bluetooth/BluetoothCodecConfig;)Z",
           (void*)setCodecConfigPreferenceNative},
          {"setCodecOffloadingPreferenceNative", "([Landroid/bluetooth/BluetoothCodecConfig;)V",
           (void*)setCodecOffloadingPreferenceNative},
          {"setLdacAdaptiveBitrateNative",
           "([BLcom/android/bluetooth/audioquality/aidl/LdacPerRateFamily;)Z",
           (void*)setLdacAdaptiveBitrateNative},
          {"setLdacFixedBitrateNative", "([BLcom/android/bluetooth/a2dp/LdacFixedBitrate;)Z",
           (void*)setLdacFixedBitrateNative},
          {"getLdacEncoderBitrateNative",
           "([B)Lcom/android/bluetooth/audioquality/aidl/EncoderBitrateReading;",
           (void*)getLdacEncoderBitrateNative},
          {"getLdacOffloadBitrateNative",
           "([B)Lcom/android/bluetooth/audioquality/aidl/EncoderBitrateReading;",
           (void*)getLdacOffloadBitrateNative},
          {"getStoredCodecStatusReportNative", "([B)Lcom/android/bluetooth/a2dp/CodecStatusReport;",
           (void*)getStoredCodecStatusReportNative},
          {"setSendQueueCounting", "(Z)V", (void*)setSendQueueCountingNative},
  };
  const int result =
          REGISTER_NATIVE_METHODS(env, "com/android/bluetooth/a2dp/A2dpNativeInterface", methods);
  if (result != 0) {
    return result;
  }

  const JNIJavaMethod javaMethods[] = {
          {"onConnectionStateChanged", "([BII)V",
           &android_bluetooth_A2dpNativeCallback.onConnectionStateChanged},
          {"onAudioStateChanged", "([BI)V",
           &android_bluetooth_A2dpNativeCallback.onAudioStateChanged},
          {"onCodecConfigChanged", "([BLcom/android/bluetooth/a2dp/CodecStatusReport;)V",
           &android_bluetooth_A2dpNativeCallback.onCodecConfigChanged},
          {"onAudioDelayReported", "([BI)V",
           &android_bluetooth_A2dpNativeCallback.onAudioDelayReported},
          {"isMandatoryCodecPreferred", "([B)Z",
           &android_bluetooth_A2dpNativeCallback.isMandatoryCodecPreferred},
          {"onEncoderBitrateChanged", "([B)V",
           &android_bluetooth_A2dpNativeCallback.onEncoderBitrateChanged},
          {"onSendQueueReading", "([BLcom/android/bluetooth/audioquality/aidl/SendQueueReading;)V",
           &android_bluetooth_A2dpNativeCallback.onSendQueueReading},
  };
  GET_JAVA_METHODS(env, "com/android/bluetooth/a2dp/A2dpNativeCallback", javaMethods);

  jclass jniA2dpNativeInterfaceClass =
          env->FindClass("com/android/bluetooth/a2dp/A2dpNativeInterface");
  android_bluetooth_A2dpNativeInterface.mNativeCallback =
          env->GetFieldID(jniA2dpNativeInterfaceClass, "nativeCallback",
                          "Lcom/android/bluetooth/profile/NativeCallback;");
  env->DeleteLocalRef(jniA2dpNativeInterfaceClass);

  const JNIJavaMethod codecConfigCallbacksMethods[] = {
          {"<init>", "(Landroid/bluetooth/BluetoothCodecType;IIIIJJJJ)V",
           &android_bluetooth_BluetoothCodecConfig.constructor},
          {"getCodecType", "()I", &android_bluetooth_BluetoothCodecConfig.getCodecType},
          {"getExtendedCodecType", "()Landroid/bluetooth/BluetoothCodecType;",
           &android_bluetooth_BluetoothCodecConfig.getExtendedCodecType},
          {"getCodecPriority", "()I", &android_bluetooth_BluetoothCodecConfig.getCodecPriority},
          {"getSampleRate", "()I", &android_bluetooth_BluetoothCodecConfig.getSampleRate},
          {"getBitsPerSample", "()I", &android_bluetooth_BluetoothCodecConfig.getBitsPerSample},
          {"getChannelMode", "()I", &android_bluetooth_BluetoothCodecConfig.getChannelMode},
          {"getCodecSpecific1", "()J", &android_bluetooth_BluetoothCodecConfig.getCodecSpecific1},
          {"getCodecSpecific2", "()J", &android_bluetooth_BluetoothCodecConfig.getCodecSpecific2},
          {"getCodecSpecific3", "()J", &android_bluetooth_BluetoothCodecConfig.getCodecSpecific3},
          {"getCodecSpecific4", "()J", &android_bluetooth_BluetoothCodecConfig.getCodecSpecific4},
  };
  GET_JAVA_METHODS(env, "android/bluetooth/BluetoothCodecConfig", codecConfigCallbacksMethods);

  const JNIJavaMethod bluetoothCodecTypeMethods[] = {
          {"<init>", "(IJLjava/lang/String;)V", &android_bluetooth_BluetoothCodecType.constructor},
          {"getCodecId", "()J", &android_bluetooth_BluetoothCodecType.getCodecId},
  };
  GET_JAVA_METHODS(env, "android/bluetooth/BluetoothCodecType", bluetoothCodecTypeMethods);

  const JNIJavaMethod codecQualityLevelMethods[] = {
          {"<init>", "(Lcom/android/bluetooth/audioquality/aidl/AudioQualityLevel;J)V",
           &android_bluetooth_CodecQualityLevel.constructor},
  };
  GET_JAVA_METHODS(env, "com/android/bluetooth/a2dp/CodecQualityLevel", codecQualityLevelMethods);

  const JNIJavaMethod audioQualityLevelMethods[] = {
          {"<init>", "(JLcom/android/bluetooth/audioquality/aidl/AudioQualityLevel$Bitrate;)V",
           &android_bluetooth_AudioQualityLevel.constructor},
  };
  GET_JAVA_METHODS(env, "com/android/bluetooth/audioquality/aidl/AudioQualityLevel",
                   audioQualityLevelMethods);

  const JNIJavaMethod fixedBitrateMethods[] = {
          {"<init>", "(I)V", &android_bluetooth_AudioQualityLevelBitrateFixed.constructor},
  };
  GET_JAVA_METHODS(env, "com/android/bluetooth/audioquality/aidl/AudioQualityLevel$Bitrate$Fixed",
                   fixedBitrateMethods);

  const JNIJavaMethod runningReadingMethods[] = {
          {"<init>",
           "(Lcom/android/bluetooth/audioquality/aidl/AudioQualityLevel$Bitrate$Fixed;I"
           "Lcom/android/bluetooth/audioquality/aidl/LdacRateFamily;)V",
           &android_bluetooth_EncoderBitrateReadingRunning.constructor},
  };
  GET_JAVA_METHODS(env, "com/android/bluetooth/audioquality/aidl/EncoderBitrateReading$Running",
                   runningReadingMethods);

  const JNIJavaMethod encodedInHardwareReadingMethods[] = {
          {"<init>",
           "(ILcom/android/bluetooth/audioquality/aidl/LdacRateFamily;"
           "Lcom/android/bluetooth/audioquality/aidl/LdacOffloadLevel;)V",
           &android_bluetooth_EncoderBitrateReadingEncodedInHardware.constructor},
  };
  GET_JAVA_METHODS(env,
                   "com/android/bluetooth/audioquality/aidl/"
                   "EncoderBitrateReading$EncodedInHardware",
                   encodedInHardwareReadingMethods);

  const JNIJavaMethod reportedLdacBitrateScaleMethods[] = {
          {"<init>", "(I[I[I[IIIIIILjava/lang/Integer;)V",
           &android_bluetooth_ReportedLdacBitrateScale.constructor},
  };
  GET_JAVA_METHODS(env, "com/android/bluetooth/a2dp/ReportedLdacBitrateScale",
                   reportedLdacBitrateScaleMethods);

  const JNIJavaMethod codecStatusReportMethods[] = {
          {"<init>",
           "(Landroid/bluetooth/BluetoothCodecConfig;"
           "[Lcom/android/bluetooth/a2dp/CodecQualityLevel;"
           "Ljava/lang/Long;"
           "Lcom/android/bluetooth/a2dp/ReportedLdacBitrateScale;"
           "[Landroid/bluetooth/BluetoothCodecConfig;"
           "[Landroid/bluetooth/BluetoothCodecConfig;)V",
           &android_bluetooth_CodecStatusReport.constructor},
  };
  GET_JAVA_METHODS(env, "com/android/bluetooth/a2dp/CodecStatusReport", codecStatusReportMethods);

  const JNIJavaMethod sendQueueReadingMethods[] = {
          {"<init>", "(IIZZI)V", &android_bluetooth_SendQueueReading.constructor},
  };
  GET_JAVA_METHODS(env, "com/android/bluetooth/audioquality/aidl/SendQueueReading",
                   sendQueueReadingMethods);

  const JNIJavaField perRateFamilyFields[] = {
          {"at44_1kHz", "Ljava/lang/Object;", &android_bluetooth_LdacPerRateFamily.at44_1kHz},
          {"at48kHz", "Ljava/lang/Object;", &android_bluetooth_LdacPerRateFamily.at48kHz},
  };
  getJavaFieldsOrDie(env, "com/android/bluetooth/audioquality/aidl/LdacPerRateFamily",
                     perRateFamilyFields);

  const JNIJavaField frameRangeFields[] = {
          {"min", "I", &android_bluetooth_LdacFrameRange.min},
          {"max", "I", &android_bluetooth_LdacFrameRange.max},
  };
  getJavaFieldsOrDie(env, "com/android/bluetooth/audioquality/aidl/LdacFrameRange",
                     frameRangeFields);

  const JNIJavaField frameLengthFields[] = {
          {"bytes", "I", &android_bluetooth_LdacFrameLength.bytes},
  };
  getJavaFieldsOrDie(env, "com/android/bluetooth/audioquality/aidl/LdacFrameLength",
                     frameLengthFields);

  const JNIJavaField fixedBitrateFields[] = {
          {"frameLength", "Lcom/android/bluetooth/audioquality/aidl/LdacPerRateFamily;",
           &android_bluetooth_LdacFixedBitrate.frameLength},
          {"offloadLevel", "Lcom/android/bluetooth/audioquality/aidl/LdacOffloadLevel;",
           &android_bluetooth_LdacFixedBitrate.offloadLevel},
  };
  getJavaFieldsOrDie(env, "com/android/bluetooth/a2dp/LdacFixedBitrate", fixedBitrateFields);

  const JNIJavaMethod longMethods[] = {
          {"valueOf", "(J)Ljava/lang/Long;", &java_lang_Long.valueOf, true},
  };
  GET_JAVA_METHODS(env, "java/lang/Long", longMethods);

  const JNIJavaMethod integerMethods[] = {
          {"valueOf", "(I)Ljava/lang/Integer;", &java_lang_Integer.valueOf, true},
  };
  GET_JAVA_METHODS(env, "java/lang/Integer", integerMethods);

  return 0;
}
}  // namespace android
