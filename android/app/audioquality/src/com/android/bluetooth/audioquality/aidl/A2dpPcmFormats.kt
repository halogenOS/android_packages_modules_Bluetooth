/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality.aidl

import android.bluetooth.BluetoothCodecConfig
import android.bluetooth.BluetoothCodecStatus
import android.media.AudioFormat
import java.util.OptionalInt

/**
 * The PCM formats that an A2DP codec accepts as input: the sample rates and the PCM encodings
 * offered by the selectable capability of the codec running on a connection.
 *
 * @param codecSampleRates the offered sample rates, as `BluetoothCodecConfig.SAMPLE_RATE_` bits
 * @param codecBitsPerSample the offered bit depths, as `BluetoothCodecConfig.BITS_PER_SAMPLE_` bits
 */
class A2dpPcmFormats
private constructor(private val codecSampleRates: Int, private val codecBitsPerSample: Int) {
    /** The offered sample rates in Hz, from the lowest to the highest. */
    val sampleRates: IntArray
        get() =
            SampleRate.entries
                .filter { it.isOfferedIn(codecSampleRates) }
                .map { it.hz }
                .sorted()
                .toIntArray()

    /** The offered PCM encodings, each one of the `AudioFormat.ENCODING_PCM_` values. */
    val encodings: IntArray
        get() =
            BitsPerSample.entries
                .filter { it.isOfferedIn(codecBitsPerSample) }
                .map { it.encoding }
                .toIntArray()

    /** Returns the `BluetoothCodecConfig.SAMPLE_RATE_` value of [hz] when the codec offers it. */
    fun findCodecSampleRate(hz: Int): OptionalInt =
        SampleRate.entries
            .find { it.hz == hz && it.isOfferedIn(codecSampleRates) }
            ?.codecValue
            .toOptionalInt()

    /**
     * Returns the `BluetoothCodecConfig.BITS_PER_SAMPLE_` value of [encoding] when the codec offers
     * it.
     */
    fun findCodecBitsPerSample(encoding: Int): OptionalInt =
        BitsPerSample.entries
            .find { it.encoding == encoding && it.isOfferedIn(codecBitsPerSample) }
            ?.codecValue
            .toOptionalInt()

    companion object {
        /**
         * Returns the PCM formats offered by the codec running in [codecStatus]. Without a
         * selectable capability of the running codec, the codec offers the running format only.
         * Without a running codec, it offers none.
         */
        @JvmStatic
        fun offeredByRunningCodec(codecStatus: BluetoothCodecStatus): A2dpPcmFormats {
            val running =
                codecStatus.codecConfig
                    ?: return A2dpPcmFormats(
                        codecSampleRates = BluetoothCodecConfig.SAMPLE_RATE_NONE,
                        codecBitsPerSample = BluetoothCodecConfig.BITS_PER_SAMPLE_NONE,
                    )
            val offered =
                codecStatus.codecsSelectableCapabilities.find {
                    it.extendedCodecType == running.extendedCodecType
                } ?: running
            return A2dpPcmFormats(
                codecSampleRates = offered.sampleRate,
                codecBitsPerSample = offered.bitsPerSample,
            )
        }
    }
}

/** A sample rate of an A2DP codec, in Hz and as `BluetoothCodecConfig.SAMPLE_RATE_` value. */
private enum class SampleRate(val hz: Int, val codecValue: Int) {
    RATE_44100(44100, BluetoothCodecConfig.SAMPLE_RATE_44100),
    RATE_48000(48000, BluetoothCodecConfig.SAMPLE_RATE_48000),
    RATE_88200(88200, BluetoothCodecConfig.SAMPLE_RATE_88200),
    RATE_96000(96000, BluetoothCodecConfig.SAMPLE_RATE_96000),
    RATE_176400(176400, BluetoothCodecConfig.SAMPLE_RATE_176400),
    RATE_192000(192000, BluetoothCodecConfig.SAMPLE_RATE_192000);

    fun isOfferedIn(codecSampleRates: Int) = (codecSampleRates and codecValue) != 0
}

/** A bit depth of an A2DP codec, as PCM encoding and as `BluetoothCodecConfig` value. */
private enum class BitsPerSample(val encoding: Int, val codecValue: Int) {
    BITS_16(AudioFormat.ENCODING_PCM_16BIT, BluetoothCodecConfig.BITS_PER_SAMPLE_16),
    BITS_24(AudioFormat.ENCODING_PCM_24BIT_PACKED, BluetoothCodecConfig.BITS_PER_SAMPLE_24),
    BITS_32(AudioFormat.ENCODING_PCM_32BIT, BluetoothCodecConfig.BITS_PER_SAMPLE_32);

    fun isOfferedIn(codecBitsPerSample: Int) = (codecBitsPerSample and codecValue) != 0
}

private fun Int?.toOptionalInt(): OptionalInt = this?.let(OptionalInt::of) ?: OptionalInt.empty()
