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

//
// Interface to the A2DP LDAC Encoder
//

#ifndef A2DP_VENDOR_LDAC_ENCODER_H
#define A2DP_VENDOR_LDAC_ENCODER_H

#include <stddef.h>
#include <stdint.h>

#include <optional>

#include "stack/include/a2dp_codec_api.h"
#include "stack/include/a2dp_send_queue_tick.h"

// Loads the A2DP LDAC encoder.
// Return true on success, otherwise false.
bool A2DP_VendorLoadEncoderLdac(void);

// Unloads the A2DP LDAC encoder.
void A2DP_VendorUnloadEncoderLdac(void);

// Initialize the A2DP LDAC encoder.
// |p_peer_params| contains the A2DP peer information
// The current A2DP codec config is in |a2dp_codec_config|.
// |read_callback| is the callback for reading the input audio data.
// |enqueue_callback| is the callback for enqueueing the encoded audio data.
void a2dp_vendor_ldac_encoder_init(const tA2DP_ENCODER_INIT_PEER_PARAMS* p_peer_params,
                                   A2dpCodecConfig* a2dp_codec_config,
                                   a2dp_source_read_callback_t read_callback,
                                   a2dp_source_enqueue_callback_t enqueue_callback);

// Cleanup the A2DP LDAC encoder.
void a2dp_vendor_ldac_encoder_cleanup(void);

// Reset the feeding for the A2DP LDAC encoder.
void a2dp_vendor_ldac_feeding_reset(void);

// Flush the feeding for the A2DP LDAC encoder.
void a2dp_vendor_ldac_feeding_flush(void);

// Get the A2DP LDAC encoder interval (in milliseconds).
uint64_t a2dp_vendor_ldac_get_encoder_interval_ms(void);

// Get the A2DP LDAC encoded maximum frame size
int a2dp_vendor_ldac_get_effective_frame_size();

// Prepare and send A2DP LDAC encoded frames.
// |timestamp_us| is the current timestamp (in microseconds).
void a2dp_vendor_ldac_send_frames(uint64_t timestamp_us);

// Gets the rate family whose bitrate LDAC runs at for a stream at |sample_rate|.
btav_a2dp_ldac_rate_family_t a2dp_vendor_ldac_rate_family_of(int sample_rate);

// Gets which values the LDAC bitrate accepts for a stream in the LDAC channel mode |channel_mode|,
// with the link limit of a link with the AVDTP MTU |peer_mtu| when one is given, or nothing for a
// channel mode LDAC does not encode.
std::optional<btav_a2dp_ldac_bitrate_scale_t> a2dp_vendor_ldac_bitrate_scale(
        int channel_mode, std::optional<uint16_t> peer_mtu);

// Gets the range LDAC Adaptive moves in when the user does not set one, for a stream in the LDAC
// channel mode |channel_mode|, or nothing for a channel mode LDAC does not encode.
std::optional<btav_a2dp_ldac_frame_range_t> a2dp_vendor_ldac_default_adaptive_range(
        int channel_mode);

// Makes the A2DP LDAC encoder run at |bitrate| from the next packet it sends, when it runs for
// |a2dp_codec_config|.
void a2dp_vendor_ldac_encoder_set_bitrate(const A2dpCodecConfig* a2dp_codec_config,
                                          const btav_a2dp_ldac_bitrate_t& bitrate);

// Gets the bitrate for the last packet the A2DP LDAC encoder sent, or nothing while it has not sent
// a packet since it started for |a2dp_codec_config|.
std::optional<btav_a2dp_ldac_encoder_reading_t> a2dp_vendor_ldac_encoder_reading(
        const A2dpCodecConfig* a2dp_codec_config);

// Hands the state of the send queue at an encoder tick to LDAC ABR (adaptive bit rate), which picks
// the frame length of the next packets from it. Does nothing unless the encoder runs at an adaptive
// bit rate.
void a2dp_vendor_ldac_count_send_queue_tick(const A2dpSendQueueTick& tick);

#endif  // A2DP_VENDOR_LDAC_ENCODER_H
