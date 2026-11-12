/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.a2dp

import android.bluetooth.BluetoothDevice

/**
 * Receives the codec status of each connected A2DP device, see
 * [A2dpService.registerCodecStatusListener].
 */
interface CodecStatusListener {
    /**
     * Called on connection with the codec status reported so far, and with each codec status the
     * native stack reports while [device] is connected. [previous] is the report before [current],
     * or null on connection and for the first report after it.
     */
    fun onCodecStatusReported(
        device: BluetoothDevice,
        previous: CodecStatusReport?,
        current: CodecStatusReport,
    )

    /** Called when the A2DP connection to [device] closes or fails. */
    fun onDisconnected(device: BluetoothDevice)
}
