/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.a2dp

import android.bluetooth.audioquality.AudioQualityLevel

/**
 * A quality level the user can choose for an A2DP source codec, defined next to the codec in the
 * native stack.
 *
 * @property codecSpecific1 codec specific value 1 of a codec config that selects the level
 * @property rank lists show the levels of a codec by ascending rank, from the level that favours
 *   sound quality most to the one that favours the connection most
 */
data class CodecQualityLevel(val level: AudioQualityLevel, val codecSpecific1: Long, val rank: Int)
