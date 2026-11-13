/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.a2dp

import android.bluetooth.BluetoothCodecConfig
import android.bluetooth.BluetoothCodecType
import android.os.SystemProperties
import android.util.Log
import com.android.bluetooth.storage.BluetoothStorageManager

private const val TAG = "CodecOffloadChoice"

/** The device default for codecs nobody chose: the offloaded codecs, joined by "-". */
private const val DEFAULT_OFFLOADED_CODECS_PROPERTY = "persist.bluetooth.a2dp_offload.cap"

/** The codec names in [DEFAULT_OFFLOADED_CODECS_PROPERTY], as vendor configurations write them. */
private enum class OffloadCapCodecName(val capName: String, val sourceCodecType: Int) {
    SBC("sbc", BluetoothCodecConfig.SOURCE_CODEC_TYPE_SBC),
    AAC("aac", BluetoothCodecConfig.SOURCE_CODEC_TYPE_AAC),
    APTX("aptx", BluetoothCodecConfig.SOURCE_CODEC_TYPE_APTX),
    APTX_HD("aptxhd", BluetoothCodecConfig.SOURCE_CODEC_TYPE_APTX_HD),
    LDAC("ldac", BluetoothCodecConfig.SOURCE_CODEC_TYPE_LDAC);

    companion object {
        fun fromCapName(capName: String): OffloadCapCodecName? =
            entries.find { it.capName == capName }
    }
}

/**
 * Chooses which of the codecs the device can offload the native stack encodes in hardware offload.
 * A codec chosen with [setOffloaded] follows that choice on every device. Any other codec follows
 * [DEFAULT_OFFLOADED_CODECS_PROPERTY], and every codec is offloaded while that property is unset.
 *
 * @param offloadableCodecs the codecs the device can offload, as listed by the audio framework
 */
class CodecOffloadChoice(
    private val storage: BluetoothStorageManager,
    private val nativeInterface: A2dpNativeInterface,
    private val offloadableCodecs: List<BluetoothCodecConfig>,
) {
    /** The codecs offloaded by default, or null when every codec is offloaded by default. */
    private val defaultOffloadedCodecTypes = readDefaultOffloadedCodecTypes()

    /** The codecs the device can offload. */
    val offloadableCodecTypes: List<BluetoothCodecType>
        get() = offloadableCodecs.mapNotNull { it.extendedCodecType }

    /** The codecs the native stack offloads. */
    val offloadedCodecTypes: List<BluetoothCodecType>
        get() = offloadedCodecs().mapNotNull { it.extendedCodecType }

    /** The codecs the native stack offloads, as the native interface expects them. */
    fun offloadedCodecs(): Array<BluetoothCodecConfig> {
        val chosen = storage.getA2dpCodecOffloaded()
        return offloadableCodecs
            .filter { codec ->
                val codecType = codec.extendedCodecType ?: return@filter false
                chosen[codecType.codecId] ?: defaultOffloadedCodecTypes?.contains(codecType) ?: true
            }
            .toTypedArray()
    }

    /**
     * Chooses for every device whether the native stack offloads [codecType]. A stream that plays
     * with [codecType] switches encoder.
     */
    @Synchronized
    fun setOffloaded(codecType: BluetoothCodecType, offloaded: Boolean) {
        require(codecType in offloadableCodecTypes) { "The device cannot offload $codecType" }
        storage.setA2dpCodecOffloaded(codecType, offloaded)
        nativeInterface.setCodecOffloadingPreference(offloadedCodecs())
    }
}

private fun readDefaultOffloadedCodecTypes(): Set<BluetoothCodecType>? {
    val value = SystemProperties.get(DEFAULT_OFFLOADED_CODECS_PROPERTY)
    if (value.isEmpty()) return null
    return value
        .split("-")
        .mapNotNull { capName ->
            val codec = OffloadCapCodecName.fromCapName(capName)
            if (codec == null) {
                Log.w(TAG, "$DEFAULT_OFFLOADED_CODECS_PROPERTY lists unknown codec $capName")
            }
            codec?.let { BluetoothCodecType.createFromType(it.sourceCodecType) }
        }
        .toSet()
}
