/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.a2dp

import android.bluetooth.BluetoothCodecStatus
import android.bluetooth.BluetoothDevice
import android.util.Log
import com.android.internal.annotations.GuardedBy
import java.util.function.Consumer
import java.util.function.Function

private const val TAG = "CodecConfigRequestQueue"

/** What a codec config request sets. A waiting request replaces the waiting one of its kind. */
internal enum class CodecConfigRequestKind {
    /** A codec config set by an app or the developer options. */
    APP_CODEC_CONFIG,

    /** The codec priorities that enable or disable the optional codecs. */
    OPTIONAL_CODECS,

    /** The codec priorities that switch to or from the low latency codec. */
    LOW_LATENCY_CODEC,

    /** A quality level of the running codec. */
    QUALITY_LEVEL,

    /** The PCM format of the running codec. */
    PCM_FORMAT,
}

/**
 * A codec config request of [kind]. [send] builds the request from a codec status of the device
 * and sends it to the native stack. When the request waited for a codec report,
 * [onDeferredOutcome] gets the outcome of [send], or NOT_CONNECTED when the device disconnected
 * first.
 */
internal class CodecConfigRequest(
    val kind: CodecConfigRequestKind,
    val send: Function<BluetoothCodecStatus, CodecConfigRequestResult>,
    val onDeferredOutcome: Consumer<CodecConfigRequestResult>?,
)

/**
 * Sends the codec config requests for each device to the native stack one at a time. The native
 * stack stores one reconfiguration per device, and a codec status read before its next report
 * shows the codec config from before the request. So a request made while one is in flight waits
 * for the next codec report of the device and is built from that report.
 */
internal class CodecConfigRequestQueue {
    private val lock = Any()

    /**
     * The devices with a request in flight, each with the requests waiting for its next codec
     * report, in the order they were made.
     */
    @GuardedBy("lock")
    private val requestsWaitingForReport =
        HashMap<BluetoothDevice, LinkedHashMap<CodecConfigRequestKind, CodecConfigRequest>>()

    /**
     * Sends [request] built from [codecStatus], the latest codec status of [device]. Returns
     * WAITING_FOR_REPORT while another request for [device] is in flight.
     */
    fun submit(
        device: BluetoothDevice,
        codecStatus: BluetoothCodecStatus,
        request: CodecConfigRequest,
    ): CodecConfigRequestResult {
        synchronized(lock) {
            val waiting = requestsWaitingForReport[device]
            if (waiting != null) {
                waiting[request.kind] = request
                return CodecConfigRequestResult.WAITING_FOR_REPORT
            }
            // In flight before the send, so a report that arrives during the send ends the wait.
            requestsWaitingForReport[device] = LinkedHashMap()
        }
        return sendInTurn(device, codecStatus, request)
    }

    /** Sends the first request waiting for this report, built from [codecStatus]. */
    fun onCodecStatusReported(device: BluetoothDevice, codecStatus: BluetoothCodecStatus) {
        val next = synchronized(lock) { takeNextWaiting(device) } ?: return
        deliver(device, next, sendInTurn(device, codecStatus, next))
    }

    fun onDisconnected(device: BluetoothDevice) {
        val dropped = synchronized(lock) { requestsWaitingForReport.remove(device) } ?: return
        dropped.values.forEach { deliver(device, it, CodecConfigRequestResult.NOT_CONNECTED) }
    }

    /**
     * Sends [request] outside the lock, since the native stack can block the call. When the
     * request leaves nothing in flight, the next waiting request is sent, built from the same
     * [codecStatus], which no report has replaced.
     */
    private fun sendInTurn(
        device: BluetoothDevice,
        codecStatus: BluetoothCodecStatus,
        request: CodecConfigRequest,
    ): CodecConfigRequestResult {
        val outcome = request.send.apply(codecStatus)
        if (outcome != CodecConfigRequestResult.SENT) {
            synchronized(lock) { takeNextWaiting(device) }
                ?.let { next -> deliver(device, next, sendInTurn(device, codecStatus, next)) }
        }
        return outcome
    }

    /**
     * Removes and returns the first request waiting for a report of [device], which is then in
     * flight. Removes [device] from the devices with a request in flight when no request waits.
     */
    @GuardedBy("lock")
    private fun takeNextWaiting(device: BluetoothDevice): CodecConfigRequest? {
        val waiting = requestsWaitingForReport[device] ?: return null
        val next = waiting.values.firstOrNull()
        if (next == null) {
            requestsWaitingForReport.remove(device)
            return null
        }
        waiting.remove(next.kind)
        return next
    }

    private fun deliver(
        device: BluetoothDevice,
        request: CodecConfigRequest,
        outcome: CodecConfigRequestResult,
    ) {
        Log.i(TAG, "${request.kind} request for $device after waiting for a report: $outcome")
        request.onDeferredOutcome?.accept(outcome)
    }
}
