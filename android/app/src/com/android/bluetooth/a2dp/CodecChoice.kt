/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.a2dp

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothA2dp.OptionalCodecsPreferenceStatus
import android.bluetooth.BluetoothCodecStatus
import android.bluetooth.BluetoothCodecType
import android.bluetooth.BluetoothDevice
import com.android.bluetooth.storage.BluetoothStorageManager

/**
 * The codec chosen for each headset, and the codecs each headset shares with the phone. A headset
 * plays its chosen codec while it offers that codec, and the best shared codec otherwise, so the
 * choice applies again once the headset offers the codec again. Choosing the mandatory codec turns
 * the optional codecs off, and turning them off chooses the mandatory codec.
 *
 * It stores the shared codecs of each connection with a finished codec negotiation, so a choice
 * made while the headset is not connected is checked against those of its last connection.
 */
class CodecChoice(
    private val storage: BluetoothStorageManager,
    private val nativeInterface: A2dpNativeInterface,
) : CodecStatusListener {
    /**
     * The codecs of the phone, in the order of the default codec priorities of the native stack.
     */
    private val supportedCodecTypes: List<BluetoothCodecType>
        get() = nativeInterface.getSupportedCodecTypes()

    /**
     * Gets the codec chosen for [device]: the mandatory codec while the optional codecs are off, or
     * the chosen optional codec, or null for Automatic.
     */
    fun getChosenCodec(device: BluetoothDevice): BluetoothCodecType? =
        if (
            storage.getA2dpOptionalCodecsEnabled(device) ==
                BluetoothA2dp.OPTIONAL_CODECS_PREF_DISABLED
        ) {
            supportedCodecTypes.find { it.isMandatoryCodec }
        } else {
            storage.getA2dpChosenCodecId(device)?.let { codecId ->
                supportedCodecTypes.find { it.codecId == codecId }
            }
        }

    /**
     * Chooses [codecType] for [device], or Automatic for null. [codecType] stands for the codec of
     * [findSharedCodecs] with its codec id, and that codec is stored, so the other fields of
     * [codecType] do not decide whether it is the mandatory codec.
     *
     * @return false when [codecType] is not one of the codecs [device] shares with the phone
     */
    fun setChosenCodec(
        device: BluetoothDevice,
        codecType: BluetoothCodecType?,
        liveStatus: BluetoothCodecStatus?,
    ): Boolean {
        val chosen =
            codecType?.let { requested ->
                findSharedCodecs(device, liveStatus).find { it == requested } ?: return false
            }
        val isMandatory = chosen?.isMandatoryCodec == true
        storage.setA2dpCodecChoice(
            device,
            optionalCodecsEnabled =
                if (isMandatory) {
                    BluetoothA2dp.OPTIONAL_CODECS_PREF_DISABLED
                } else {
                    BluetoothA2dp.OPTIONAL_CODECS_PREF_ENABLED
                },
            chosenCodec = chosen.takeUnless { isMandatory },
        )
        return true
    }

    /**
     * Stores whether the optional codecs are on for [device]. Turning them off chooses the
     * mandatory codec, so the chosen optional codec is cleared with it.
     */
    fun setOptionalCodecsEnabled(
        device: BluetoothDevice,
        @OptionalCodecsPreferenceStatus value: Int,
    ) {
        if (value == BluetoothA2dp.OPTIONAL_CODECS_PREF_DISABLED) {
            storage.setA2dpCodecChoice(device, optionalCodecsEnabled = value, chosenCodec = null)
        } else {
            storage.setA2dpOptionalCodecsEnabled(device, value)
        }
    }

    /**
     * Finds the codecs [device] shares with the phone, best first: those of [liveStatus], the codec
     * status of its connection, once the codec negotiation finished, and those of the last such
     * connection otherwise. For a device whose shared codecs were never stored, such as one last
     * connected before the Bluetooth stack stored them, they are the codec of its last connection
     * and the mandatory codec.
     */
    fun findSharedCodecs(
        device: BluetoothDevice,
        liveStatus: BluetoothCodecStatus?,
    ): List<BluetoothCodecType> {
        val codecIds =
            liveStatus?.negotiatedCodecTypes?.mapTo(HashSet()) { it.codecId }
                ?: storage.getA2dpSharedCodecIds(device)
        if (codecIds.isNotEmpty()) {
            return supportedCodecTypes.filter { it.codecId in codecIds }
        }
        val lastCodec =
            nativeInterface
                .getStoredCodecStatusReport(device)
                ?.codecStatus
                ?.codecConfig
                ?.extendedCodecType ?: return emptyList()
        return supportedCodecTypes.filter { it == lastCodec || it.isMandatoryCodec }
    }

    override fun onCodecStatusReported(
        device: BluetoothDevice,
        previous: CodecStatusReport?,
        current: CodecStatusReport,
    ) {
        current.codecStatus.negotiatedCodecTypes?.let { storage.setA2dpSharedCodecs(device, it) }
    }

    override fun onDisconnected(device: BluetoothDevice) = Unit
}

/**
 * The codecs of the selectable codecs, or null while the codec negotiation goes on, before the
 * selectable codecs include the mandatory codec.
 */
private val BluetoothCodecStatus.negotiatedCodecTypes: Set<BluetoothCodecType>?
    get() =
        codecsSelectableCapabilities
            .takeIf { selectable -> selectable.any { it.isMandatoryCodec } }
            ?.mapNotNullTo(HashSet()) { it.extendedCodecType }
