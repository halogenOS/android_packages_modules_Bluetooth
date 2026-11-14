/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality.aidl

import android.bluetooth.BluetoothCodecType
import android.os.BadParcelableException
import android.os.Parcel
import android.os.Parcelable

/**
 * Which A2DP codecs the phone encodes in hardware offload, and which in software. The choice
 * applies to every headset.
 */
sealed class A2dpHardwareOffload : Parcelable {
    /**
     * The codecs the phone can encode in hardware offload, each with the choice for it.
     * [IAudioQuality.setCodecOffloaded] expects one of them.
     */
    abstract val codecs: List<OffloadableCodec>

    /** The phone encodes every codec in software. */
    data object Unsupported : A2dpHardwareOffload() {
        override val codecs = emptyList<OffloadableCodec>()
    }

    /**
     * The developer option sets hardware offload off, so the phone encodes every codec in software,
     * whatever the choice in [codecs]. The choice applies again after Bluetooth restarts with
     * hardware offload on.
     */
    data class DisabledByDeveloperOption(override val codecs: List<OffloadableCodec>) :
        A2dpHardwareOffload()

    /** The phone encodes each codec in [codecs] as chosen for it. */
    data class Enabled(override val codecs: List<OffloadableCodec>) : A2dpHardwareOffload()

    /**
     * Whether the choice sets [codecType], a codec the phone can encode in hardware offload, to
     * software encoding.
     */
    fun isEncodedInSoftwareByChoice(codecType: BluetoothCodecType): Boolean =
        codecs.any { it.codecType == codecType && !it.isOffloaded }

    override fun describeContents() = 0

    override fun writeToParcel(out: Parcel, flags: Int) {
        out.writeInt(
            when (this) {
                Unsupported -> ParcelOffloadKind.UNSUPPORTED
                is DisabledByDeveloperOption -> ParcelOffloadKind.DISABLED_BY_DEVELOPER_OPTION
                is Enabled -> ParcelOffloadKind.ENABLED
            }.tag
        )
        out.writeTypedList(codecs)
    }

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<A2dpHardwareOffload> =
            object : Parcelable.Creator<A2dpHardwareOffload> {
                override fun createFromParcel(source: Parcel): A2dpHardwareOffload {
                    val tag = source.readInt()
                    val codecs = checkNotNull(source.createTypedArrayList(OffloadableCodec.CREATOR))
                    return when (ParcelOffloadKind.entries.find { it.tag == tag }) {
                        ParcelOffloadKind.UNSUPPORTED -> Unsupported
                        ParcelOffloadKind.DISABLED_BY_DEVELOPER_OPTION ->
                            DisabledByDeveloperOption(codecs)
                        ParcelOffloadKind.ENABLED -> Enabled(codecs)
                        null -> throw BadParcelableException("Unknown hardware offload kind $tag")
                    }
                }

                override fun newArray(size: Int) = arrayOfNulls<A2dpHardwareOffload>(size)
            }
    }
}

/**
 * A codec the phone can encode in hardware offload, with the choice for it.
 *
 * @property isOffloaded whether the phone encodes the codec in hardware offload: true for a codec
 *   chosen for it, and for a codec without a choice that the device offloads by default
 */
data class OffloadableCodec(val codecType: BluetoothCodecType, val isOffloaded: Boolean) :
    Parcelable {
    override fun describeContents() = 0

    override fun writeToParcel(out: Parcel, flags: Int) {
        codecType.writeToParcel(out, flags)
        out.writeBoolean(isOffloaded)
    }

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<OffloadableCodec> =
            object : Parcelable.Creator<OffloadableCodec> {
                override fun createFromParcel(source: Parcel) =
                    OffloadableCodec(
                        codecType = BluetoothCodecType.CREATOR.createFromParcel(source),
                        isOffloaded = source.readBoolean(),
                    )

                override fun newArray(size: Int) = arrayOfNulls<OffloadableCodec>(size)
            }
    }
}

/** The kind of an [A2dpHardwareOffload] in a parcel, written ahead of its codecs. */
private enum class ParcelOffloadKind(val tag: Int) {
    UNSUPPORTED(1),
    DISABLED_BY_DEVELOPER_OPTION(2),
    ENABLED(3),
}
