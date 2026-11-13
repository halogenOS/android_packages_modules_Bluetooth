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
import android.bluetooth.audioquality.AudioQuality
import android.bluetooth.audioquality.AudioQualityLevel
import android.bluetooth.audioquality.IAudioQuality
import android.bluetooth.audioquality.IAudioQualityFlow
import android.content.AttributionSource
import android.content.Context
import com.android.bluetooth.Util
import com.android.bluetooth.Util.callerIsSystemOrActiveOrManagedUser
import com.android.bluetooth.a2dp.CodecConfigRequestResult

private const val TAG = "AudioQualityBinder"

/** Outcome of the caller check of a call to [AudioQualityBinder]. */
private enum class CallerCheck {
    ALLOWED,
    NOT_ALLOWED_FOR_USER,
    MISSING_CONNECT_PERMISSION,
}

/** Binder of [AudioQualityService]. Each call checks the caller, then calls the service. */
internal class AudioQualityBinder(private val context: Context, service: AudioQualityService) :
    IAudioQuality.Stub() {
    @Volatile private var service: AudioQualityService? = service

    fun cleanup() {
        service = null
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

    @RequiresPermission(allOf = [BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED])
    override fun getQuality(device: BluetoothDevice, source: AttributionSource): AudioQuality? =
        when (checkCaller(source, "getQuality")) {
            CallerCheck.ALLOWED -> service?.getQuality(device)
            CallerCheck.NOT_ALLOWED_FOR_USER,
            CallerCheck.MISSING_CONNECT_PERMISSION -> null
        }

    @RequiresPermission(allOf = [BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED])
    override fun setLevel(
        device: BluetoothDevice,
        level: AudioQualityLevel,
        source: AttributionSource,
    ): Int =
        when (checkCaller(source, "setLevel")) {
            CallerCheck.ALLOWED ->
                service?.setLevel(device, level)?.toStatusCode()
                    ?: BluetoothStatusCodes.ERROR_BLUETOOTH_NOT_ENABLED
            CallerCheck.NOT_ALLOWED_FOR_USER -> BluetoothStatusCodes.ERROR_BLUETOOTH_NOT_ALLOWED
            CallerCheck.MISSING_CONNECT_PERMISSION ->
                BluetoothStatusCodes.ERROR_MISSING_BLUETOOTH_CONNECT_PERMISSION
        }

    @RequiresPermission(allOf = [BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED])
    override fun setCodecOffloaded(
        codecType: BluetoothCodecType,
        offloaded: Boolean,
        source: AttributionSource,
    ): Int =
        when (checkCaller(source, "setCodecOffloaded")) {
            CallerCheck.ALLOWED ->
                service?.setCodecOffloaded(codecType, offloaded)?.toStatusCode()
                    ?: BluetoothStatusCodes.ERROR_BLUETOOTH_NOT_ENABLED
            CallerCheck.NOT_ALLOWED_FOR_USER -> BluetoothStatusCodes.ERROR_BLUETOOTH_NOT_ALLOWED
            CallerCheck.MISSING_CONNECT_PERMISSION ->
                BluetoothStatusCodes.ERROR_MISSING_BLUETOOTH_CONNECT_PERMISSION
        }

    @RequiresPermission(allOf = [BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED])
    override fun getQualityFlow(
        device: BluetoothDevice,
        source: AttributionSource,
    ): IAudioQualityFlow? =
        when (checkCaller(source, "getQualityFlow")) {
            CallerCheck.ALLOWED -> service?.getQualityFlow(device)
            CallerCheck.NOT_ALLOWED_FOR_USER,
            CallerCheck.MISSING_CONNECT_PERMISSION -> null
        }
}

private fun SetLevelResult.toStatusCode(): Int =
    when (this) {
        SetLevelResult.NotConnected -> BluetoothStatusCodes.ERROR_PROFILE_NOT_CONNECTED
        SetLevelResult.UnknownLevel -> BluetoothStatusCodes.ERROR_BAD_PARAMETERS
        is SetLevelResult.Requested ->
            when (outcome) {
                CodecConfigRequestResult.SENT,
                CodecConfigRequestResult.UNCHANGED,
                CodecConfigRequestResult.NOT_READY -> BluetoothStatusCodes.SUCCESS
                CodecConfigRequestResult.NOT_SELECTABLE ->
                    BluetoothStatusCodes.ERROR_REMOTE_OPERATION_NOT_SUPPORTED
                CodecConfigRequestResult.REJECTED_BY_STACK -> BluetoothStatusCodes.ERROR_UNKNOWN
                CodecConfigRequestResult.NOT_CONNECTED ->
                    BluetoothStatusCodes.ERROR_PROFILE_NOT_CONNECTED
            }
    }

private fun SetCodecOffloadedResult.toStatusCode(): Int =
    when (this) {
        SetCodecOffloadedResult.APPLIED -> BluetoothStatusCodes.SUCCESS
        SetCodecOffloadedResult.A2DP_NOT_RUNNING ->
            BluetoothStatusCodes.ERROR_PROFILE_SERVICE_NOT_BOUND
        SetCodecOffloadedResult.NOT_OFFLOADABLE -> BluetoothStatusCodes.ERROR_BAD_PARAMETERS
    }
