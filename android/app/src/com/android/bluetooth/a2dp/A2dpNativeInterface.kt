/*
 * Copyright (C) 2017 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.android.bluetooth.a2dp

import android.bluetooth.BluetoothCodecConfig
import android.bluetooth.BluetoothCodecType
import android.bluetooth.BluetoothDevice
import com.android.bluetooth.Util
import com.android.bluetooth.audioquality.aidl.EncoderBitrateReading
import com.android.bluetooth.audioquality.aidl.LdacFrameLength
import com.android.bluetooth.audioquality.aidl.LdacFrameRange
import com.android.bluetooth.audioquality.aidl.LdacOffloadLevel
import com.android.bluetooth.audioquality.aidl.LdacPerRateFamily
import com.android.bluetooth.btservice.AdapterService
import com.android.bluetooth.profile.NativeInterface

/** A2DP Native Interface to/from JNI. */
class A2dpNativeInterface(
    private val adapterService: AdapterService,
    nativeCallback: A2dpNativeCallback,
) : NativeInterface<A2dpNativeCallback>(nativeCallback) {
    private var supportedCodecTypes: Array<BluetoothCodecType>? = null

    /**
     * Initializes the native interface.
     *
     * @param maxConnectedAudioDevices maximum number of A2DP Sink devices that can be connected
     *   simultaneously
     * @param codecConfigPriorities an array with the codec configuration priorities to configure.
     */
    fun init(
        maxConnectedAudioDevices: Int,
        codecConfigPriorities: Array<BluetoothCodecConfig>,
        codecConfigOffloading: Array<BluetoothCodecConfig>,
    ) {
        initNative(maxConnectedAudioDevices, codecConfigPriorities, codecConfigOffloading)
    }

    override fun cleanup() {
        cleanupNative()
    }

    /** Returns the list of locally supported codec types. */
    fun getSupportedCodecTypes(): List<BluetoothCodecType> {
        if (supportedCodecTypes == null) {
            supportedCodecTypes = getSupportedCodecTypesNative()
        }
        return supportedCodecTypes?.toList() ?: emptyList()
    }

    /**
     * Initiates A2DP connection to a remote device.
     *
     * @param device the remote device
     * @return true on success, otherwise false.
     */
    fun connectA2dp(device: BluetoothDevice): Boolean {
        return connectA2dpNative(getByteAddress(device))
    }

    /**
     * Disconnects A2DP from a remote device.
     *
     * @param device the remote device
     * @return true on success, otherwise false.
     */
    fun disconnectA2dp(device: BluetoothDevice): Boolean {
        return disconnectA2dpNative(getByteAddress(device))
    }

    /**
     * Sets a connected A2DP remote device to silence mode.
     *
     * @param device the remote device
     * @return true on success, otherwise false.
     */
    fun setSilenceDevice(device: BluetoothDevice, silence: Boolean): Boolean {
        return setSilenceDeviceNative(getByteAddress(device), silence)
    }

    /**
     * Sets a connected A2DP remote device as active.
     *
     * @param device the remote device
     * @return true on success, otherwise false.
     */
    fun setActiveDevice(device: BluetoothDevice?): Boolean {
        return setActiveDeviceNative(getByteAddress(device))
    }

    /**
     * Sets the codec configuration preferences.
     *
     * @param device the remote Bluetooth device
     * @param codecConfigArray an array with the codec configurations to configure.
     * @return true on success, otherwise false.
     */
    fun setCodecConfigPreference(
        device: BluetoothDevice?,
        codecConfigArray: Array<BluetoothCodecConfig>,
    ): Boolean {
        return setCodecConfigPreferenceNative(getByteAddress(device), codecConfigArray)
    }

    /**
     * Replaces the codecs allowed in hardware offload by the native stack, first given to [init]. A
     * stream that plays with an affected codec switches encoder.
     *
     * @param codecConfigOffloading the codecs allowed to offload
     */
    fun setCodecOffloadingPreference(codecConfigOffloading: Array<BluetoothCodecConfig>) {
        setCodecOffloadingPreferenceNative(codecConfigOffloading)
    }

    /**
     * Sets the LDAC bitrate of [device] to Adaptive within [frameRange].
     *
     * @return false when the native stack has no LDAC codec for [device]
     */
    fun setLdacAdaptiveBitrate(
        device: BluetoothDevice,
        frameRange: LdacPerRateFamily<LdacFrameRange>,
    ): Boolean =
        setLdacAdaptiveBitrateNative(
            getByteAddress(device),
            minFrameBytes44_1kHz = frameRange.at44_1kHz.min.bytes,
            maxFrameBytes44_1kHz = frameRange.at44_1kHz.max.bytes,
            minFrameBytes48kHz = frameRange.at48kHz.min.bytes,
            maxFrameBytes48kHz = frameRange.at48kHz.max.bytes,
        )

    /**
     * Sets the LDAC bitrate of [device] to [frameLength] in the software encoder and to
     * [offloadLevel] in hardware offload.
     *
     * @return false when the native stack has no LDAC codec for [device]
     */
    fun setLdacFixedBitrate(
        device: BluetoothDevice,
        frameLength: LdacPerRateFamily<LdacFrameLength>,
        offloadLevel: LdacOffloadLevel,
    ): Boolean =
        setLdacFixedBitrateNative(
            getByteAddress(device),
            frameBytes44_1kHz = frameLength.at44_1kHz.bytes,
            frameBytes48kHz = frameLength.at48kHz.bytes,
            offloadLevel = offloadLevel,
        )

    /**
     * Gets the bitrate the LDAC software encoder runs at for [device], read from the encoder, or
     * why the reading is unavailable.
     */
    fun getLdacEncoderBitrate(device: BluetoothDevice): EncoderBitrateReading =
        getLdacEncoderBitrateNative(getByteAddress(device))

    /**
     * Gets the LDAC bitrate hardware offload encodes at for [device], or why the reading is
     * unavailable.
     */
    fun getLdacOffloadBitrate(device: BluetoothDevice): EncoderBitrateReading =
        getLdacOffloadBitrateNative(getByteAddress(device))

    fun getStoredCodecStatusReport(device: BluetoothDevice): CodecStatusReport? =
        getStoredCodecStatusReportNative(getByteAddress(device))

    private fun getByteAddress(device: BluetoothDevice?): ByteArray {
        if (device == null) {
            return Util.getBytesFromAddress("00:00:00:00:00:00")
        }
        return adapterService.getByteBrEdrAddress(device)
    }

    private external fun initNative(
        maxConnectedAudioDevices: Int,
        codecConfigPriorities: Array<BluetoothCodecConfig>,
        codecConfigOffloading: Array<BluetoothCodecConfig>,
    )

    private external fun cleanupNative()

    private external fun getSupportedCodecTypesNative(): Array<BluetoothCodecType>

    private external fun connectA2dpNative(address: ByteArray): Boolean

    private external fun disconnectA2dpNative(address: ByteArray): Boolean

    private external fun setSilenceDeviceNative(address: ByteArray, silence: Boolean): Boolean

    private external fun setActiveDeviceNative(address: ByteArray): Boolean

    private external fun setCodecConfigPreferenceNative(
        address: ByteArray,
        codecConfigArray: Array<BluetoothCodecConfig>,
    ): Boolean

    private external fun setCodecOffloadingPreferenceNative(
        codecConfigOffloading: Array<BluetoothCodecConfig>
    )

    private external fun setLdacAdaptiveBitrateNative(
        address: ByteArray,
        minFrameBytes44_1kHz: Int,
        maxFrameBytes44_1kHz: Int,
        minFrameBytes48kHz: Int,
        maxFrameBytes48kHz: Int,
    ): Boolean

    private external fun setLdacFixedBitrateNative(
        address: ByteArray,
        frameBytes44_1kHz: Int,
        frameBytes48kHz: Int,
        offloadLevel: LdacOffloadLevel,
    ): Boolean

    private external fun getLdacEncoderBitrateNative(address: ByteArray): EncoderBitrateReading

    private external fun getLdacOffloadBitrateNative(address: ByteArray): EncoderBitrateReading

    private external fun getStoredCodecStatusReportNative(address: ByteArray): CodecStatusReport?

    companion object {
        /**
         * Turns on or off the counting of the send queue readings, which the native stack reports
         * to [A2dpNativeCallback.onSendQueueReading]. The choice holds while the process runs, also
         * while A2DP does not, so it needs no instance.
         */
        @JvmStatic external fun setSendQueueCounting(counting: Boolean)
    }
}
