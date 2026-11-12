/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.a2dp

/** Bitrate an A2DP source codec sends at one of its quality levels. */
sealed interface CodecQualityBitrate {
    data class Fixed(val bitsPerSecond: Int) : CodecQualityBitrate {
        init {
            require(bitsPerSecond > 0) { "A fixed bitrate is positive" }
        }
    }

    /** The codec follows the strength of the radio link with its bitrate. */
    data object Adaptive : CodecQualityBitrate
}

/**
 * A quality level the user can choose for an A2DP source codec, defined next to the codec in the
 * native stack.
 *
 * @property id identifies the level among the levels of its codec in every build
 * @property name name of the level shown to the user
 * @property codecSpecific1 codec specific value 1 of a codec config that selects the level
 * @property rank lists show the levels of a codec by ascending rank
 * @property bitrate bitrate of the level, or null when the codec states none
 */
data class CodecQualityLevel(
    val id: String,
    val name: String,
    val codecSpecific1: Long,
    val rank: Int,
    val bitrate: CodecQualityBitrate?,
) {
    init {
        require(id.isNotEmpty()) { "A quality level has an id" }
        require(name.isNotEmpty()) { "A quality level has a name" }
    }
}
