/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality

import android.bluetooth.BluetoothCodecType
import android.bluetooth.BluetoothDevice
import android.bluetooth.audioquality.AudioQuality
import android.os.IBinder
import android.util.Log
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

    /** The codec the device uses does not have a level with the id. */
    data object UnknownLevel : SetLevelResult

    /** The level was requested from the codec, with [outcome]. */
    data class Requested(val outcome: CodecConfigRequestResult) : SetLevelResult
}

/**
 * Lists and sets the quality levels of the A2DP codec each headset uses. It stores the level set
 * for a headset by its id, per codec, requests it again after every connection and codec change,
 * and emits the quality of each headset on every change, through a flow created for that headset.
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
    fun getQuality(device: BluetoothDevice): AudioQuality? =
        readCodecStatusReport(device)?.toAudioQuality()

    /**
     * Requests the level with the id [levelId] on the codec [device] uses. The level is stored for
     * [device] and the codec unless the device cannot use it or the native stack does not accept
     * the request.
     */
    fun setLevel(device: BluetoothDevice, levelId: String): SetLevelResult {
        val a2dp = adapterService.a2dpService.getOrNull() ?: return SetLevelResult.NotConnected
        val report = a2dp.getCodecStatusReport(device) ?: return SetLevelResult.NotConnected
        val codecType = report.codecType ?: return SetLevelResult.NotConnected
        val level = report.findLevel(levelId) ?: return SetLevelResult.UnknownLevel
        val outcome = a2dp.requestQualityLevel(device, level)
        if (outcome.keepsLevelApplicable) {
            storage.setA2dpChosenQualityLevelId(device, codecType, levelId)
        }
        return SetLevelResult.Requested(outcome)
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
        getQualityFlow(device).publish(current.toAudioQuality())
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
            storage.getA2dpChosenQualityLevelId(device, codecType)?.let(report::findLevel) ?: return
        val outcome = a2dp.requestQualityLevel(device, level)
        Log.i(TAG, "requestChosenLevel: ${level.level.id} of ${codecType.codecName}: $outcome")
    }

    private fun readCodecStatusReport(device: BluetoothDevice): CodecStatusReport? =
        adapterService.a2dpService.getOrNull()?.getCodecStatusReport(device)
}

/** The audio quality this report shows, or null without a codec type. */
private fun CodecStatusReport.toAudioQuality(): AudioQuality? {
    val codecType = codecType ?: return null
    return AudioQuality(
        codecType,
        qualityLevels.sortedBy { it.rank }.map { it.level },
        currentQualityLevelId,
    )
}

private val CodecStatusReport.codecType: BluetoothCodecType?
    get() = codecStatus.codecConfig?.extendedCodecType

private fun CodecStatusReport.findLevel(id: String): CodecQualityLevel? =
    qualityLevels.find { it.level.id == id }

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
