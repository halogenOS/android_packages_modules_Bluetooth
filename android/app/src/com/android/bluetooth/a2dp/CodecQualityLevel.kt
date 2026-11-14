/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.a2dp

import com.android.bluetooth.audioquality.aidl.AudioQualityLevel

/**
 * A quality level the user can choose for an A2DP source codec: one of the modes run by the encoder
 * of the codec in the native stack.
 *
 * @property codecSpecific1 codec specific value 1 of a codec config that selects the level
 */
data class CodecQualityLevel(val level: AudioQualityLevel, val codecSpecific1: Long)
