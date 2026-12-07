/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.a2dp

import android.bluetooth.BluetoothCodecConfig
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothProfile.CONNECTION_POLICY_ALLOWED
import android.bluetooth.BluetoothProfile.STATE_CONNECTED
import android.bluetooth.BluetoothProfile.STATE_DISCONNECTED
import android.bluetooth.BluetoothUuid
import android.companion.CompanionDeviceManager
import android.media.AudioManager
import android.os.Looper
import androidx.test.platform.app.InstrumentationRegistry
import com.android.bluetooth.TestLooper
import com.android.bluetooth.TestUtils.mockGetSystemService
import com.android.bluetooth.audioquality.AudioQualityService
import com.android.bluetooth.btservice.ActiveDeviceManager
import com.android.bluetooth.btservice.AdapterService
import com.android.bluetooth.btservice.SilenceDeviceManager
import com.android.bluetooth.storage.BluetoothStorageManager
import java.util.Optional
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.atLeast
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * An [A2dpService] and the [AudioQualityService] listening to it, as the adapter service sets them
 * up, on [adapterService] and [nativeInterface], both mocks, with the device settings in [storage].
 * It drives connections through the callbacks of the native stack and dispatches the messages they
 * post. The native stack accepts every connection and codec config request.
 */
class A2dpConnectionDriver(
    adapterService: AdapterService,
    private val nativeInterface: A2dpNativeInterface,
    storage: BluetoothStorageManager,
) : AutoCloseable {
    private val looper: TestLooper

    val a2dpService: A2dpService

    val audioQualityService: AudioQualityService

    init {
        if (Looper.myLooper() == null) {
            Looper.prepare()
        }
        looper = TestLooper()
        val context = InstrumentationRegistry.getInstrumentation().context
        mockGetSystemService(adapterService, AudioManager::class.java, mock<AudioManager>())
        doReturn(context.resources).whenever(adapterService).resources
        doReturn(true).whenever(adapterService).isA2dpOffloadEnabled
        doReturn(MAX_CONNECTED_AUDIO_DEVICES).whenever(adapterService).maxConnectedAudioDevices
        doReturn(mock<SilenceDeviceManager>()).whenever(adapterService).silenceDeviceManager
        doReturn(BluetoothDevice.BOND_BONDED).whenever(adapterService).getBondState(any())
        doReturn(arrayOf(BluetoothUuid.A2DP_SINK)).whenever(adapterService).getRemoteUuids(any())
        doReturn(CONNECTION_POLICY_ALLOWED)
            .whenever(adapterService)
            .getProfileConnectionPolicy(any(), eq(BluetoothProfile.A2DP))
        doReturn(true).whenever(nativeInterface).connectA2dp(any())
        doReturn(true).whenever(nativeInterface).setCodecConfigPreference(any(), any())
        a2dpService =
            A2dpService(
                adapterService,
                storage,
                nativeInterface,
                mock<ActiveDeviceManager>(),
                context.getSystemService(CompanionDeviceManager::class.java),
                looper.looper,
            )
        a2dpService.isAvailable = true
        audioQualityService =
            AudioQualityService(adapterService, storage, nativeLibraryLoaded = false)
        doReturn(Optional.of(a2dpService)).whenever(adapterService).a2dpService
        a2dpService.registerCodecStatusListener(audioQualityService)
    }

    /**
     * Connects [device], whose codec status the native stack reports as [report] before the
     * connection completes.
     */
    fun connect(device: BluetoothDevice, report: CodecStatusReport) {
        check(a2dpService.connect(device))
        looper.dispatchAll()
        reportCodecStatus(device, report)
        a2dpService.onConnectionStateChangedFromNative(device, STATE_CONNECTED, 0)
        looper.dispatchAll()
        check(a2dpService.getConnectionState(device) == STATE_CONNECTED)
    }

    /** Reports [report] as the codec status of [device]. */
    fun reportCodecStatus(device: BluetoothDevice, report: CodecStatusReport) {
        a2dpService.onCodecConfigChangedFromNative(device, report)
        looper.dispatchAll()
    }

    /**
     * Closes the connection to [device], whose codec status the native stack stores as [stored].
     */
    fun disconnect(device: BluetoothDevice, stored: CodecStatusReport) {
        a2dpService.onConnectionStateChangedFromNative(device, STATE_DISCONNECTED, 0)
        looper.dispatchAll()
        check(a2dpService.getConnectionState(device) == STATE_DISCONNECTED)
        doReturn(stored).whenever(nativeInterface).getStoredCodecStatusReport(device)
    }

    /** The codec configs of each request sent to the native stack for [device], in order. */
    fun findSentCodecConfigRequests(device: BluetoothDevice): List<List<BluetoothCodecConfig>> {
        val captor = argumentCaptor<Array<BluetoothCodecConfig>>()
        verify(nativeInterface, atLeast(0)).setCodecConfigPreference(eq(device), captor.capture())
        return captor.allValues.map { it.toList() }
    }

    override fun close() {
        a2dpService.cleanup()
    }

    private companion object {
        /** More than the tests connect, so no connection replaces another. */
        const val MAX_CONNECTED_AUDIO_DEVICES = 5
    }
}
