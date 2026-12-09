/*
 * Copyright 2016 The Android Open Source Project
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
#define ATRACE_TAG ATRACE_TAG_AUDIO

#include "stack/include/a2dp_vendor_ldac_encoder.h"

#include <stdio.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <format>
#include <mutex>
#include <optional>
#include <string>
#include <utility>
#include <variant>

#include "btif/include/btif_av.h"
#include "hardware/bt_av.h"
#include "ldacBT.h"
#include "stack/include/a2dp_codec_api.h"
#include "stack/include/a2dp_send_queue_tick.h"
#include "stack/include/a2dp_vendor_ldac_constants.h"
#include "stack/include/avdt_api.h"

#ifdef __ANDROID__
#include <cutils/trace.h>
#endif
#include <bluetooth/log.h>
#include <inttypes.h>
#include <ldacBT_replay_abr.h>
#include <string.h>

#include "common/time_util.h"
#include "internal_include/bt_target.h"
#include "osi/include/allocator.h"
#include "stack/include/a2dp_vendor_ldac.h"
#include "stack/include/bt_hdr.h"

//
// Encoder for LDAC Source Codec
//

// EQMID the encoder starts at, before it runs at the bitrate set for the peer. Adaptive starts
// at it too, and moves from it into the range set for Adaptive.
#define LDAC_INITIAL_EQMID LDACBT_EQMID_SQ

// Product choice: the highest step, 1020 kbps at 48 and 96 kHz, above the frame lengths of the
// quality modes of LDAC.
#define LDAC_HIGHEST_STEP_FRAME_BYTES 340

// A2DP LDAC encoder interval in milliseconds
#define A2DP_LDAC_ENCODER_INTERVAL_MS 20
#define A2DP_LDAC_MEDIA_BYTES_PER_FRAME 128

// Product choice: LDAC ABR remembers 500 ms of clean link, or 500 ms of busy link, so it climbs back
// to a higher bitrate no sooner than half a second after the link last needed a lower one.
constexpr std::chrono::milliseconds kLdacAbrMemory{500};
constexpr int64_t kLdacAbrWindowTicks =
        kLdacAbrMemory / std::chrono::milliseconds(A2DP_LDAC_ENCODER_INTERVAL_MS);
static_assert(kLdacAbrWindowTicks >= 1 && kLdacAbrWindowTicks <= LDAC_REPLAY_ABR_WINDOW_TICKS_MAX);

// offset
#define A2DP_LDAC_OFFSET (AVDT_MEDIA_OFFSET + A2DP_LDAC_MPL_HDR_LEN)

using namespace bluetooth;

namespace std {
template <>
struct formatter<LDACBT_SMPL_FMT_T> : enum_formatter<LDACBT_SMPL_FMT_T> {};
}  // namespace std

typedef struct {
  uint32_t sample_rate;
  uint8_t channel_mode;
  uint8_t bits_per_sample;
  int pcm_wlength;
  LDACBT_SMPL_FMT_T pcm_fmt;
} tA2DP_LDAC_ENCODER_PARAMS;

typedef struct {
  float counter;
  uint32_t bytes_per_tick; /* pcm bytes read each media task tick */
  uint64_t last_frame_us;
} tA2DP_LDAC_FEEDING_STATE;

typedef struct {
  uint64_t session_start_us;

  size_t media_read_total_expected_packets;
  size_t media_read_total_expected_reads_count;
  size_t media_read_total_expected_read_bytes;

  size_t media_read_total_dropped_packets;
  size_t media_read_total_actual_reads_count;
  size_t media_read_total_actual_read_bytes;
} a2dp_ldac_encoder_stats_t;

typedef struct {
  a2dp_source_read_callback_t read_callback;
  a2dp_source_enqueue_callback_t enqueue_callback;
  uint16_t TxAaMtuSize;

  bool use_SCMS_T;
  tA2DP_ENCODER_INIT_PEER_PARAMS peer_params;
  uint32_t timestamp;  // Timestamp for the A2DP frames

  HANDLE_LDAC_BT ldac_handle;
  bool has_ldac_handle;  // True if ldac_handle is valid
  int bitrate_kbps;      // Of the last packet, 0 before the first

  HANDLE_LDAC_REPLAY_ABR ldac_abr_handle;
  int last_ldac_abr_error;  // Of the last tick, 0 when LDAC ABR picked a frame length

  tA2DP_FEEDING_PARAMS feeding_params;
  tA2DP_LDAC_ENCODER_PARAMS ldac_encoder_params;
  tA2DP_LDAC_FEEDING_STATE ldac_feeding_state;

  a2dp_ldac_encoder_stats_t stats;
} tA2DP_LDAC_ENCODER_CB;

static tA2DP_LDAC_ENCODER_CB a2dp_ldac_encoder_cb;

// What the thread that encodes changes and dumpsys reads from its own thread.
struct LdacEncoderDumpState {
  std::atomic<bool> has_ldac_abr_handle{false};  // True if ldac_abr_handle is valid
  std::atomic<int> last_ldac_abr_frame_bytes{-1};
  std::atomic<size_t> ldac_abr_adjustments{0};
  std::atomic<int> frame_bytes{-1};  // Of the last packet, -1 before the first
};

static LdacEncoderDumpState dump_state;

// What the thread that encodes shares with the codec configs, which run on other threads.
struct LdacEncoderSharedState {
  // The codec config the encoder runs for, nullptr while it does not run.
  const A2dpCodecConfig* codec_config;
  // Set on |codec_config|, and applied before the next packet.
  std::optional<btav_a2dp_ldac_bitrate_t> pending_bitrate;
  // Of the last packet.
  std::optional<btav_a2dp_ldac_encoder_reading_t> reading;
};

static std::mutex shared_state_mutex;
static LdacEncoderSharedState shared_state;

static void a2dp_vendor_ldac_encoder_update(A2dpCodecConfig* a2dp_codec_config,
                                            bool* p_restart_input, bool* p_restart_output,
                                            bool* p_config_updated);
static void a2dp_ldac_get_num_frame_iteration(uint8_t* num_of_iterations, uint8_t* num_of_frames,
                                              uint64_t timestamp_us);
static void a2dp_ldac_encode_frames(uint8_t nb_frame);
static bool a2dp_ldac_read_feeding(uint8_t* read_buffer, uint32_t* bytes_read);
static uint16_t adjust_effective_mtu(uint16_t peer_mtu);
static std::optional<int> a2dp_ldac_max_frame_bytes_of_link(uint16_t peer_mtu);
static void a2dp_ldac_apply_bitrate(const btav_a2dp_ldac_bitrate_t& bitrate);
static void a2dp_ldac_free_abr_handle();

bool A2DP_VendorLoadEncoderLdac(void) {
  // Nothing to do - the library is statically linked
  return true;
}

void A2DP_VendorUnloadEncoderLdac(void) {
  // Cleanup any LDAC-related state
  a2dp_vendor_ldac_encoder_cleanup();
}

void a2dp_vendor_ldac_encoder_init(const tA2DP_ENCODER_INIT_PEER_PARAMS* p_peer_params,
                                   A2dpCodecConfig* a2dp_codec_config,
                                   a2dp_source_read_callback_t read_callback,
                                   a2dp_source_enqueue_callback_t enqueue_callback) {
  a2dp_vendor_ldac_encoder_cleanup();

  a2dp_ldac_encoder_cb.stats.session_start_us = bluetooth::common::time_get_os_boottime_us();

  a2dp_ldac_encoder_cb.read_callback = read_callback;
  a2dp_ldac_encoder_cb.enqueue_callback = enqueue_callback;
  a2dp_ldac_encoder_cb.peer_params = *p_peer_params;
  a2dp_ldac_encoder_cb.timestamp = 0;

  a2dp_ldac_encoder_cb.use_SCMS_T = false;

  // NOTE: Ignore the restart_input / restart_output flags - this initization
  // happens when the audio session is (re)started.
  bool restart_input = false;
  bool restart_output = false;
  bool config_updated = false;
  a2dp_vendor_ldac_encoder_update(a2dp_codec_config, &restart_input, &restart_output,
                                  &config_updated);
}

// Update the A2DP LDAC encoder.
// |a2dp_codec_config| is the A2DP codec to use for the update.
static void a2dp_vendor_ldac_encoder_update(A2dpCodecConfig* a2dp_codec_config,
                                            bool* p_restart_input, bool* p_restart_output,
                                            bool* p_config_updated) {
  tA2DP_LDAC_ENCODER_PARAMS* p_encoder_params = &a2dp_ldac_encoder_cb.ldac_encoder_params;
  uint8_t codec_info[AVDT_CODEC_SIZE];

  *p_restart_input = false;
  *p_restart_output = false;
  *p_config_updated = false;

  if (!a2dp_ldac_encoder_cb.has_ldac_handle) {
    a2dp_ldac_encoder_cb.ldac_handle = ldacBT_get_handle();
    if (a2dp_ldac_encoder_cb.ldac_handle == NULL) {
      log::error("Cannot get LDAC encoder handle");
      return;  // TODO: Return an error?
    }
    a2dp_ldac_encoder_cb.has_ldac_handle = true;
  }
  log::assert_that(a2dp_ldac_encoder_cb.ldac_handle != nullptr,
                   "assert failed: a2dp_ldac_encoder_cb.ldac_handle != nullptr");

  if (!a2dp_codec_config->copyOutOtaCodecConfig(codec_info)) {
    log::error("Cannot update the codec encoder for {}: invalid codec config",
               a2dp_codec_config->name());
    return;
  }
  const uint8_t* p_codec_info = codec_info;
  A2dpLdacBitrateCodec* ldac_bitrate_codec = a2dp_codec_config->getLdacBitrateCodec();
  log::assert_that(ldac_bitrate_codec != nullptr,
                   "assert failed: the LDAC encoder runs for the LDAC source codec only");
  {
    std::lock_guard<std::mutex> lock(shared_state_mutex);
    shared_state = {.codec_config = a2dp_codec_config};
  }

  // The feeding parameters
  tA2DP_FEEDING_PARAMS* p_feeding_params = &a2dp_ldac_encoder_cb.feeding_params;
  p_feeding_params->sample_rate = A2DP_VendorGetTrackSampleRateLdac(p_codec_info);
  p_feeding_params->bits_per_sample = a2dp_codec_config->getAudioBitsPerSample();
  p_feeding_params->channel_count = A2DP_VendorGetTrackChannelCountLdac(p_codec_info);
  log::info("sample_rate={} bits_per_sample={} channel_count={}", p_feeding_params->sample_rate,
            p_feeding_params->bits_per_sample, p_feeding_params->channel_count);
  a2dp_vendor_ldac_feeding_reset();

  // The codec parameters
  p_encoder_params->sample_rate = a2dp_ldac_encoder_cb.feeding_params.sample_rate;
  p_encoder_params->channel_mode = A2DP_VendorGetChannelModeCodeLdac(p_codec_info);

  p_encoder_params->pcm_wlength = a2dp_ldac_encoder_cb.feeding_params.bits_per_sample >> 3;
  // Set the Audio format from pcm_wlength
  p_encoder_params->pcm_fmt = LDACBT_SMPL_FMT_S16;
  if (p_encoder_params->pcm_wlength == 2) {
    p_encoder_params->pcm_fmt = LDACBT_SMPL_FMT_S16;
  } else if (p_encoder_params->pcm_wlength == 3) {
    p_encoder_params->pcm_fmt = LDACBT_SMPL_FMT_S24;
  } else if (p_encoder_params->pcm_wlength == 4) {
    p_encoder_params->pcm_fmt = LDACBT_SMPL_FMT_S32;
  }

  const tA2DP_ENCODER_INIT_PEER_PARAMS& peer_params = a2dp_ldac_encoder_cb.peer_params;
  a2dp_ldac_encoder_cb.TxAaMtuSize = adjust_effective_mtu(peer_params.peer_mtu);
  log::info("MTU={}, peer_mtu={}", a2dp_ldac_encoder_cb.TxAaMtuSize, peer_params.peer_mtu);
  log::info("sample_rate: {} channel_mode: {} pcm_wlength: {} pcm_fmt: {}",
            p_encoder_params->sample_rate, p_encoder_params->channel_mode,
            p_encoder_params->pcm_wlength, p_encoder_params->pcm_fmt);

  // Initialize the encoder.
  // NOTE: MTU in the initialization must include the AVDT media header size.
  int result = ldacBT_init_handle_encode(a2dp_ldac_encoder_cb.ldac_handle,
                                         a2dp_ldac_encoder_cb.TxAaMtuSize + AVDT_MEDIA_HDR_SIZE,
                                         LDAC_INITIAL_EQMID, p_encoder_params->channel_mode,
                                         p_encoder_params->pcm_fmt, p_encoder_params->sample_rate);
  if (result != 0) {
    int err_code = ldacBT_get_error_code(a2dp_ldac_encoder_cb.ldac_handle);
    log::error(
            "error initializing the LDAC encoder: {} api_error = {} handle_error = "
            "{} block_error = {} error_code = 0x{:x}",
            result, LDACBT_API_ERR(err_code), LDACBT_HANDLE_ERR(err_code),
            LDACBT_BLOCK_ERR(err_code), err_code);
    return;
  }
  std::optional<btav_a2dp_ldac_bitrate_t> bitrate = ldac_bitrate_codec->getLdacBitrate();
  log::assert_that(bitrate.has_value(),
                   "assert failed: the LDAC encoder runs with a valid LDAC config");
  a2dp_ldac_apply_bitrate(*bitrate);
}

btav_a2dp_ldac_rate_family_t a2dp_vendor_ldac_rate_family_of(int sample_rate) {
  switch (sample_rate) {
    case 44100:
    case 88200:
    case 176400:
      return btav_a2dp_ldac_rate_family_t::k44_1kHz;
    default:
      return btav_a2dp_ldac_rate_family_t::k48kHz;
  }
}

// Runs the encoder at the bitrate of the rate family of the stream.
struct LdacBitrateApplier {
  btav_a2dp_ldac_rate_family_t rate_family;
  // The longest frame that fits the link of the stream.
  std::optional<int> link_max_frame_bytes;

  int fitToLink(int frame_bytes) const {
    return link_max_frame_bytes ? std::min(frame_bytes, *link_max_frame_bytes) : frame_bytes;
  }

  void operator()(const btav_a2dp_ldac_adaptive_bitrate_t& adaptive) const {
    const btav_a2dp_ldac_frame_range_t& set_range = adaptive.frame_range[rate_family];
    btav_a2dp_ldac_frame_range_t range = {.min_frame_bytes = fitToLink(set_range.min_frame_bytes),
                                          .max_frame_bytes = fitToLink(set_range.max_frame_bytes)};
    log::info("adaptive from {} to {} bytes per frame", range.min_frame_bytes,
              range.max_frame_bytes);
    if (dump_state.has_ldac_abr_handle.load(std::memory_order_relaxed)) {
      if (ldac_replay_ABR_set_frmlen_range(a2dp_ldac_encoder_cb.ldac_abr_handle,
                                           range.min_frame_bytes, range.max_frame_bytes) != 0) {
        log::error("LDAC ABR rejects the frame range, so Adaptive uses the previous range");
        return;
      }
      a2dp_ldac_encoder_cb.last_ldac_abr_error = 0;
      return;
    }
    HANDLE_LDAC_REPLAY_ABR ldac_abr_handle = ldac_replay_ABR_get_handle();
    if (ldac_abr_handle == NULL) {
      log::error("cannot get an LDAC ABR handle, so the frame length is unchanged");
      return;
    }
    if (ldac_replay_ABR_init(ldac_abr_handle, static_cast<unsigned int>(kLdacAbrWindowTicks),
                             kMediaLinkHoldPackets, range.min_frame_bytes,
                             range.max_frame_bytes) != 0) {
      log::error("LDAC ABR rejects the frame range, so the frame length is unchanged");
      ldac_replay_ABR_free_handle(ldac_abr_handle);
      return;
    }
    a2dp_ldac_encoder_cb.ldac_abr_handle = ldac_abr_handle;
    a2dp_ldac_encoder_cb.last_ldac_abr_error = 0;
    dump_state.last_ldac_abr_frame_bytes.store(-1, std::memory_order_relaxed);
    dump_state.ldac_abr_adjustments.store(0, std::memory_order_relaxed);
    dump_state.has_ldac_abr_handle.store(true, std::memory_order_relaxed);
  }

  void operator()(const btav_a2dp_ldac_fixed_bitrate_t& fixed) const {
    int frame_bytes = fixed.frame_bytes[rate_family];
    log::info("fixed at {} bytes per frame", frame_bytes);
    a2dp_ldac_free_abr_handle();
    if (ldacBT_set_frmlen(a2dp_ldac_encoder_cb.ldac_handle, frame_bytes) != 0) {
      log::error("cannot set the LDAC frame length: error_code = 0x{:x}",
                 ldacBT_get_error_code(a2dp_ldac_encoder_cb.ldac_handle));
    }
  }
};

static void a2dp_ldac_apply_bitrate(const btav_a2dp_ldac_bitrate_t& bitrate) {
  std::visit(LdacBitrateApplier{.rate_family = a2dp_vendor_ldac_rate_family_of(static_cast<int>(
                                        a2dp_ldac_encoder_cb.ldac_encoder_params.sample_rate)),
                                .link_max_frame_bytes = a2dp_ldac_max_frame_bytes_of_link(
                                        a2dp_ldac_encoder_cb.peer_params.peer_mtu)},
             bitrate);
}

static void a2dp_ldac_apply_pending_bitrate() {
  std::optional<btav_a2dp_ldac_bitrate_t> bitrate;
  {
    std::lock_guard<std::mutex> lock(shared_state_mutex);
    bitrate = std::exchange(shared_state.pending_bitrate, std::nullopt);
  }
  if (bitrate) {
    a2dp_ldac_apply_bitrate(*bitrate);
  }
}

// Frees the LDAC ABR handle, if any, so the encoder runs without adaptive bit rate.
static void a2dp_ldac_free_abr_handle() {
  if (dump_state.has_ldac_abr_handle.load(std::memory_order_relaxed)) {
    dump_state.has_ldac_abr_handle.store(false, std::memory_order_relaxed);
    ldac_replay_ABR_free_handle(a2dp_ldac_encoder_cb.ldac_abr_handle);
    a2dp_ldac_encoder_cb.ldac_abr_handle = NULL;
  }
}

void a2dp_vendor_ldac_encoder_cleanup(void) {
  a2dp_ldac_free_abr_handle();
  dump_state.frame_bytes.store(-1, std::memory_order_relaxed);
  if (a2dp_ldac_encoder_cb.has_ldac_handle) {
    ldacBT_free_handle(a2dp_ldac_encoder_cb.ldac_handle);
  }
  RawAddress peer_address = a2dp_ldac_encoder_cb.peer_params.peer_address;
  memset(&a2dp_ldac_encoder_cb, 0, sizeof(a2dp_ldac_encoder_cb));
  bool had_reading;
  {
    std::lock_guard<std::mutex> lock(shared_state_mutex);
    had_reading = shared_state.reading.has_value();
    shared_state = {};
  }
  if (had_reading) {
    btif_av_report_source_encoder_bitrate_changed(peer_address);
  }
}

// Gets the longest LDAC frame in bytes that fits a link with the AVDTP MTU |peer_mtu|, or nothing
// when that link cannot send an LDAC frame.
static std::optional<int> a2dp_ldac_max_frame_bytes_of_link(uint16_t peer_mtu) {
  // libldac expects the MTU with the AVDT media header size, as at initialization.
  int max_frame_bytes =
          ldacBT_get_max_frmlen_of_mtu(adjust_effective_mtu(peer_mtu) + AVDT_MEDIA_HDR_SIZE);
  if (max_frame_bytes < 0) {
    return std::nullopt;
  }
  return max_frame_bytes;
}

static btav_a2dp_ldac_offload_frame_bytes_t a2dp_ldac_offload_frame_bytes(int channel_mode) {
  return {.high = ldacBT_get_frmlen_of_eqmid(LDACBT_EQMID_HQ, channel_mode),
          .mid = ldacBT_get_frmlen_of_eqmid(LDACBT_EQMID_SQ, channel_mode),
          .low = ldacBT_get_frmlen_of_eqmid(LDACBT_EQMID_MQ, channel_mode)};
}

std::optional<btav_a2dp_ldac_frame_range_t> a2dp_vendor_ldac_default_adaptive_range(
        int channel_mode) {
  int lowest_step_frame_bytes = a2dp_ldac_offload_frame_bytes(channel_mode).low;
  if (lowest_step_frame_bytes < 0) {
    return std::nullopt;
  }
  // Product choice: the range starts at the lowest step and ends at the longest frame length that
  // fits in a 2 Mbps EDR packet. Longer frame lengths need 3 Mbps packets, which Adaptive uses only
  // when the user sets a range that includes them.
  return btav_a2dp_ldac_frame_range_t{.min_frame_bytes = lowest_step_frame_bytes,
                                      .max_frame_bytes = ldacBT_get_max_frmlen_of_mtu(
                                              MAX_2MBPS_AVDTP_MTU + AVDT_MEDIA_HDR_SIZE)};
}

// Gets the bitrate LDAC sends at frames of |frame_bytes| bytes for each rate family, from the
// lowest sample rate of the family.
static btav_a2dp_ldac_frame_bitrate_t a2dp_ldac_frame_bitrate(int frame_bytes) {
  auto bitrate_at = [frame_bytes](int sample_rate) {
    return btav_a2dp_fixed_bitrate_t{
            .bits_per_second = ldacBT_get_bitrate_of_frmlen(frame_bytes, sample_rate) * 1000};
  };
  return {.frame_bytes = frame_bytes,
          .bitrate = {.at_44_1_khz = bitrate_at(44100), .at_48_khz = bitrate_at(48000)}};
}

std::optional<btav_a2dp_ldac_bitrate_scale_t> a2dp_vendor_ldac_bitrate_scale(
        int channel_mode, std::optional<uint16_t> peer_mtu) {
  int min_frame_bytes = ldacBT_get_min_frmlen_of_cm(channel_mode);
  int max_frame_bytes = ldacBT_get_max_frmlen_of_cm(channel_mode);
  std::optional<btav_a2dp_ldac_frame_range_t> default_adaptive_range =
          a2dp_vendor_ldac_default_adaptive_range(channel_mode);
  if (min_frame_bytes < 0 || max_frame_bytes < 0 || !default_adaptive_range) {
    return std::nullopt;
  }
  btav_a2dp_ldac_bitrate_scale_t scale = {
          .offload_frame_bytes = a2dp_ldac_offload_frame_bytes(channel_mode),
          .default_adaptive_range = *default_adaptive_range,
  };
  for (int frame_bytes = min_frame_bytes; frame_bytes <= max_frame_bytes; frame_bytes++) {
    scale.values.push_back(a2dp_ldac_frame_bitrate(frame_bytes));
  }
  scale.step_frame_bytes = {scale.offload_frame_bytes.low, scale.offload_frame_bytes.mid,
                            scale.offload_frame_bytes.high, LDAC_HIGHEST_STEP_FRAME_BYTES};
  if (peer_mtu) {
    scale.link_max_frame_bytes = a2dp_ldac_max_frame_bytes_of_link(*peer_mtu);
  }
  return scale;
}

void a2dp_vendor_ldac_encoder_set_bitrate(const A2dpCodecConfig* a2dp_codec_config,
                                          const btav_a2dp_ldac_bitrate_t& bitrate) {
  std::lock_guard<std::mutex> lock(shared_state_mutex);
  if (shared_state.codec_config == a2dp_codec_config) {
    shared_state.pending_bitrate = bitrate;
  }
}

std::optional<btav_a2dp_ldac_encoder_reading_t> a2dp_vendor_ldac_encoder_reading(
        const A2dpCodecConfig* a2dp_codec_config) {
  std::lock_guard<std::mutex> lock(shared_state_mutex);
  if (shared_state.codec_config != a2dp_codec_config) {
    return std::nullopt;
  }
  return shared_state.reading;
}

// Records the bitrate for the last packet the encoder made, and reports it when it differs from the
// one before.
static void a2dp_ldac_record_bitrate() {
  dump_state.frame_bytes.store(ldacBT_get_frmlen(a2dp_ldac_encoder_cb.ldac_handle),
                               std::memory_order_relaxed);
  int kbps = ldacBT_get_bitrate(a2dp_ldac_encoder_cb.ldac_handle);
  if (kbps == a2dp_ldac_encoder_cb.bitrate_kbps) {
    return;
  }
  a2dp_ldac_encoder_cb.bitrate_kbps = kbps;
  std::optional<btav_a2dp_ldac_encoder_reading_t> reading;
  if (kbps >= 0) {
    int sample_rate = static_cast<int>(a2dp_ldac_encoder_cb.ldac_encoder_params.sample_rate);
    reading = btav_a2dp_ldac_encoder_reading_t{
            .bitrate = {.bits_per_second = kbps * 1000},
            .sample_rate_hz = sample_rate,
            .rate_family = a2dp_vendor_ldac_rate_family_of(sample_rate)};
  }
  {
    std::lock_guard<std::mutex> lock(shared_state_mutex);
    shared_state.reading = reading;
  }
  btif_av_report_source_encoder_bitrate_changed(a2dp_ldac_encoder_cb.peer_params.peer_address);
}

void a2dp_vendor_ldac_feeding_reset(void) {
  /* By default, just clear the entire state */
  memset(&a2dp_ldac_encoder_cb.ldac_feeding_state, 0,
         sizeof(a2dp_ldac_encoder_cb.ldac_feeding_state));

  a2dp_ldac_encoder_cb.ldac_feeding_state.bytes_per_tick =
          (a2dp_ldac_encoder_cb.feeding_params.sample_rate *
           a2dp_ldac_encoder_cb.feeding_params.bits_per_sample / 8 *
           a2dp_ldac_encoder_cb.feeding_params.channel_count * A2DP_LDAC_ENCODER_INTERVAL_MS) /
          1000;

  log::info("PCM bytes per tick {}", a2dp_ldac_encoder_cb.ldac_feeding_state.bytes_per_tick);

  // The ticks before the stream paused tell nothing about the link after it.
  if (dump_state.has_ldac_abr_handle.load(std::memory_order_relaxed)) {
    int result = ldac_replay_ABR_reset(a2dp_ldac_encoder_cb.ldac_abr_handle);
    log::assert_that(result == 0, "assert failed: LDAC ABR resets a valid handle");
  }
}

void a2dp_vendor_ldac_feeding_flush(void) {
  a2dp_ldac_encoder_cb.ldac_feeding_state.counter = 0.0f;
}

uint64_t a2dp_vendor_ldac_get_encoder_interval_ms(void) { return A2DP_LDAC_ENCODER_INTERVAL_MS; }

int a2dp_vendor_ldac_get_effective_frame_size() { return a2dp_ldac_encoder_cb.TxAaMtuSize; }

void a2dp_vendor_ldac_send_frames(uint64_t timestamp_us) {
  uint8_t nb_frame = 0;
  uint8_t nb_iterations = 0;

  a2dp_ldac_get_num_frame_iteration(&nb_iterations, &nb_frame, timestamp_us);
  log::verbose("Sending {} frames per iteration, {} iterations", nb_frame, nb_iterations);
  if (nb_frame == 0) {
    return;
  }

  a2dp_ldac_apply_pending_bitrate();
  for (uint8_t counter = 0; counter < nb_iterations; counter++) {
    // Transcode frame and enqueue
    a2dp_ldac_encode_frames(nb_frame);
  }
}

// Describes |error|, a failure returned by ldac_replay_ABR_proc().
static std::string a2dp_ldac_abr_error_text(int error) {
  switch (error) {
    case LDAC_REPLAY_ABR_E_ARGUMENT:
      return "the handles or the tick are invalid";
    case LDAC_REPLAY_ABR_E_ENCODER:
      return std::format("the encoder failed with error_code = 0x{:x}",
                         ldacBT_get_error_code(a2dp_ldac_encoder_cb.ldac_handle));
    case LDAC_REPLAY_ABR_E_NO_RUNG:
      return "no frame length of the encoder lies in the adaptive range";
    default:
      return std::format("unknown error {}", error);
  }
}

void a2dp_vendor_ldac_count_send_queue_tick(const A2dpSendQueueTick& tick) {
  a2dp_ldac_apply_pending_bitrate();
  if (!dump_state.has_ldac_abr_handle.load(std::memory_order_relaxed)) {
    return;
  }
  const LDAC_REPLAY_ABR_TICK abr_tick = {.queue_packets = tick.queue_packets,
                                         .sent_packets = tick.sent_packets,
                                         .link_holds = tick.link_holds,
                                         .queue_overflows = tick.queue_overflows,
                                         .data_path_drops = tick.data_path_drops,
                                         .frames = tick.frames,
                                         .queue_limit_packets = tick.queue_limit_packets};
  int frame_bytes =
          ldac_replay_ABR_proc(a2dp_ldac_encoder_cb.ldac_handle,
                               a2dp_ldac_encoder_cb.ldac_abr_handle, &abr_tick, /*flagEnable=*/1);
  if (frame_bytes < 0) {
    if (frame_bytes != a2dp_ldac_encoder_cb.last_ldac_abr_error) {
      log::error("LDAC ABR cannot pick a frame length, so the frame length is unchanged: {}",
                 a2dp_ldac_abr_error_text(frame_bytes));
    }
    a2dp_ldac_encoder_cb.last_ldac_abr_error = frame_bytes;
    return;
  }
  a2dp_ldac_encoder_cb.last_ldac_abr_error = 0;
  if (frame_bytes != dump_state.last_ldac_abr_frame_bytes.load(std::memory_order_relaxed)) {
    dump_state.last_ldac_abr_frame_bytes.store(frame_bytes, std::memory_order_relaxed);
    dump_state.ldac_abr_adjustments.fetch_add(1, std::memory_order_relaxed);
  }
#ifdef __ANDROID__
  ATRACE_INT("LDAC ABR frame length", frame_bytes);
#endif
}

// Obtains the number of frames to send and number of iterations
// to be used. |num_of_iterations| and |num_of_frames| parameters
// are used as output param for returning the respective values.
static void a2dp_ldac_get_num_frame_iteration(uint8_t* num_of_iterations, uint8_t* num_of_frames,
                                              uint64_t timestamp_us) {
  uint32_t result = 0;
  uint8_t nof = 0;
  uint8_t noi = 1;

  uint32_t pcm_bytes_per_frame = A2DP_LDAC_MEDIA_BYTES_PER_FRAME *
                                 a2dp_ldac_encoder_cb.feeding_params.channel_count *
                                 a2dp_ldac_encoder_cb.feeding_params.bits_per_sample / 8;
  log::verbose("pcm_bytes_per_frame {}", pcm_bytes_per_frame);

  uint32_t us_this_tick = A2DP_LDAC_ENCODER_INTERVAL_MS * 1000;
  uint64_t now_us = timestamp_us;
  if (a2dp_ldac_encoder_cb.ldac_feeding_state.last_frame_us != 0) {
    us_this_tick = (now_us - a2dp_ldac_encoder_cb.ldac_feeding_state.last_frame_us);
  }
  a2dp_ldac_encoder_cb.ldac_feeding_state.last_frame_us = now_us;

  a2dp_ldac_encoder_cb.ldac_feeding_state.counter +=
          (float)a2dp_ldac_encoder_cb.ldac_feeding_state.bytes_per_tick * us_this_tick /
          (A2DP_LDAC_ENCODER_INTERVAL_MS * 1000);

  result = a2dp_ldac_encoder_cb.ldac_feeding_state.counter / pcm_bytes_per_frame;
  a2dp_ldac_encoder_cb.ldac_feeding_state.counter -= result * pcm_bytes_per_frame;
  nof = result;

  log::verbose("effective num of frames {}, iterations {}", nof, noi);

  *num_of_frames = nof;
  *num_of_iterations = noi;
}

static void a2dp_ldac_encode_frames(uint8_t nb_frame) {
  tA2DP_LDAC_ENCODER_PARAMS* p_encoder_params = &a2dp_ldac_encoder_cb.ldac_encoder_params;
  uint8_t remain_nb_frame = nb_frame;
  uint16_t ldac_frame_size;
  uint8_t read_buffer[LDACBT_MAX_LSU * 4 /* byte/sample */ * 2 /* ch */];

  switch (p_encoder_params->sample_rate) {
    case 176400:
    case 192000:
      ldac_frame_size = 512;  // sample/ch
      break;
    case 88200:
    case 96000:
      ldac_frame_size = 256;  // sample/ch
      break;
    case 44100:
    case 48000:
    default:
      ldac_frame_size = 128;  // sample/ch
      break;
  }

  uint32_t count;
  int32_t encode_count = 0;
  int32_t out_frames = 0;
  int written = 0;

  uint32_t bytes_read = 0;
  while (nb_frame) {
    BT_HDR* p_buf = (BT_HDR*)osi_malloc(BT_DEFAULT_BUFFER_SIZE);
    p_buf->offset = A2DP_LDAC_OFFSET;
    p_buf->len = 0;
    p_buf->layer_specific = 0;
    a2dp_ldac_encoder_cb.stats.media_read_total_expected_packets++;

    count = 0;
    do {
      //
      // Read the PCM data and encode it
      //
      uint32_t temp_bytes_read = 0;
      if (a2dp_ldac_read_feeding(read_buffer, &temp_bytes_read)) {
        bytes_read += temp_bytes_read;
        uint8_t* packet = (uint8_t*)(p_buf + 1) + p_buf->offset + p_buf->len;
        if (a2dp_ldac_encoder_cb.ldac_handle == NULL) {
          log::error("invalid LDAC handle");
          a2dp_ldac_encoder_cb.stats.media_read_total_dropped_packets++;
          osi_free(p_buf);
          return;
        }
        int result =
                ldacBT_encode(a2dp_ldac_encoder_cb.ldac_handle, read_buffer, (int*)&encode_count,
                              packet + count, (int*)&written, (int*)&out_frames);
        if (result != 0) {
          int err_code = ldacBT_get_error_code(a2dp_ldac_encoder_cb.ldac_handle);
          log::error(
                  "LDAC encoding error: {} api_error = {} handle_error = {} "
                  "block_error = {} error_code = 0x{:x}",
                  result, LDACBT_API_ERR(err_code), LDACBT_HANDLE_ERR(err_code),
                  LDACBT_BLOCK_ERR(err_code), err_code);
          a2dp_ldac_encoder_cb.stats.media_read_total_dropped_packets++;
          osi_free(p_buf);
          return;
        }
        count += written;
        p_buf->len += written;
        nb_frame--;
        p_buf->layer_specific += out_frames;  // added a frame to the buffer
      } else {
        log::warn("underflow {}", nb_frame);
        a2dp_ldac_encoder_cb.ldac_feeding_state.counter +=
                nb_frame * LDACBT_ENC_LSU * a2dp_ldac_encoder_cb.feeding_params.channel_count *
                a2dp_ldac_encoder_cb.feeding_params.bits_per_sample / 8;

        // no more pcm to read
        nb_frame = 0;
      }
    } while ((written == 0) && nb_frame);

    if (p_buf->len) {
      /*
       * Timestamp of the media packet header represent the TS of the
       * first frame, i.e the timestamp before including this frame.
       */
      *((uint32_t*)(p_buf + 1)) = a2dp_ldac_encoder_cb.timestamp;

      a2dp_ldac_record_bitrate();

      // Timestamp will wrap over to 0 if stream continues on long enough
      // (>25H @ 48KHz). The parameters are promoted to 64bit to ensure that
      // no unsigned overflow is triggered as ubsan is always enabled.
      a2dp_ldac_encoder_cb.timestamp = ((uint64_t)a2dp_ldac_encoder_cb.timestamp +
                                        (p_buf->layer_specific * ldac_frame_size)) &
                                       UINT32_MAX;

      uint8_t done_nb_frame = remain_nb_frame - nb_frame;
      remain_nb_frame = nb_frame;
      if (!a2dp_ldac_encoder_cb.enqueue_callback(p_buf, done_nb_frame, bytes_read)) {
        return;
      }
    } else {
      // NOTE: Unlike the execution path for other codecs, it is normal for
      // LDAC to NOT write encoded data to the last buffer if there wasn't
      // enough data to write to. That data is accumulated internally by
      // the codec and included in the next iteration. Therefore, here we
      // don't increment the "media_read_total_dropped_packets" counter.
      osi_free(p_buf);
    }
  }
}

static bool a2dp_ldac_read_feeding(uint8_t* read_buffer, uint32_t* bytes_read) {
  uint32_t read_size = LDACBT_ENC_LSU * a2dp_ldac_encoder_cb.feeding_params.channel_count *
                       a2dp_ldac_encoder_cb.feeding_params.bits_per_sample / 8;

  a2dp_ldac_encoder_cb.stats.media_read_total_expected_reads_count++;
  a2dp_ldac_encoder_cb.stats.media_read_total_expected_read_bytes += read_size;

  /* Read Data from UIPC channel */
  uint32_t nb_byte_read = a2dp_ldac_encoder_cb.read_callback(read_buffer, read_size);
  a2dp_ldac_encoder_cb.stats.media_read_total_actual_read_bytes += nb_byte_read;

  if (nb_byte_read < read_size) {
    if (nb_byte_read == 0) {
      return false;
    }

    // TODO(b/409124193): remove this logic after cleaning a2dp_fmq_read_exact
    // Fill the unfilled part of the read buffer with silence (0)
    memset(((uint8_t*)read_buffer) + nb_byte_read, 0, read_size - nb_byte_read);
    nb_byte_read = read_size;
  }
  a2dp_ldac_encoder_cb.stats.media_read_total_actual_reads_count++;

  *bytes_read = nb_byte_read;
  return true;
}

static uint16_t adjust_effective_mtu(uint16_t peer_mtu) {
  uint16_t mtu_size = BT_DEFAULT_BUFFER_SIZE - A2DP_LDAC_OFFSET - sizeof(BT_HDR);
  if (mtu_size > peer_mtu) {
    mtu_size = peer_mtu;
  }
  log::debug("original AVDTP MTU size: {}", mtu_size);
  return mtu_size;
}

void A2dpCodecConfigLdacSource::debug_codec_dump(int fd) {
  a2dp_ldac_encoder_stats_t* stats = &a2dp_ldac_encoder_cb.stats;

  A2dpCodecConfig::debug_codec_dump(fd);

  dprintf(fd, "  LDAC frame length (bytes)                               : %d\n",
          dump_state.frame_bytes.load(std::memory_order_relaxed));

  std::optional<btav_a2dp_ldac_encoder_reading_t> reading;
  {
    std::lock_guard<std::mutex> lock(shared_state_mutex);
    reading = shared_state.reading;
  }
  if (reading) {
    dprintf(fd, "  LDAC transmission bitrate (Kbps)                        : %d\n",
            reading->bitrate.bits_per_second / 1000);
  }

  if (dump_state.has_ldac_abr_handle.load(std::memory_order_relaxed)) {
    dprintf(fd, "  LDAC adaptive bit rate frame length (bytes)             : %d\n",
            dump_state.last_ldac_abr_frame_bytes.load(std::memory_order_relaxed));
    dprintf(fd, "  LDAC adaptive bit rate adjustments                      : %zu\n",
            dump_state.ldac_abr_adjustments.load(std::memory_order_relaxed));
  }
  dprintf(fd, "  Encoder interval (ms): %" PRIu64 "\n", a2dp_vendor_ldac_get_encoder_interval_ms());
  dprintf(fd, "  Effective MTU: %d\n", a2dp_vendor_ldac_get_effective_frame_size());
  dprintf(fd,
          "  Packet counts (expected/dropped)                        : %zu / "
          "%zu\n",
          stats->media_read_total_expected_packets, stats->media_read_total_dropped_packets);

  dprintf(fd,
          "  PCM read counts (expected/actual)                       : %zu / "
          "%zu\n",
          stats->media_read_total_expected_reads_count, stats->media_read_total_actual_reads_count);

  dprintf(fd,
          "  PCM read bytes (expected/actual)                        : %zu / "
          "%zu\n",
          stats->media_read_total_expected_read_bytes, stats->media_read_total_actual_read_bytes);
}
