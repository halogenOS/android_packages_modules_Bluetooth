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

/** The device default for codecs without a choice: the offloaded codecs, joined by "-". */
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
 * Chooses which offloadable codecs are encoded in hardware offload by the native stack. A codec
 * chosen with [setOffloaded] follows that choice on every device. Any other codec follows
 * [DEFAULT_OFFLOADED_CODECS_PROPERTY], and every codec is offloaded while that property is unset.
 *
 * @param offloadableCodecs the codecs offloadable by the device, as listed by the audio framework
 */
class CodecOffloadChoice(
    private val storage: BluetoothStorageManager,
    private val nativeInterface: A2dpNativeInterface,
    private val offloadableCodecs: List<BluetoothCodecConfig>,
) {
    /** The codecs offloadable by the device. */
    val offloadableCodecTypes: List<BluetoothCodecType> =
        offloadableCodecs.mapNotNull { it.extendedCodecType }

    /** Whether the native stack offloads each codec in [offloadableCodecTypes]. */
    private val offloadedByCodecType: MutableMap<BluetoothCodecType, Boolean> =
        readDefaultOffloadedCodecTypes().let { defaultOffloaded ->
            offloadableCodecTypes.associateWithTo(mutableMapOf()) { codecType ->
                storage.getA2dpCodecOffloaded(codecType)
                    ?: defaultOffloaded?.contains(codecType)
                    ?: true
            }
        }

    /** The codecs offloaded by the native stack. */
    val offloadedCodecTypes: List<BluetoothCodecType>
        @Synchronized get() = offloadableCodecTypes.filter { offloadedByCodecType.getValue(it) }

    /** The codecs offloaded by the native stack, in the form the native interface expects. */
    @Synchronized
    fun offloadedCodecs(): Array<BluetoothCodecConfig> =
        offloadableCodecs
            .filter { codec -> codec.extendedCodecType?.let(offloadedByCodecType::get) == true }
            .toTypedArray()

    /**
     * Chooses for every device whether the native stack offloads [codecType]. A stream that plays
     * with [codecType] switches encoder.
     *
     * @return false when [codecType] is not offloadable by the device
     */
    @Synchronized
    fun setOffloaded(codecType: BluetoothCodecType, offloaded: Boolean): Boolean {
        if (codecType !in offloadedByCodecType) return false
        storage.setA2dpCodecOffloaded(codecType, offloaded)
        offloadedByCodecType[codecType] = offloaded
        nativeInterface.setCodecOffloadingPreference(offloadedCodecs())
        return true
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
                Log.w(TAG, "$DEFAULT_OFFLOADED_CODECS_PROPERTY contains unknown codec $capName")
            }
            codec?.let { BluetoothCodecType.createFromType(it.sourceCodecType) }
        }
        .toSet()
}
