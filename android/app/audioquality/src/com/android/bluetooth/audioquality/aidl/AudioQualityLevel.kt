/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality.aidl

import android.os.BadParcelableException
import android.os.Parcel
import android.os.Parcelable

/**
 * A quality level a headset can be set to on the A2DP codec in use by that headset: one of the
 * encoder modes run by the codec in the Bluetooth stack. [IAudioQuality.setLevel] sets the headset
 * to it.
 *
 * @property qualityMode encoder constant of the mode selected by the level
 * @property bitrate bitrate the codec sends at on the level
 */
data class AudioQualityLevel(val qualityMode: Long, val bitrate: Bitrate) : Parcelable {
    /** Bitrate the codec sends at on a level. */
    sealed class Bitrate {
        /** The codec sends at a fixed, positive number of bits per second. */
        data class Fixed(val bitsPerSecond: Int) : Bitrate()

        /** The codec changes its bitrate with the sound. */
        data object Variable : Bitrate()

        /** The codec changes its bitrate with the strength of the radio link. */
        data object Adaptive : Bitrate()
    }

    override fun describeContents() = 0

    override fun writeToParcel(out: Parcel, flags: Int) {
        out.writeLong(qualityMode)
        out.writeBitrate(bitrate)
    }

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<AudioQualityLevel> =
            object : Parcelable.Creator<AudioQualityLevel> {
                override fun createFromParcel(source: Parcel) =
                    AudioQualityLevel(
                        qualityMode = source.readLong(),
                        bitrate = source.readBitrate(),
                    )

                override fun newArray(size: Int) = arrayOfNulls<AudioQualityLevel>(size)
            }
    }
}

/**
 * The kind of a [AudioQualityLevel.Bitrate] in a parcel, written ahead of the value of the kind.
 */
private enum class ParcelBitrateKind(val tag: Int) {
    FIXED(1),
    VARIABLE(2),
    ADAPTIVE(3),
}

private fun Parcel.writeBitrate(bitrate: AudioQualityLevel.Bitrate) =
    when (bitrate) {
        is AudioQualityLevel.Bitrate.Fixed -> {
            writeInt(ParcelBitrateKind.FIXED.tag)
            writeInt(bitrate.bitsPerSecond)
        }
        AudioQualityLevel.Bitrate.Variable -> writeInt(ParcelBitrateKind.VARIABLE.tag)
        AudioQualityLevel.Bitrate.Adaptive -> writeInt(ParcelBitrateKind.ADAPTIVE.tag)
    }

private fun Parcel.readBitrate(): AudioQualityLevel.Bitrate {
    val tag = readInt()
    return when (ParcelBitrateKind.entries.find { it.tag == tag }) {
        ParcelBitrateKind.FIXED -> AudioQualityLevel.Bitrate.Fixed(bitsPerSecond = readInt())
        ParcelBitrateKind.VARIABLE -> AudioQualityLevel.Bitrate.Variable
        ParcelBitrateKind.ADAPTIVE -> AudioQualityLevel.Bitrate.Adaptive
        null -> throw BadParcelableException("Unknown bitrate kind $tag")
    }
}
