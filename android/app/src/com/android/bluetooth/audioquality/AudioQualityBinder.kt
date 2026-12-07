/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality

import android.Manifest.permission.BLUETOOTH_CONNECT
import android.Manifest.permission.BLUETOOTH_PRIVILEGED
import android.annotation.RequiresPermission
import android.bluetooth.BluetoothCodecType
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothStatusCodes
import android.content.AttributionSource
import android.content.Context
import android.media.AudioFormat
import android.os.RemoteException
import android.util.Log
import com.android.bluetooth.Util
import com.android.bluetooth.Util.callerIsSystemOrActiveOrManagedUser
import com.android.bluetooth.a2dp.A2dpNativeInterface
import com.android.bluetooth.a2dp.CodecConfigRequestResult
import com.android.bluetooth.audioquality.aidl.AudioQuality
import com.android.bluetooth.audioquality.aidl.AudioQualityLevel
import com.android.bluetooth.audioquality.aidl.IAudioQuality
import com.android.bluetooth.audioquality.aidl.IAudioQualityFlow
import com.android.bluetooth.audioquality.aidl.IEncoderBitrateFlow
import com.android.bluetooth.audioquality.aidl.IPcmFormatRequestCallback
import com.android.bluetooth.audioquality.aidl.ISendQueueFlow
import com.android.bluetooth.audioquality.aidl.LdacBitrate
import com.android.internal.annotations.GuardedBy
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "AudioQualityBinder"

/** Outcome of the caller check of a call to [AudioQualityBinder]. */
private enum class CallerCheck {
    ALLOWED,
    NOT_ALLOWED_FOR_USER,
    MISSING_CONNECT_PERMISSION,
}

/**
 * Binder of [AudioQualityBinderService]. Each call checks the caller, then calls the
 * [AudioQualityService] attached by the running Bluetooth stack. The flows for each headset last as
 * long as the binder, so a flow collected while the stack is off emits once the stack runs.
 */
internal class AudioQualityBinder(private val context: Context) : IAudioQuality.Stub() {
    /** The service of the running Bluetooth stack, or null while the stack is off. */
    @Volatile private var service: AudioQualityService? = null

    val qualityFlows = HeadsetFlows(::AudioQualityFlow, AudioQualityFlow::publish)

    val encoderBitrateFlows = HeadsetFlows(::EncoderBitrateFlow, EncoderBitrateFlow::publish)

    /** The send queue flow for each headset a caller got one for. */
    val sendQueueFlows = ConcurrentHashMap<BluetoothDevice, SendQueueFlow>()

    /** Whether a collector collects a send queue flow, so the native stack counts the readings. */
    @GuardedBy("sendQueueFlows") private var countsSendQueue = false

    /**
     * Makes every call go to [service], the service of the Bluetooth stack that starts. The
     * process loads the native library with the first stack, so the counting state collectors set
     * before reaches the native stack only now.
     */
    fun attach(service: AudioQualityService) {
        this.service = service
        qualityFlows.publishEach(service::getQuality)
        encoderBitrateFlows.publishEach(service::getEncoderBitrate)
        synchronized(sendQueueFlows) { applySendQueueCounting() }
    }

    /** Ends the calls to the service of the Bluetooth stack that stops. Every flow emits null. */
    fun detach() {
        service = null
        qualityFlows.publishEach { null }
        encoderBitrateFlows.publishEach { null }
        endSendQueueReadings()
    }

    /** Emits null to every send queue flow, as no headset gets a reading any more. */
    fun endSendQueueReadings() = sendQueueFlows.values.forEach { it.publish(null) }

    /** Has the native stack count while a collector collects any send queue flow. */
    private fun updateSendQueueCounting() {
        synchronized(sendQueueFlows) {
            val counting = sendQueueFlows.values.any { it.isCollected }
            if (counting == countsSendQueue) return
            countsSendQueue = counting
            applySendQueueCounting()
        }
    }

    /** Hands [countsSendQueue] to the native stack, once the attached stack loaded its library. */
    @GuardedBy("sendQueueFlows")
    private fun applySendQueueCounting() {
        if (service?.nativeLibraryLoaded == true) {
            A2dpNativeInterface.setSendQueueCounting(countsSendQueue)
        }
    }

    /**
     * Checks the caller. A caller without [BLUETOOTH_PRIVILEGED] gets a [SecurityException]. The
     * permission helpers log every caller they do not allow.
     */
    @RequiresPermission(allOf = [BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED])
    private fun checkCaller(source: AttributionSource, method: String): CallerCheck {
        if (!context.callerIsSystemOrActiveOrManagedUser(TAG, method)) {
            return CallerCheck.NOT_ALLOWED_FOR_USER
        }
        if (!Util.enforceConnectPermissionForDataDelivery(context, source, TAG, method)) {
            return CallerCheck.MISSING_CONNECT_PERMISSION
        }
        context.enforceCallingOrSelfPermission(BLUETOOTH_PRIVILEGED, null)
        return CallerCheck.ALLOWED
    }

    /**
     * Returns the status code that [call] returns from the service of the running stack, for a
     * caller the check allows. Returns the status code of the rejection for any other caller.
     */
    @RequiresPermission(allOf = [BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED])
    private inline fun callIfAllowed(
        source: AttributionSource,
        method: String,
        call: AudioQualityService.() -> Int,
    ): Int =
        when (checkCaller(source, method)) {
            CallerCheck.ALLOWED ->
                service?.call() ?: BluetoothStatusCodes.ERROR_BLUETOOTH_NOT_ENABLED
            CallerCheck.NOT_ALLOWED_FOR_USER -> BluetoothStatusCodes.ERROR_BLUETOOTH_NOT_ALLOWED
            CallerCheck.MISSING_CONNECT_PERMISSION ->
                BluetoothStatusCodes.ERROR_MISSING_BLUETOOTH_CONNECT_PERMISSION
        }

    /** Returns what [read] returns for a caller the check allows, and null for any other caller. */
    @RequiresPermission(allOf = [BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED])
    private inline fun <T : Any> readIfAllowed(
        source: AttributionSource,
        method: String,
        read: () -> T?,
    ): T? = if (checkCaller(source, method) == CallerCheck.ALLOWED) read() else null

    @RequiresPermission(allOf = [BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED])
    override fun getQuality(device: BluetoothDevice, source: AttributionSource): AudioQuality? =
        readIfAllowed(source, "getQuality") { service?.getQuality(device) }

    @RequiresPermission(allOf = [BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED])
    override fun setCodec(
        device: BluetoothDevice,
        codecType: BluetoothCodecType?,
        source: AttributionSource,
    ): Int = callIfAllowed(source, "setCodec") { setCodec(device, codecType).toStatusCode() }

    @RequiresPermission(allOf = [BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED])
    override fun setLevel(
        device: BluetoothDevice,
        level: AudioQualityLevel,
        source: AttributionSource,
    ): Int = callIfAllowed(source, "setLevel") { setLevel(device, level).toStatusCode() }

    @RequiresPermission(allOf = [BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED])
    override fun setLdacBitrate(
        device: BluetoothDevice,
        bitrate: LdacBitrate,
        source: AttributionSource,
    ): Int =
        callIfAllowed(source, "setLdacBitrate") { setLdacBitrate(device, bitrate).toStatusCode() }

    @RequiresPermission(allOf = [BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED])
    override fun setCodecOffloaded(
        codecType: BluetoothCodecType,
        offloaded: Boolean,
        source: AttributionSource,
    ): Int =
        callIfAllowed(source, "setCodecOffloaded") {
            setCodecOffloaded(codecType, offloaded).toStatusCode()
        }

    @RequiresPermission(allOf = [BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED])
    override fun requestPcmFormat(
        device: BluetoothDevice,
        format: AudioFormat,
        callback: IPcmFormatRequestCallback,
        source: AttributionSource,
    ): Int =
        callIfAllowed(source, "requestPcmFormat") {
            requestPcmFormat(device, format) { callback.reportDone() }.toStatusCode()
        }

    @RequiresPermission(allOf = [BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED])
    override fun getQualityFlow(
        device: BluetoothDevice,
        source: AttributionSource,
    ): IAudioQualityFlow? =
        readIfAllowed(source, "getQualityFlow") {
            qualityFlows.getOrCreate(device) { service?.getQuality(it) }
        }

    @RequiresPermission(allOf = [BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED])
    override fun getEncoderBitrateFlow(
        device: BluetoothDevice,
        source: AttributionSource,
    ): IEncoderBitrateFlow? =
        readIfAllowed(source, "getEncoderBitrateFlow") {
            encoderBitrateFlows.getOrCreate(device) { service?.getEncoderBitrate(it) }
        }

    @RequiresPermission(allOf = [BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED])
    override fun getSendQueueFlow(
        device: BluetoothDevice,
        source: AttributionSource,
    ): ISendQueueFlow? =
        readIfAllowed(source, "getSendQueueFlow") {
            sendQueueFlows.computeIfAbsent(device) { SendQueueFlow(::updateSendQueueCounting) }
        }
}

/** Tells this callback that the request is done. A caller that died needs no call. */
private fun IPcmFormatRequestCallback.reportDone() {
    try {
        onRequestDone()
    } catch (e: RemoteException) {
        Log.w(TAG, "The caller of a PCM format request died", e)
    }
}

private fun SetCodecResult.toStatusCode(): Int =
    when (this) {
        SetCodecResult.CHOSEN -> BluetoothStatusCodes.SUCCESS
        SetCodecResult.NO_CODEC_STATUS -> BluetoothStatusCodes.ERROR_PROFILE_NOT_CONNECTED
        SetCodecResult.NOT_SHARED -> BluetoothStatusCodes.ERROR_BAD_PARAMETERS
    }

private fun SetLevelResult.toStatusCode(): Int =
    when (this) {
        SetLevelResult.NoCodecStatus -> BluetoothStatusCodes.ERROR_PROFILE_NOT_CONNECTED
        SetLevelResult.UnknownLevel -> BluetoothStatusCodes.ERROR_BAD_PARAMETERS
        is SetLevelResult.Requested ->
            when (outcome) {
                CodecConfigRequestResult.SENT,
                CodecConfigRequestResult.WAITING_FOR_REPORT,
                CodecConfigRequestResult.UNCHANGED,
                // A level requested during the codec negotiation stays stored and applies later.
                CodecConfigRequestResult.NOT_READY -> BluetoothStatusCodes.SUCCESS
                CodecConfigRequestResult.NOT_CONNECTED ->
                    BluetoothStatusCodes.ERROR_PROFILE_NOT_CONNECTED
                CodecConfigRequestResult.NOT_SELECTABLE ->
                    BluetoothStatusCodes.ERROR_REMOTE_OPERATION_NOT_SUPPORTED
                CodecConfigRequestResult.REJECTED_BY_STACK -> BluetoothStatusCodes.ERROR_UNKNOWN
            }
        SetLevelResult.StoredForNextConnection -> BluetoothStatusCodes.SUCCESS
    }

private fun SetLdacBitrateResult.toStatusCode(): Int =
    when (this) {
        SetLdacBitrateResult.APPLIED,
        SetLdacBitrateResult.STORED_FOR_NEXT_CONNECTION -> BluetoothStatusCodes.SUCCESS
        SetLdacBitrateResult.STORED_NOT_APPLIED,
        SetLdacBitrateResult.NOT_USING_LDAC -> BluetoothStatusCodes.ERROR_PROFILE_NOT_CONNECTED
        SetLdacBitrateResult.OUTSIDE_SCALE -> BluetoothStatusCodes.ERROR_BAD_PARAMETERS
    }

private fun PcmFormatRequestResult.toStatusCode(): Int =
    when (this) {
        PcmFormatRequestResult.A2dpNotRunning ->
            BluetoothStatusCodes.ERROR_PROFILE_SERVICE_NOT_BOUND
        PcmFormatRequestResult.CodecConfigSetByApp ->
            BluetoothStatusCodes.ERROR_ANOTHER_ACTIVE_REQUEST
        is PcmFormatRequestResult.Requested ->
            when (outcome) {
                CodecConfigRequestResult.SENT,
                CodecConfigRequestResult.WAITING_FOR_REPORT -> BluetoothStatusCodes.SUCCESS
                CodecConfigRequestResult.UNCHANGED ->
                    BluetoothStatusCodes.ERROR_ALREADY_IN_TARGET_STATE
                CodecConfigRequestResult.NOT_READY,
                CodecConfigRequestResult.NOT_CONNECTED ->
                    BluetoothStatusCodes.ERROR_PROFILE_NOT_CONNECTED
                CodecConfigRequestResult.NOT_SELECTABLE ->
                    BluetoothStatusCodes.ERROR_REMOTE_OPERATION_NOT_SUPPORTED
                CodecConfigRequestResult.REJECTED_BY_STACK -> BluetoothStatusCodes.ERROR_UNKNOWN
            }
    }

private fun SetCodecOffloadedResult.toStatusCode(): Int =
    when (this) {
        SetCodecOffloadedResult.APPLIED -> BluetoothStatusCodes.SUCCESS
        SetCodecOffloadedResult.A2DP_NOT_RUNNING ->
            BluetoothStatusCodes.ERROR_PROFILE_SERVICE_NOT_BOUND
        SetCodecOffloadedResult.NOT_OFFLOADABLE -> BluetoothStatusCodes.ERROR_BAD_PARAMETERS
    }
