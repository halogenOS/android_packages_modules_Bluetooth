/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

#pragma once

#include <cstddef>
#include <cstdint>
#include <optional>
#include <string>
#include <string_view>
#include <utility>

#include "hardware/bt_av.h"

// An entry of the quality level table of an A2DP source codec. |quality_mode| is the quality mode
// the level selects, in the form the codec reads from codec specific value 1.
struct A2dpCodecQualityLevelEntry {
  std::string_view id;
  std::string_view name;
  int64_t quality_mode;
  int rank;

  btav_a2dp_codec_quality_level_t toLevel(
          int64_t codec_specific_1, std::optional<btav_a2dp_quality_bitrate_t> bitrate) const {
    return {.id = std::string(id),
            .name = std::string(name),
            .codec_specific_1 = codec_specific_1,
            .rank = rank,
            .bitrate = bitrate};
  }
};

// Builds the quality of a codec from its level table. |level_of| returns the level of an entry, or
// nothing for an entry the codec cannot run at with its negotiated config. The level whose entry
// has |running_quality_mode| is the current level.
template <size_t N, typename LevelOf>
btav_a2dp_codec_quality_t A2DP_BuildCodecQuality(const A2dpCodecQualityLevelEntry (&table)[N],
                                                 std::optional<int64_t> running_quality_mode,
                                                 LevelOf level_of) {
  btav_a2dp_codec_quality_t quality;
  for (const A2dpCodecQualityLevelEntry& entry : table) {
    std::optional<btav_a2dp_codec_quality_level_t> level = level_of(entry);
    if (!level) {
      continue;
    }
    if (entry.quality_mode == running_quality_mode) {
      quality.current_level_id = level->id;
    }
    quality.levels.push_back(*std::move(level));
  }
  return quality;
}
