/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.a2dp

import android.bluetooth.BluetoothCodecStatus

/**
 * Codec status of an A2DP connection reported by the native stack, with the quality levels of the
 * codec in [BluetoothCodecStatus.getCodecConfig].
 *
 * @property currentQualityMode encoder mode of the level the codec runs at, or null while the codec
 *   runs at a setting selected by none of its levels
 */
data class CodecStatusReport(
    val codecStatus: BluetoothCodecStatus,
    val qualityLevels: List<CodecQualityLevel>,
    val currentQualityMode: Long?,
)
