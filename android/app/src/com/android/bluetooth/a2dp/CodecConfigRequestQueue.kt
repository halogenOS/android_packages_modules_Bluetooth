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

    /**
     * The codec priorities that put the codec chosen for the device on top, or that restore the
     * default codec priorities.
     */
    CHOSEN_CODEC,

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
 * first. [onDone] runs once a request that [CodecConfigRequestQueue.submit] returned SENT or
 * WAITING_FOR_REPORT for is done: after the codec report that follows the request the native stack
 * accepted, or when the request ends without such a report.
 */
internal class CodecConfigRequest
@JvmOverloads
constructor(
    val kind: CodecConfigRequestKind,
    val send: Function<BluetoothCodecStatus, CodecConfigRequestResult>,
    val onDeferredOutcome: Consumer<CodecConfigRequestResult>?,
    val onDone: Runnable? = null,
)

/**
 * The request of a device in flight, and the requests waiting for the next codec report of the
 * device, in the order of the latest request of each kind.
 */
private class DeviceRequests(var inFlight: CodecConfigRequest) {
    /** Whether the native stack accepted [inFlight], whose codec report then ends it. */
    var isInFlightSent = false

    val waiting = LinkedHashMap<CodecConfigRequestKind, CodecConfigRequest>()
}

/**
 * Sends the codec config requests for each device to the native stack one at a time. The native
 * stack stores one reconfiguration per device, and a codec status read before its next report
 * shows the codec config from before the request. So a request made while one is in flight waits
 * for the next codec report of the device and is built from that report.
 */
internal class CodecConfigRequestQueue {
    private val lock = Any()

    @GuardedBy("lock") private val requestsByDevice = HashMap<BluetoothDevice, DeviceRequests>()

    /**
     * Sends [request] built from [codecStatus], the latest codec status of [device]. Returns
     * WAITING_FOR_REPORT while another request for [device] is in flight. A waiting request of the
     * same kind is done then, replaced by [request], which waits behind the other waiting requests.
     */
    fun submit(
        device: BluetoothDevice,
        codecStatus: BluetoothCodecStatus,
        request: CodecConfigRequest,
    ): CodecConfigRequestResult {
        var replaced: CodecConfigRequest? = null
        val waits =
            synchronized(lock) {
                val requests = requestsByDevice[device]
                if (requests == null) {
                    // In flight before the send, so a report that arrives during the send ends it.
                    requestsByDevice[device] = DeviceRequests(inFlight = request)
                } else {
                    replaced = requests.waiting.remove(request.kind)
                    requests.waiting[request.kind] = request
                }
                requests != null
            }
        if (!waits) {
            return sendInTurn(device, codecStatus, request)
        }
        replaced?.onDone?.run()
        return CodecConfigRequestResult.WAITING_FOR_REPORT
    }

    /**
     * Ends the request in flight, whose report this is, and sends the first request waiting for
     * this report, built from [codecStatus].
     */
    fun onCodecStatusReported(device: BluetoothDevice, codecStatus: BluetoothCodecStatus) {
        var reported: CodecConfigRequest? = null
        val next =
            synchronized(lock) {
                val requests = requestsByDevice[device] ?: return
                if (requests.isInFlightSent) {
                    reported = requests.inFlight
                }
                takeNextInFlight(device, requests)
            }
        reported?.onDone?.run()
        next?.let { deliver(device, it, sendInTurn(device, codecStatus, it)) }
    }

    fun onDisconnected(device: BluetoothDevice) {
        val dropped = synchronized(lock) { requestsByDevice.remove(device) } ?: return
        if (dropped.isInFlightSent) {
            dropped.inFlight.onDone?.run()
        }
        dropped.waiting.values.forEach {
            deliver(device, it, CodecConfigRequestResult.NOT_CONNECTED)
        }
    }

    /**
     * Sends [request] outside the lock, since the native stack can block the call. When the
     * request leaves nothing in flight, the next waiting request is sent, built from the same
     * [codecStatus], which no report has replaced. A request that the native stack accepted after
     * a report or a disconnection ended its turn is done at once.
     */
    private fun sendInTurn(
        device: BluetoothDevice,
        codecStatus: BluetoothCodecStatus,
        request: CodecConfigRequest,
    ): CodecConfigRequestResult {
        val outcome = request.send.apply(codecStatus)
        val isSent = outcome == CodecConfigRequestResult.SENT
        var isTurnOver = false
        val next =
            synchronized(lock) {
                val requests = requestsByDevice[device]
                if (requests == null || requests.inFlight !== request) {
                    isTurnOver = true
                    null
                } else if (isSent) {
                    requests.isInFlightSent = true
                    null
                } else {
                    takeNextInFlight(device, requests)
                }
            }
        if (isSent && isTurnOver) {
            request.onDone?.run()
        }
        next?.let { deliver(device, it, sendInTurn(device, codecStatus, it)) }
        return outcome
    }

    /**
     * Makes the first request waiting for a report of [device] the request in flight and returns
     * it. Removes [device] from the devices with a request in flight when no request waits.
     */
    @GuardedBy("lock")
    private fun takeNextInFlight(
        device: BluetoothDevice,
        requests: DeviceRequests,
    ): CodecConfigRequest? {
        val next = requests.waiting.values.firstOrNull()
        if (next == null) {
            requestsByDevice.remove(device)
            return null
        }
        requests.waiting.remove(next.kind)
        requests.inFlight = next
        requests.isInFlightSent = false
        return next
    }

    /** Hands [outcome] to [request], which waited for a report, and ends it unless it is sent. */
    private fun deliver(
        device: BluetoothDevice,
        request: CodecConfigRequest,
        outcome: CodecConfigRequestResult,
    ) {
        Log.i(TAG, "${request.kind} request for $device after waiting for a report: $outcome")
        request.onDeferredOutcome?.accept(outcome)
        if (outcome != CodecConfigRequestResult.SENT) {
            request.onDone?.run()
        }
    }
}
