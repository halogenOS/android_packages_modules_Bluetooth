/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality.aidl

import android.bluetooth.BluetoothCodecType
import android.os.Parcel
import android.os.Parcelable

/**
 * Audio quality of the A2DP codec used by a headset: the levels of the codec, the one it runs at,
 * which codecs the phone encodes in hardware offload, the LDAC bitrate, and the codecs the headset
 * can be set to with the one chosen for it.
 *
 * @property codecType the codec the headset uses
 * @property levels the levels of the codec, from the highest fixed bitrate to the lowest, then the
 *   variable and then the adaptive bitrate. A codec that runs at one fixed quality has none.
 * @property currentLevel the level the codec runs at, or null while it runs at a setting selected
 *   by none of its levels, such as the default of the codec before a level is chosen
 * @property hardwareOffload which codecs the phone encodes in hardware offload. The choice applies
 *   to every headset.
 * @property ldac the LDAC bitrate while the headset uses LDAC over an open stream, or the bitrate
 *   it used at the last connection while it is not connected
 * @property isConnected whether the headset is connected. While it is not, the quality comes from
 *   the codec used at the last connection. The level and the LDAC bitrate that the Bluetooth stack
 *   stored apply when the headset connects again.
 * @property codecs the codecs the phone and the headset both support, best first, as the native
 *   stack ranks them by default. While the headset is not connected, they are those of the last
 *   connection, or the codec of that connection and SBC when the Bluetooth stack stored no shared
 *   codecs for it. [IAudioQuality.setCodec] expects one of them.
 * @property chosenCodec the codec chosen for the headset, or null for Automatic, which plays the
 *   best of [codecs]. The headset plays the chosen codec while it offers it, and the best of
 *   [codecs] otherwise. While the optional codecs are off, it is the mandatory codec SBC.
 */
data class AudioQuality(
    val codecType: BluetoothCodecType,
    val levels: List<AudioQualityLevel>,
    val currentLevel: AudioQualityLevel?,
    val hardwareOffload: A2dpHardwareOffload,
    val ldac: LdacQuality?,
    val isConnected: Boolean,
    val codecs: List<BluetoothCodecType>,
    val chosenCodec: BluetoothCodecType?,
) : Parcelable {
    /**
     * Whether the headset does not offer [chosenCodec], so it plays the best of [codecs]. The
     * chosen codec applies again once the headset offers it. False while [codecs] is empty, since
     * then which codecs the headset offers is not known.
     */
    val isChosenCodecUnavailable: Boolean
        get() = chosenCodec != null && codecs.isNotEmpty() && chosenCodec !in codecs

    override fun describeContents() = 0

    override fun writeToParcel(out: Parcel, flags: Int) {
        codecType.writeToParcel(out, flags)
        out.writeTypedList(levels)
        out.writeTypedObject(currentLevel, flags)
        hardwareOffload.writeToParcel(out, flags)
        out.writeTypedObject(ldac, flags)
        out.writeBoolean(isConnected)
        out.writeTypedList(codecs)
        out.writeTypedObject(chosenCodec, flags)
    }

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<AudioQuality> =
            object : Parcelable.Creator<AudioQuality> {
                override fun createFromParcel(source: Parcel) =
                    AudioQuality(
                        codecType = BluetoothCodecType.CREATOR.createFromParcel(source),
                        levels =
                            checkNotNull(source.createTypedArrayList(AudioQualityLevel.CREATOR)),
                        currentLevel = source.readTypedObject(AudioQualityLevel.CREATOR),
                        hardwareOffload = A2dpHardwareOffload.CREATOR.createFromParcel(source),
                        ldac = source.readTypedObject(LdacQuality.CREATOR),
                        isConnected = source.readBoolean(),
                        codecs =
                            checkNotNull(source.createTypedArrayList(BluetoothCodecType.CREATOR)),
                        chosenCodec = source.readTypedObject(BluetoothCodecType.CREATOR),
                    )

                override fun newArray(size: Int) = arrayOfNulls<AudioQuality>(size)
            }
    }
}
