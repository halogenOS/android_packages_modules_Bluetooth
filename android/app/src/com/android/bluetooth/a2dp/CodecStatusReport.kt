/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.a2dp

import android.bluetooth.BluetoothCodecStatus

/**
 * Codec status of an A2DP connection reported by the native stack, with the quality levels of the
 * codec in [BluetoothCodecStatus.getCodecConfig].
 */
data class CodecStatusReport(
    val codecStatus: BluetoothCodecStatus,
    val qualityLevels: List<CodecQualityLevel>,
) {
    init {
        require(qualityLevels.distinctBy { it.id }.size == qualityLevels.size) {
            "Two quality levels of a codec have the same id"
        }
        require(qualityLevels.distinctBy { it.codecSpecific1 }.size == qualityLevels.size) {
            "Two quality levels of a codec select the same codec specific value 1"
        }
    }
}
