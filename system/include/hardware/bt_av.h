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

#ifndef ANDROID_INCLUDE_BT_AV_H
#define ANDROID_INCLUDE_BT_AV_H

#include <bluetooth/log.h>
#include <bluetooth/types/address.h>
#include <hardware/bluetooth.h>

#include <chrono>
#include <cstddef>
#include <optional>
#include <sstream>
#include <string>
#include <variant>
#include <vector>

#include "include/btif_status.h"
#include "stack/include/a2dp_constants.h"

__BEGIN_DECLS

// Must be kept in sync with BluetoothProfile.java
typedef enum {
  BTAV_CONNECTION_STATE_DISCONNECTED = 0,
  BTAV_CONNECTION_STATE_CONNECTING,
  BTAV_CONNECTION_STATE_CONNECTED,
  BTAV_CONNECTION_STATE_DISCONNECTING
} btav_connection_state_t;

/* Bluetooth AV datapath states */
typedef enum {
  BTAV_AUDIO_STATE_REMOTE_SUSPEND = 0,
  BTAV_AUDIO_STATE_STOPPED,
  BTAV_AUDIO_STATE_STARTED,
} btav_audio_state_t;

/*
 * Enum values for each A2DP supported codec.
 * There should be a separate entry for each A2DP codec that is supported
 * for encoding (SRC), and for decoding purpose (SINK).
 */
typedef enum {
  BTAV_A2DP_CODEC_INDEX_SOURCE_MIN = 0,

  // Add an entry for each source codec here.
  // NOTE: The values should be same as those listed in the following file:
  //   BluetoothCodecConfig.java
  BTAV_A2DP_CODEC_INDEX_SOURCE_SBC = 0,
  BTAV_A2DP_CODEC_INDEX_SOURCE_AAC,
  BTAV_A2DP_CODEC_INDEX_SOURCE_APTX,
  BTAV_A2DP_CODEC_INDEX_SOURCE_APTX_HD,
  BTAV_A2DP_CODEC_INDEX_SOURCE_LDAC,
  BTAV_A2DP_CODEC_INDEX_SOURCE_LC3,
  BTAV_A2DP_CODEC_INDEX_SOURCE_OPUS,
  BTAV_A2DP_CODEC_INDEX_SOURCE_LHDCV5,

  BTAV_A2DP_CODEC_INDEX_SOURCE_MAX,

  // Range of codec indexes reserved for Offload codec extensibility.
  // Indexes in this range will be allocated for offloaded codecs
  // that the stack does not recognize.
  BTAV_A2DP_CODEC_INDEX_SOURCE_EXT_MIN = BTAV_A2DP_CODEC_INDEX_SOURCE_MAX,
  BTAV_A2DP_CODEC_INDEX_SOURCE_EXT_MAX = BTAV_A2DP_CODEC_INDEX_SOURCE_EXT_MIN + 4,

  BTAV_A2DP_CODEC_INDEX_SINK_MIN = BTAV_A2DP_CODEC_INDEX_SOURCE_EXT_MAX,

  // Add an entry for each sink codec here
  BTAV_A2DP_CODEC_INDEX_SINK_SBC = BTAV_A2DP_CODEC_INDEX_SINK_MIN,
  BTAV_A2DP_CODEC_INDEX_SINK_AAC,
  BTAV_A2DP_CODEC_INDEX_SINK_OPUS,

  BTAV_A2DP_CODEC_INDEX_SINK_MAX,

  // Range of codec indexes reserved for Offload codec extensibility.
  // Indexes in this range will be allocated for offloaded codecs
  // that the stack does not recognize.
  BTAV_A2DP_CODEC_INDEX_SINK_EXT_MIN = BTAV_A2DP_CODEC_INDEX_SINK_MAX,
  BTAV_A2DP_CODEC_INDEX_SINK_EXT_MAX = BTAV_A2DP_CODEC_INDEX_SINK_EXT_MIN + 4,

  BTAV_A2DP_CODEC_INDEX_MIN = BTAV_A2DP_CODEC_INDEX_SOURCE_MIN,
  BTAV_A2DP_CODEC_INDEX_MAX = BTAV_A2DP_CODEC_INDEX_SINK_EXT_MAX
} btav_a2dp_codec_index_t;

typedef enum {
  // Disable the codec.
  // NOTE: This value can be used only during initialization when
  // function btif_av_source_init() is called.
  BTAV_A2DP_CODEC_PRIORITY_DISABLED = -1,

  // Reset the codec priority to its default value.
  BTAV_A2DP_CODEC_PRIORITY_DEFAULT = 0,

  // Highest codec priority.
  BTAV_A2DP_CODEC_PRIORITY_HIGHEST = 1000 * 1000
} btav_a2dp_codec_priority_t;

typedef enum {
  BTAV_A2DP_CODEC_SAMPLE_RATE_NONE = 0x0,
  BTAV_A2DP_CODEC_SAMPLE_RATE_44100 = 0x1 << 0,
  BTAV_A2DP_CODEC_SAMPLE_RATE_48000 = 0x1 << 1,
  BTAV_A2DP_CODEC_SAMPLE_RATE_88200 = 0x1 << 2,
  BTAV_A2DP_CODEC_SAMPLE_RATE_96000 = 0x1 << 3,
  BTAV_A2DP_CODEC_SAMPLE_RATE_176400 = 0x1 << 4,
  BTAV_A2DP_CODEC_SAMPLE_RATE_192000 = 0x1 << 5,
  BTAV_A2DP_CODEC_SAMPLE_RATE_16000 = 0x1 << 6,
  BTAV_A2DP_CODEC_SAMPLE_RATE_24000 = 0x1 << 7
} btav_a2dp_codec_sample_rate_t;

typedef enum {
  BTAV_A2DP_CODEC_FRAME_SIZE_NONE = 0x0,
  BTAV_A2DP_CODEC_FRAME_SIZE_20MS = 0x1 << 0,
  BTAV_A2DP_CODEC_FRAME_SIZE_15MS = 0x1 << 1,
  BTAV_A2DP_CODEC_FRAME_SIZE_10MS = 0x1 << 2,
  BTAV_A2DP_CODEC_FRAME_SIZE_75MS = 0x1 << 3,
} btav_a2dp_codec_frame_size_t;

typedef enum {
  BTAV_A2DP_CODEC_BITS_PER_SAMPLE_NONE = 0x0,
  BTAV_A2DP_CODEC_BITS_PER_SAMPLE_16 = 0x1 << 0,
  BTAV_A2DP_CODEC_BITS_PER_SAMPLE_24 = 0x1 << 1,
  BTAV_A2DP_CODEC_BITS_PER_SAMPLE_32 = 0x1 << 2
} btav_a2dp_codec_bits_per_sample_t;

typedef enum {
  BTAV_A2DP_CODEC_CHANNEL_MODE_NONE = 0x0,
  BTAV_A2DP_CODEC_CHANNEL_MODE_MONO = 0x1 << 0,
  BTAV_A2DP_CODEC_CHANNEL_MODE_STEREO = 0x1 << 1
} btav_a2dp_codec_channel_mode_t;

typedef enum {
  BTAV_A2DP_CODEC_AUDIO_CONTEXT_UNSPECIFIED = 0x0,
  BTAV_A2DP_CODEC_AUDIO_CONTEXT_CONVERSATIONAL = 0x1 << 1,
  BTAV_A2DP_CODEC_AUDIO_CONTEXT_MEDIA = 0x1 << 2,
  BTAV_A2DP_CODEC_AUDIO_CONTEXT_GAME = 0x1 << 3,
  BTAV_A2DP_CODEC_AUDIO_CONTEXT_INSTRUCTIONAL = 0x1 << 4,
  BTAV_A2DP_CODEC_AUDIO_CONTEXT_VOICE_ASSISTANTS = 0x1 << 5,
  BTAV_A2DP_CODEC_AUDIO_CONTEXT_LIVE_AUDIO = 0x1 << 6,
  BTAV_A2DP_CODEC_AUDIO_CONTEXT_SOUND_EFFECTS = 0x1 << 7,
  BTAV_A2DP_CODEC_AUDIO_CONTEXT_NOTIFICATIONS = 0x1 << 8,
  BTAV_A2DP_CODEC_AUDIO_CONTEXT_RINGTONE_ALERTS = 0x1 << 9,
  BTAV_A2DP_CODEC_AUDIO_CONTEXT_ALERTS = 0x1 << 10,
  BTAV_A2DP_CODEC_AUDIO_CONTEXT_EMERGENCY_ALARM = 0x1 << 11,
} btav_a2dp_codec_audio_context_t;

typedef enum {
  BTAV_A2DP_SCMST_DISABLED = 0x00,
  BTAV_A2DP_SCMST_ENABLED = 0x01
} btav_a2dp_scmst_enable_status_t;

/*
 * Structure for representing codec capability or configuration.
 * It is used for configuring A2DP codec preference, and for reporting back
 * current configuration or codec capability.
 * For codec capability, fields "sample_rate", "bits_per_sample" and
 * "channel_mode" can contain bit-masks with all supported features.
 */
struct btav_a2dp_codec_config_t {
  btav_a2dp_codec_index_t codec_type;
  btav_a2dp_codec_priority_t codec_priority;  // Codec selection priority
                                              // relative to other codecs: larger value
                                              // means higher priority. If 0, reset to
                                              // default.
  btav_a2dp_codec_sample_rate_t sample_rate;
  btav_a2dp_codec_bits_per_sample_t bits_per_sample;
  btav_a2dp_codec_channel_mode_t channel_mode;
  int64_t codec_specific_1;  // Codec-specific value 1
  int64_t codec_specific_2;  // Codec-specific value 2
  int64_t codec_specific_3;  // Codec-specific value 3
  int64_t codec_specific_4;  // Codec-specific value 4
  btav_a2dp_codec_audio_context_t audio_context;

  bool operator==(const btav_a2dp_codec_config_t& codec_config) const {
    return codec_type == codec_config.codec_type && codec_priority == codec_config.codec_priority &&
           sample_rate == codec_config.sample_rate &&
           bits_per_sample == codec_config.bits_per_sample &&
           channel_mode == codec_config.channel_mode &&
           codec_specific_1 == codec_config.codec_specific_1 &&
           codec_specific_2 == codec_config.codec_specific_2 &&
           codec_specific_3 == codec_config.codec_specific_3 &&
           codec_specific_4 == codec_config.codec_specific_4;
  }

  std::string CodecNameStr() const {
    switch (codec_type) {
      case BTAV_A2DP_CODEC_INDEX_SOURCE_SBC:
        return "SBC";
      case BTAV_A2DP_CODEC_INDEX_SOURCE_AAC:
        return "AAC";
      case BTAV_A2DP_CODEC_INDEX_SOURCE_APTX:
        return "aptX";
      case BTAV_A2DP_CODEC_INDEX_SOURCE_APTX_HD:
        return "aptX HD";
      case BTAV_A2DP_CODEC_INDEX_SOURCE_LDAC:
        return "LDAC";
      case BTAV_A2DP_CODEC_INDEX_SOURCE_LHDCV5:
        return "LHDC";
      case BTAV_A2DP_CODEC_INDEX_SINK_SBC:
        return "SBC (Sink)";
      case BTAV_A2DP_CODEC_INDEX_SINK_AAC:
        return "AAC (Sink)";
      case BTAV_A2DP_CODEC_INDEX_SOURCE_LC3:
        return "LC3";
      case BTAV_A2DP_CODEC_INDEX_SINK_OPUS:
        return "Opus (Sink)";
      case BTAV_A2DP_CODEC_INDEX_SOURCE_OPUS:
        return "Opus";
      case BTAV_A2DP_CODEC_INDEX_MAX:
        return "Unknown(CODEC_INDEX_MAX)";
      case BTAV_A2DP_CODEC_INDEX_SOURCE_EXT_MIN:
      case BTAV_A2DP_CODEC_INDEX_SINK_EXT_MIN:
        return "Unknown(CODEC_EXT)";
    }
    return "Unknown";
  }

  std::string ToString() const {
    std::string sample_rate_str;
    AppendCapability(sample_rate_str, (sample_rate == BTAV_A2DP_CODEC_SAMPLE_RATE_NONE), "NONE");
    AppendCapability(sample_rate_str, (sample_rate & BTAV_A2DP_CODEC_SAMPLE_RATE_44100), "44100");
    AppendCapability(sample_rate_str, (sample_rate & BTAV_A2DP_CODEC_SAMPLE_RATE_48000), "48000");
    AppendCapability(sample_rate_str, (sample_rate & BTAV_A2DP_CODEC_SAMPLE_RATE_88200), "88200");
    AppendCapability(sample_rate_str, (sample_rate & BTAV_A2DP_CODEC_SAMPLE_RATE_96000), "96000");
    AppendCapability(sample_rate_str, (sample_rate & BTAV_A2DP_CODEC_SAMPLE_RATE_176400), "176400");
    AppendCapability(sample_rate_str, (sample_rate & BTAV_A2DP_CODEC_SAMPLE_RATE_192000), "192000");
    AppendCapability(sample_rate_str, (sample_rate & BTAV_A2DP_CODEC_SAMPLE_RATE_16000), "16000");
    AppendCapability(sample_rate_str, (sample_rate & BTAV_A2DP_CODEC_SAMPLE_RATE_24000), "24000");

    std::string bits_per_sample_str;
    AppendCapability(bits_per_sample_str, (bits_per_sample == BTAV_A2DP_CODEC_BITS_PER_SAMPLE_NONE),
                     "NONE");
    AppendCapability(bits_per_sample_str, (bits_per_sample & BTAV_A2DP_CODEC_BITS_PER_SAMPLE_16),
                     "16");
    AppendCapability(bits_per_sample_str, (bits_per_sample & BTAV_A2DP_CODEC_BITS_PER_SAMPLE_24),
                     "24");
    AppendCapability(bits_per_sample_str, (bits_per_sample & BTAV_A2DP_CODEC_BITS_PER_SAMPLE_32),
                     "32");

    std::string channel_mode_str;
    AppendCapability(channel_mode_str, (channel_mode == BTAV_A2DP_CODEC_CHANNEL_MODE_NONE), "NONE");
    AppendCapability(channel_mode_str, (channel_mode & BTAV_A2DP_CODEC_CHANNEL_MODE_MONO), "MONO");
    AppendCapability(channel_mode_str, (channel_mode & BTAV_A2DP_CODEC_CHANNEL_MODE_STEREO),
                     "STEREO");

    return "codec: " + CodecNameStr() + " priority: " + std::to_string(codec_priority) +
           " sample_rate: " + sample_rate_str + " bits_per_sample: " + bits_per_sample_str +
           " channel_mode: " + channel_mode_str +
           " codec_specific_1: " + std::to_string(codec_specific_1) +
           " codec_specific_2: " + std::to_string(codec_specific_2) +
           " codec_specific_3: " + std::to_string(codec_specific_3) +
           " codec_specific_4: " + std::to_string(codec_specific_4);
  }

  static std::string PrintCodecs(std::vector<btav_a2dp_codec_config_t> codecs) {
    std::ostringstream oss;
    for (size_t i = 0; i < codecs.size(); i++) {
      oss << codecs[i].CodecNameStr();
      if (i != (codecs.size() - 1)) {
        oss << ", ";
      }
    }

    return oss.str();
  }

private:
  static std::string AppendCapability(std::string& result, bool append, const std::string& name) {
    if (!append) {
      return result;
    }
    if (!result.empty()) {
      result += "|";
    }
    result += name;
    return result;
  }
};

typedef struct {
  btav_a2dp_scmst_enable_status_t enable_status;
  uint8_t cp_header;
} btav_a2dp_scmst_info_t;

typedef struct {
  BtStatus status = BtifStatus();
  uint8_t error_code;
  std::optional<std::string> error_msg;
} btav_error_t;

typedef struct {
  ::bluetooth::a2dp::CodecId codec_id;
  std::string name;
  uint8_t media_codec_capabilites[20];
  btav_a2dp_codec_config_t codec_capabilities;
  bool lossless;

  std::string ToString() const;
} btav_a2dp_codec_info_t;

struct btav_a2dp_hal_provider_info_t {
  std::vector<btav_a2dp_codec_info_t> source_codecs;
  std::vector<btav_a2dp_codec_info_t> sink_codecs;
};

/**
 * NOTE:
 *
 * 1. AVRCP 1.0 shall be supported initially. AVRCP passthrough commands
 *    shall be handled internally via uinput
 *
 * 2. A2DP data path shall be handled via a socket pipe between the AudioFlinger
 *    android_audio_hw library and the Bluetooth stack.
 *
 */

__END_DECLS

// Bitrate targeted by an A2DP source codec at one of its quality levels. On a link too slow for
// it, the encoder runs below it.
struct btav_a2dp_fixed_bitrate_t {
  int bits_per_second;
};

// The A2DP source codec follows the sound with its bitrate.
struct btav_a2dp_variable_bitrate_t {};

// The A2DP source codec follows the strength of the radio link with its bitrate.
struct btav_a2dp_adaptive_bitrate_t {};

using btav_a2dp_quality_bitrate_t =
        std::variant<btav_a2dp_fixed_bitrate_t, btav_a2dp_variable_bitrate_t,
                     btav_a2dp_adaptive_bitrate_t>;

// A quality level the user can choose for an A2DP source codec: one of the modes run by the
// encoder of the codec.
struct btav_a2dp_codec_quality_level_t {
  int64_t quality_mode;      // Encoder constant of the mode
  int64_t codec_specific_1;  // Codec specific value 1 of a codec config that selects the mode
  btav_a2dp_quality_bitrate_t bitrate;
};

// LDAC sends one bitrate per frame length at 44.1 and 88.2 kHz, and another one at 48 and 96 kHz.
enum class btav_a2dp_ldac_rate_family_t {
  k44_1kHz,  // 44.1 and 88.2 kHz
  k48kHz,    // 48 and 96 kHz
};

// A value for each LDAC rate family.
template <typename T>
struct btav_a2dp_ldac_per_rate_family_t {
  T at_44_1_khz;
  T at_48_khz;

  const T& operator[](btav_a2dp_ldac_rate_family_t family) const {
    switch (family) {
      case btav_a2dp_ldac_rate_family_t::k44_1kHz:
        return at_44_1_khz;
      case btav_a2dp_ldac_rate_family_t::k48kHz:
        return at_48_khz;
    }
  }
};

// The lowest and highest frame length LDAC Adaptive moves between. A frame length is in bytes and
// includes the frame header, the one value that sets the bitrate exactly at every sample rate.
struct btav_a2dp_ldac_frame_range_t {
  int min_frame_bytes;
  int max_frame_bytes;
};

// The levels LDAC hardware offload runs at outside its adaptive mode.
enum class btav_a2dp_ldac_offload_level_t {
  kHigh,
  kMid,
  kLow,
};

// LDAC Adaptive: the software encoder moves within the frame range of the running rate family, and
// hardware offload runs its adaptive mode.
struct btav_a2dp_ldac_adaptive_bitrate_t {
  btav_a2dp_ldac_per_rate_family_t<btav_a2dp_ldac_frame_range_t> frame_range;
};

// LDAC at one frame length in bytes per rate family in the software encoder, and at a level in
// hardware offload.
struct btav_a2dp_ldac_fixed_bitrate_t {
  btav_a2dp_ldac_per_rate_family_t<int> frame_bytes;
  btav_a2dp_ldac_offload_level_t offload_level;
};

// The bitrate LDAC runs at for a peer. A software encoder that runs for the peer applies a new one
// from the next packet it sends, and hardware offload at the next stream start.
using btav_a2dp_ldac_bitrate_t =
        std::variant<btav_a2dp_ldac_adaptive_bitrate_t, btav_a2dp_ldac_fixed_bitrate_t>;

// The bitrate LDAC sends at one frame length in bytes, for each rate family.
struct btav_a2dp_ldac_frame_bitrate_t {
  int frame_bytes;
  btav_a2dp_ldac_per_rate_family_t<btav_a2dp_fixed_bitrate_t> bitrate;
};

// The frame length in bytes LDAC hardware offload encodes at, for each level.
struct btav_a2dp_ldac_offload_frame_bytes_t {
  int high;
  int mid;
  int low;
};

// Which values the LDAC bitrate for a peer accepts, for the channel mode of the stream to the peer.
struct btav_a2dp_ldac_bitrate_scale_t {
  // The bitrate of every frame length LDAC encodes, shortest first, one byte apart.
  std::vector<btav_a2dp_ldac_frame_bitrate_t> values;
  // The frame lengths of the steps the user can set the bitrate to, shortest first.
  std::vector<int> step_frame_bytes;
  btav_a2dp_ldac_offload_frame_bytes_t offload_frame_bytes;
  // The range Adaptive moves in when the user does not set one.
  btav_a2dp_ldac_frame_range_t default_adaptive_range;
  // The longest frame in bytes that fits the link to the peer, set while the stream is open.
  std::optional<int> link_max_frame_bytes;
};

// The quality levels of an A2DP source codec and the level it runs at.
struct btav_a2dp_codec_quality_t {
  // Empty for a codec that runs at one fixed quality.
  std::vector<btav_a2dp_codec_quality_level_t> levels;
  // Unset while the codec runs at a setting selected by none of its levels.
  std::optional<int64_t> current_quality_mode;
  // Set while the codec is LDAC.
  std::optional<btav_a2dp_ldac_bitrate_scale_t> ldac_bitrate_scale;
};

struct btav_a2dp_codec_status_t {
  btav_a2dp_codec_config_t codec_config;
  btav_a2dp_codec_quality_t quality;
  std::vector<btav_a2dp_codec_config_t> local_capabilities;
  std::vector<btav_a2dp_codec_config_t> selectable_capabilities;
};

// The bitrate the A2DP LDAC software encoder of the phone ran at for the last packet it sent.
struct btav_a2dp_ldac_encoder_reading_t {
  btav_a2dp_fixed_bitrate_t bitrate;
  int sample_rate_hz;
  // The rate family of |sample_rate_hz|, whose bitrate the encoder runs at.
  btav_a2dp_ldac_rate_family_t rate_family;
};

// The LDAC bitrate the audio HAL session with a peer encodes at in hardware offload.
struct btav_a2dp_ldac_offload_reading_t {
  int sample_rate_hz;
  btav_a2dp_ldac_rate_family_t rate_family;
  // Unset while hardware offload runs its adaptive mode.
  std::optional<btav_a2dp_ldac_offload_level_t> offload_level;

  bool operator==(const btav_a2dp_ldac_offload_reading_t&) const = default;
};

// Why the phone does not return an LDAC bitrate reading for a peer.
enum class btav_a2dp_ldac_reading_unavailable_t {
  // The phone encodes for the active peer only.
  kNotActivePeer,
  // The codec the peer uses is not LDAC.
  kUnsupportedByCodec,
  // The encoder has not sent a packet since it started for the peer, or no audio HAL session has
  // started with the peer.
  kNoPacketSent,
};

// The bitrate the A2DP LDAC software encoder runs at for a peer, read from the encoder, or why the
// reading is unavailable.
using btav_a2dp_ldac_encoder_bitrate_t =
        std::variant<btav_a2dp_ldac_encoder_reading_t, btav_a2dp_ldac_reading_unavailable_t>;

// The LDAC bitrate hardware offload encodes at for a peer, or why the reading is unavailable.
using btav_a2dp_ldac_offload_bitrate_t =
        std::variant<btav_a2dp_ldac_offload_reading_t, btav_a2dp_ldac_reading_unavailable_t>;

// How full the send queue of the A2DP software encoder was during a window of encoder ticks, and
// whether the stack lost packets or the link held them back.
struct btav_a2dp_send_queue_reading_t {
  // The most packets that waited in the send queue at one encoder tick.
  size_t peak_packets;
  // The number of packets at which the stack empties the queue.
  size_t limit_packets;
  // Whether the queue overflowed or the media data path dropped a packet.
  bool dropped;
  // Whether the media data path held a packet back because L2CAP held the most packets it takes
  // for the channel.
  bool congested;
  // The length of the encoder ticks the reading covers.
  std::chrono::milliseconds window;
};

namespace std {
template <>
struct formatter<btav_connection_state_t> : enum_formatter<btav_connection_state_t> {};
template <>
struct formatter<btav_audio_state_t> : enum_formatter<btav_audio_state_t> {};
template <>
struct formatter<btav_a2dp_codec_bits_per_sample_t>
    : enum_formatter<btav_a2dp_codec_bits_per_sample_t> {};
template <>
struct formatter<btav_a2dp_codec_priority_t> : enum_formatter<btav_a2dp_codec_priority_t> {};
template <>
struct formatter<btav_a2dp_codec_index_t> : enum_formatter<btav_a2dp_codec_index_t> {};
template <>
struct formatter<btav_a2dp_codec_sample_rate_t> : enum_formatter<btav_a2dp_codec_sample_rate_t> {};
template <>
struct formatter<btav_a2dp_codec_channel_mode_t> : enum_formatter<btav_a2dp_codec_channel_mode_t> {
};
template <>
struct formatter<btav_a2dp_scmst_enable_status_t>
    : enum_formatter<btav_a2dp_scmst_enable_status_t> {};
}  // namespace std

#endif /* ANDROID_INCLUDE_BT_AV_H */
