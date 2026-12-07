/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.a2dp

import android.bluetooth.BluetoothCodecConfig
import android.bluetooth.BluetoothCodecStatus
import android.bluetooth.BluetoothCodecType

/** Codecs of A2DP connections built by tests. */
object A2dpTestCodecs {
    @JvmField val SBC = codecTypeOf(BluetoothCodecType.CODEC_ID_SBC)
    @JvmField val AAC = codecTypeOf(BluetoothCodecType.CODEC_ID_AAC)
    @JvmField val APTX = codecTypeOf(BluetoothCodecType.CODEC_ID_APTX)
    @JvmField val LDAC = codecTypeOf(BluetoothCodecType.CODEC_ID_SONY_LDAC)

    /** A config of [codecType] at [priority], with one sample rate, bit depth and channel mode. */
    @JvmStatic
    @JvmOverloads
    fun buildCodecConfig(
        codecType: BluetoothCodecType,
        priority: Int = BluetoothCodecConfig.CODEC_PRIORITY_DEFAULT,
        codecSpecific1: Long = 0,
    ): BluetoothCodecConfig =
        BluetoothCodecConfig.Builder()
            .setExtendedCodecType(codecType)
            .setCodecPriority(priority)
            .setSampleRate(BluetoothCodecConfig.SAMPLE_RATE_44100)
            .setBitsPerSample(BluetoothCodecConfig.BITS_PER_SAMPLE_16)
            .setChannelMode(BluetoothCodecConfig.CHANNEL_MODE_STEREO)
            .setCodecSpecific1(codecSpecific1)
            .build()

    /**
     * The codec status of a connection that runs [running], and that both sides offer [selectable]
     * on.
     */
    @JvmStatic
    fun buildCodecStatus(
        running: BluetoothCodecConfig,
        selectable: List<BluetoothCodecType>,
    ): BluetoothCodecStatus {
        val selectableConfigs = selectable.map { buildCodecConfig(it) }
        return BluetoothCodecStatus(running, selectableConfigs, selectableConfigs)
    }

    /** A report of [codecStatus] without quality levels. */
    @JvmStatic
    fun buildCodecStatusReport(codecStatus: BluetoothCodecStatus) =
        CodecStatusReport(
            codecStatus = codecStatus,
            qualityLevels = emptyList(),
            currentQualityMode = null,
            ldacBitrateScale = null,
        )

    private fun codecTypeOf(codecId: Long): BluetoothCodecType =
        checkNotNull(BluetoothCodecType.createFromId(codecId))
}
