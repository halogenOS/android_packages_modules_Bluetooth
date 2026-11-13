/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality

import android.bluetooth.BluetoothCodecType
import android.bluetooth.BluetoothDevice
import android.bluetooth.audioquality.A2dpHardwareOffload
import android.bluetooth.audioquality.AudioQuality
import android.bluetooth.audioquality.AudioQualityLevel
import android.bluetooth.audioquality.AudioQualityLevel.Bitrate
import android.media.AudioFormat
import android.os.IBinder
import android.util.Log
import com.android.bluetooth.a2dp.A2dpService
import com.android.bluetooth.a2dp.CodecConfigRequestResult
import com.android.bluetooth.a2dp.CodecQualityLevel
import com.android.bluetooth.a2dp.CodecStatusListener
import com.android.bluetooth.a2dp.CodecStatusReport
import com.android.bluetooth.btservice.AdapterService
import com.android.bluetooth.storage.BluetoothStorageManager
import java.util.concurrent.ConcurrentHashMap
import kotlin.jvm.optionals.getOrNull

private const val TAG = "AudioQualityService"

/** Outcome of [AudioQualityService.setLevel]. */
sealed interface SetLevelResult {
    /** The device does not have an A2DP connection with a codec status. */
    data object NotConnected : SetLevelResult

    /** The codec used by the device does not have the level. */
    data object UnknownLevel : SetLevelResult

    /** The level was requested from the codec, with [outcome]. */
    data class Requested(val outcome: CodecConfigRequestResult) : SetLevelResult
}

/** Outcome of [AudioQualityService.requestPcmFormat]. */
sealed interface PcmFormatRequestResult {
    /** The A2DP profile does not run. */
    data object A2dpNotRunning : PcmFormatRequestResult

    /** An app or the developer options set a codec config for the connection, which comes first. */
    data object CodecConfigSetByApp : PcmFormatRequestResult

    /** The format was requested from the codec, with [outcome]. */
    data class Requested(val outcome: CodecConfigRequestResult) : PcmFormatRequestResult
}

/** Outcome of [AudioQualityService.setCodecOffloaded]. */
enum class SetCodecOffloadedResult {
    /**
     * The choice is stored and sent to the native stack, and the audio framework reads the codec of
     * the active device again.
     */
    APPLIED,

    /** The A2DP profile does not run. */
    A2DP_NOT_RUNNING,

    /** The phone cannot encode the codec in hardware offload. */
    NOT_OFFLOADABLE,
}

/**
 * Lists and sets the quality levels of the A2DP codec each headset uses. It stores the level set
 * for a headset by its encoder mode, per codec, requests it again after every connection and codec
 * change, and emits the quality of each headset on every change, through a flow created for that
 * headset. It also sets, for every headset, which codecs the phone encodes in hardware offload.
 */
class AudioQualityService(
    private val adapterService: AdapterService,
    private val storage: BluetoothStorageManager,
) : CodecStatusListener {
    private val flows = ConcurrentHashMap<BluetoothDevice, AudioQualityFlow>()
    private val binder = AudioQualityBinder(adapterService, this)

    fun getBinder(): IBinder = binder

    fun cleanup() {
        binder.cleanup()
        flows.values.forEach(AudioQualityFlow::kill)
    }

    /** Gets the quality of the codec [device] uses, or null without an A2DP codec status. */
    fun getQuality(device: BluetoothDevice): AudioQuality? {
        val a2dp = adapterService.a2dpService.getOrNull() ?: return null
        return a2dp.getCodecStatusReport(device)?.let { readAudioQuality(a2dp, it) }
    }

    /**
     * Requests [level] on the codec used by [device]. The level is stored for [device] and the
     * codec unless the device cannot use it or the native stack returns an error for the request.
     */
    fun setLevel(device: BluetoothDevice, level: AudioQualityLevel): SetLevelResult {
        val a2dp = adapterService.a2dpService.getOrNull() ?: return SetLevelResult.NotConnected
        val report = a2dp.getCodecStatusReport(device) ?: return SetLevelResult.NotConnected
        val codecType = report.codecType ?: return SetLevelResult.NotConnected
        // A level read before a codec change can share its mode with a level of the new codec.
        val codecLevel =
            report.qualityLevels.find { it.level == level } ?: return SetLevelResult.UnknownLevel
        val outcome = a2dp.requestQualityLevel(device, codecLevel)
        if (outcome.keepsLevelApplicable) {
            storage.setA2dpChosenQualityMode(device, codecType, level.qualityMode)
        }
        return SetLevelResult.Requested(outcome)
    }

    /**
     * Requests the sample rate and the PCM encoding of [format] on the codec used by [device], each
     * where the codec offers it, unless an app or the developer options set a codec config for the
     * connection.
     */
    fun requestPcmFormat(device: BluetoothDevice, format: AudioFormat): PcmFormatRequestResult {
        val a2dp =
            adapterService.a2dpService.getOrNull() ?: return PcmFormatRequestResult.A2dpNotRunning
        if (a2dp.isCodecConfigSetByApp(device)) {
            return PcmFormatRequestResult.CodecConfigSetByApp
        }
        return PcmFormatRequestResult.Requested(a2dp.requestPcmFormat(device, format))
    }

    /**
     * Chooses for every headset whether the phone encodes [codecType] in hardware offload, and
     * emits the new quality for every headset.
     */
    fun setCodecOffloaded(
        codecType: BluetoothCodecType,
        offloaded: Boolean,
    ): SetCodecOffloadedResult {
        val a2dp =
            adapterService.a2dpService.getOrNull()
                ?: return SetCodecOffloadedResult.A2DP_NOT_RUNNING
        if (!a2dp.setCodecOffloaded(codecType, offloaded)) {
            return SetCodecOffloadedResult.NOT_OFFLOADABLE
        }
        flows.forEach { (device, flow) -> flow.publish(getQuality(device)) }
        return SetCodecOffloadedResult.APPLIED
    }

    override fun onCodecStatusReported(
        device: BluetoothDevice,
        previous: CodecStatusReport?,
        current: CodecStatusReport,
    ) {
        // The native stack clears the level when the connection closes, and drops a request sent
        // before the selectable codecs include the mandatory codec. So the stored level is
        // requested on connection, when the selectable codecs change, and for a newly negotiated
        // codec.
        if (previous == null || current.isRenegotiatedSince(previous)) {
            requestChosenLevel(device, current)
        }
        getQualityFlow(device)
            .publish(adapterService.a2dpService.getOrNull()?.let { readAudioQuality(it, current) })
    }

    override fun onDisconnected(device: BluetoothDevice) = getQualityFlow(device).publish(null)

    /**
     * Gets the flow that emits the quality of [device]. The first call creates it with the current
     * quality, and every report of [device] waits for that, so the flow never misses a change.
     */
    internal fun getQualityFlow(device: BluetoothDevice): AudioQualityFlow =
        flows.computeIfAbsent(device) { AudioQualityFlow(getQuality(it)) }

    private fun requestChosenLevel(device: BluetoothDevice, report: CodecStatusReport) {
        val a2dp = adapterService.a2dpService.getOrNull() ?: return
        val codecType = report.codecType ?: return
        val level =
            storage.getA2dpChosenQualityMode(device, codecType)?.let(report::findLevel) ?: return
        val outcome = a2dp.requestQualityLevel(device, level)
        Log.i(
            TAG,
            "requestChosenLevel: mode ${level.level.qualityMode} of ${codecType.codecName}: $outcome",
        )
    }

    /** The audio quality shown by [report] from [a2dp], or null without a codec type. */
    private fun readAudioQuality(a2dp: A2dpService, report: CodecStatusReport): AudioQuality? {
        val codecType = report.codecType ?: return null
        val hardwareOffload =
            with(a2dp.codecOffloadChoice) {
                A2dpHardwareOffload(
                    offloadableCodecTypes,
                    offloadedCodecTypes,
                    adapterService.isA2dpOffloadSupported && !adapterService.isA2dpOffloadEnabled,
                )
            }
        return AudioQuality(
            codecType,
            report.qualityLevels.map { it.level }.sortedWith(levelOrder),
            report.currentQualityMode?.let(report::findLevel)?.level,
            hardwareOffload,
        )
    }
}

private val CodecStatusReport.codecType: BluetoothCodecType?
    get() = codecStatus.codecConfig?.extendedCodecType

private fun CodecStatusReport.findLevel(qualityMode: Long): CodecQualityLevel? =
    qualityLevels.find { it.level.qualityMode == qualityMode }

/**
 * Lists levels from the highest fixed bitrate to the lowest, then the variable and then the
 * adaptive bitrate. Codecs number their modes in different directions, so the order comes from the
 * bitrate.
 */
private val levelOrder: Comparator<AudioQualityLevel> =
    compareBy<AudioQualityLevel, Int?>(nullsLast(reverseOrder())) {
            (it.bitrate as? Bitrate.Fixed)?.bitsPerSecond
        }
        .thenBy { it.bitrate is Bitrate.Adaptive }

/** Whether the codec or the selectable codecs of this report differ from those of [previous]. */
private fun CodecStatusReport.isRenegotiatedSince(previous: CodecStatusReport): Boolean =
    codecType != previous.codecType ||
        codecStatus.codecsSelectableCapabilities.toSet() !=
            previous.codecStatus.codecsSelectableCapabilities.toSet()

/** Whether a level requested with this outcome is one the codec runs at now or later. */
private val CodecConfigRequestResult.keepsLevelApplicable: Boolean
    get() =
        when (this) {
            CodecConfigRequestResult.SENT,
            CodecConfigRequestResult.UNCHANGED,
            CodecConfigRequestResult.NOT_READY -> true
            CodecConfigRequestResult.NOT_SELECTABLE,
            CodecConfigRequestResult.REJECTED_BY_STACK,
            CodecConfigRequestResult.NOT_CONNECTED -> false
        }
