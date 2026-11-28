/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.a2dp

import android.bluetooth.BluetoothDevice
import com.android.bluetooth.audioquality.aidl.SendQueueReading

/**
 * Receives the send queue readings of the software encoder, see
 * [A2dpService.registerSendQueueReadingListener].
 */
interface SendQueueReadingListener {
    /**
     * Called with the reading of each window of the stream to [device], and with null once [device]
     * gets no reading any more.
     */
    fun onSendQueueReading(device: BluetoothDevice, reading: SendQueueReading?)

    fun onSendQueueReadingsEndedForEveryHeadset()
}
