/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality.aidl

import android.os.BadParcelableException
import android.os.Parcel
import android.os.Parcelable

/**
 * The LDAC bitrate the phone encodes at for a headset: read from the software encoder after the
 * last packet it sent, or the level of a hardware offload session, or why the reading is
 * unavailable. [IEncoderBitrateFlow] emits it for each headset.
 */
sealed class EncoderBitrateReading : Parcelable {
    /**
     * The rate family of the stream the phone encodes for the headset, or null while the phone does
     * not encode a stream for the headset.
     */
    open val rateFamily: LdacRateFamily?
        get() = null

    /**
     * The software encoder runs at [bitrate] for a stream at [sampleRateHz], with the bitrate of
     * [rateFamily].
     */
    data class Running(
        val bitrate: AudioQualityLevel.Bitrate.Fixed,
        val sampleRateHz: Int,
        override val rateFamily: LdacRateFamily,
    ) : EncoderBitrateReading()

    /** The headset is not the active device, and the phone encodes for the active device only. */
    data object NotActiveDevice : EncoderBitrateReading()

    /**
     * The phone encodes LDAC in hardware offload for a stream at [sampleRateHz] in [rateFamily], at
     * [offloadLevel], or in the hardware offload adaptive mode while it is null. The level is the
     * one the audio session took when it started.
     */
    data class EncodedInHardware(
        val sampleRateHz: Int,
        override val rateFamily: LdacRateFamily,
        val offloadLevel: LdacOffloadLevel?,
    ) : EncoderBitrateReading()

    /** The codec the headset uses is not LDAC. */
    data object UnsupportedByCodec : EncoderBitrateReading()

    /**
     * The encoder has not sent a packet since it started for the headset, or an audio session in
     * hardware offload has not started.
     */
    data object NoPacketSent : EncoderBitrateReading()

    data object NotConnected : EncoderBitrateReading()

    override fun describeContents() = 0

    override fun writeToParcel(out: Parcel, flags: Int) {
        out.writeInt(
            when (this) {
                is Running -> ParcelReadingKind.RUNNING
                NotActiveDevice -> ParcelReadingKind.NOT_ACTIVE_DEVICE
                is EncodedInHardware -> ParcelReadingKind.ENCODED_IN_HARDWARE
                UnsupportedByCodec -> ParcelReadingKind.UNSUPPORTED_BY_CODEC
                NoPacketSent -> ParcelReadingKind.NO_PACKET_SENT
                NotConnected -> ParcelReadingKind.NOT_CONNECTED
            }.tag
        )
        when (this) {
            is Running -> {
                out.writeInt(bitrate.bitsPerSecond)
                out.writeInt(sampleRateHz)
                out.writeRateFamily(rateFamily)
            }
            is EncodedInHardware -> {
                out.writeInt(sampleRateHz)
                out.writeRateFamily(rateFamily)
                out.writeBoolean(offloadLevel != null)
                offloadLevel?.let { out.writeInt(it.parcelTag) }
            }
            NotActiveDevice,
            UnsupportedByCodec,
            NoPacketSent,
            NotConnected -> {}
        }
    }

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<EncoderBitrateReading> =
            object : Parcelable.Creator<EncoderBitrateReading> {
                override fun createFromParcel(source: Parcel): EncoderBitrateReading {
                    val tag = source.readInt()
                    return when (ParcelReadingKind.entries.find { it.tag == tag }) {
                        ParcelReadingKind.RUNNING ->
                            Running(
                                bitrate = AudioQualityLevel.Bitrate.Fixed(source.readInt()),
                                sampleRateHz = source.readInt(),
                                rateFamily = source.readRateFamily(),
                            )
                        ParcelReadingKind.NOT_ACTIVE_DEVICE -> NotActiveDevice
                        ParcelReadingKind.ENCODED_IN_HARDWARE ->
                            EncodedInHardware(
                                sampleRateHz = source.readInt(),
                                rateFamily = source.readRateFamily(),
                                offloadLevel =
                                    if (source.readBoolean()) source.readOffloadLevel() else null,
                            )
                        ParcelReadingKind.UNSUPPORTED_BY_CODEC -> UnsupportedByCodec
                        ParcelReadingKind.NO_PACKET_SENT -> NoPacketSent
                        ParcelReadingKind.NOT_CONNECTED -> NotConnected
                        null -> throw BadParcelableException("Unknown encoder reading kind $tag")
                    }
                }

                override fun newArray(size: Int) = arrayOfNulls<EncoderBitrateReading>(size)
            }
    }
}

/** The kind of an [EncoderBitrateReading] in a parcel, written ahead of its bitrate. */
private enum class ParcelReadingKind(val tag: Int) {
    RUNNING(1),
    NOT_ACTIVE_DEVICE(2),
    ENCODED_IN_HARDWARE(3),
    UNSUPPORTED_BY_CODEC(4),
    NO_PACKET_SENT(5),
    NOT_CONNECTED(6),
}
