/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

#pragma once

#include <cstddef>
#include <cstdint>
#include <optional>

#include "hardware/bt_av.h"

// Builds the quality of a codec from the encoder constants of the modes run by the codec.
// |level_of| returns the level of a mode, or nothing for a mode not available to the codec with
// its negotiated config. The level for |running_quality_mode| is the current level.
template <size_t N, typename LevelOf>
btav_a2dp_codec_quality_t A2DP_BuildCodecQuality(const int64_t (&quality_modes)[N],
                                                 int64_t running_quality_mode, LevelOf level_of) {
  btav_a2dp_codec_quality_t quality;
  for (int64_t quality_mode : quality_modes) {
    std::optional<btav_a2dp_codec_quality_level_t> level = level_of(quality_mode);
    if (!level) {
      continue;
    }
    if (quality_mode == running_quality_mode) {
      quality.current_quality_mode = quality_mode;
    }
    quality.levels.push_back(*level);
  }
  return quality;
}
