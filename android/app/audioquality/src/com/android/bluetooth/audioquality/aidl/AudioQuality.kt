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
 * which codecs are encoded in hardware offload by the phone, and the LDAC bitrate.
 *
 * @property codecType the codec the headset uses
 * @property levels the levels of the codec, from the highest fixed bitrate to the lowest, then the
 *   variable and then the adaptive bitrate. A codec that runs at one fixed quality has none.
 * @property currentLevel the level the codec runs at, or null while it runs at a setting selected
 *   by none of its levels, such as the default of the codec before a level is chosen
 * @property hardwareOffload which codecs are encoded in hardware offload by the phone. The choice
 *   applies to every headset.
 * @property ldac the LDAC bitrate while the headset uses LDAC over an open stream, or the bitrate
 *   it used at the last connection while it is not connected
 * @property isConnected whether the headset is connected. While it is not, the quality comes from
 *   the codec used at the last connection. The level and the LDAC bitrate that the Bluetooth stack
 *   stored apply when the headset connects again.
 */
data class AudioQuality(
    val codecType: BluetoothCodecType,
    val levels: List<AudioQualityLevel>,
    val currentLevel: AudioQualityLevel?,
    val hardwareOffload: A2dpHardwareOffload,
    val ldac: LdacQuality?,
    val isConnected: Boolean,
) : Parcelable {
    override fun describeContents() = 0

    override fun writeToParcel(out: Parcel, flags: Int) {
        codecType.writeToParcel(out, flags)
        out.writeTypedList(levels)
        out.writeTypedObject(currentLevel, flags)
        hardwareOffload.writeToParcel(out, flags)
        out.writeTypedObject(ldac, flags)
        out.writeBoolean(isConnected)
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
                    )

                override fun newArray(size: Int) = arrayOfNulls<AudioQuality>(size)
            }
    }
}
