/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.a2dp

import android.bluetooth.BluetoothCodecConfig
import android.bluetooth.BluetoothCodecStatus
import com.android.bluetooth.audioquality.aidl.LdacFrameBitrates
import com.android.bluetooth.audioquality.aidl.LdacFrameLength
import com.android.bluetooth.audioquality.aidl.LdacFrameRange
import com.android.bluetooth.audioquality.aidl.LdacOffloadFrameLengths

/**
 * Codec status of an A2DP connection reported by the native stack, with the quality levels of the
 * codec in [BluetoothCodecStatus.getCodecConfig].
 *
 * @property currentQualityMode encoder mode of the level the codec runs at, or null while the codec
 *   runs at a setting selected by none of its levels
 * @property ldacBitrateScale which values the LDAC bitrate accepts, while the codec is LDAC
 */
data class CodecStatusReport(
    val codecStatus: BluetoothCodecStatus,
    val qualityLevels: List<CodecQualityLevel>,
    val currentQualityMode: Long?,
    val ldacBitrateScale: ReportedLdacBitrateScale?,
) {
    constructor(
        codecConfig: BluetoothCodecConfig,
        qualityLevels: Array<CodecQualityLevel>,
        currentQualityMode: Long?,
        ldacBitrateScale: ReportedLdacBitrateScale?,
        codecsLocalCapabilities: Array<BluetoothCodecConfig>,
        codecsSelectableCapabilities: Array<BluetoothCodecConfig>,
    ) : this(
        codecStatus =
            BluetoothCodecStatus(
                codecConfig,
                codecsLocalCapabilities.toList(),
                codecsSelectableCapabilities.toList(),
            ),
        qualityLevels = qualityLevels.toList(),
        currentQualityMode = currentQualityMode,
        ldacBitrateScale = ldacBitrateScale,
    )
}

/**
 * Which values the LDAC bitrate for a connection accepts, as the native stack reports it from
 * libldac.
 *
 * @property values the bitrate of every frame length LDAC encodes, shortest first
 * @property steps the frame lengths of the steps the user can set the software encoder to
 * @property offloadFrameLengths the frame length of each hardware offload level
 * @property defaultAdaptiveRange the range LDAC Adaptive moves in when the user does not set one
 * @property linkLimit the longest frame that fits the link, or null while the stream is not open
 */
data class ReportedLdacBitrateScale(
    val values: LdacFrameBitrates,
    val steps: List<LdacFrameLength>,
    val offloadFrameLengths: LdacOffloadFrameLengths,
    val defaultAdaptiveRange: LdacFrameRange,
    val linkLimit: LdacFrameLength?,
) {
    /**
     * Reads the scale in the form JNI constructs it: frame lengths in bytes, and the bitrates in
     * bits per second of the frame lengths from [shortestFrameBytes] on, one byte apart.
     */
    constructor(
        shortestFrameBytes: Int,
        bitsPerSecondAt44_1kHz: IntArray,
        bitsPerSecondAt48kHz: IntArray,
        stepFrameBytes: IntArray,
        offloadHighFrameBytes: Int,
        offloadMidFrameBytes: Int,
        offloadLowFrameBytes: Int,
        defaultAdaptiveMinFrameBytes: Int,
        defaultAdaptiveMaxFrameBytes: Int,
        linkMaxFrameBytes: Int?,
    ) : this(
        values =
            LdacFrameBitrates(
                shortest = LdacFrameLength(shortestFrameBytes),
                bitsPerSecondAt44_1kHz = bitsPerSecondAt44_1kHz,
                bitsPerSecondAt48kHz = bitsPerSecondAt48kHz,
            ),
        steps = stepFrameBytes.map(::LdacFrameLength),
        offloadFrameLengths =
            LdacOffloadFrameLengths(
                high = LdacFrameLength(offloadHighFrameBytes),
                mid = LdacFrameLength(offloadMidFrameBytes),
                low = LdacFrameLength(offloadLowFrameBytes),
            ),
        defaultAdaptiveRange =
            LdacFrameRange(
                min = LdacFrameLength(defaultAdaptiveMinFrameBytes),
                max = LdacFrameLength(defaultAdaptiveMaxFrameBytes),
            ),
        linkLimit = linkMaxFrameBytes?.let(::LdacFrameLength),
    )
}
