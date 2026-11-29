/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality

import android.bluetooth.BluetoothDevice
import java.util.concurrent.ConcurrentHashMap

/**
 * A flow [F] of values [T] for each headset that a caller requested a flow for. [HeadsetFlows]
 * reads the value for a headset only while that headset has a flow, and it locks the entry for that
 * headset while it reads. So a flow never emits a value older than one it emitted.
 */
internal class HeadsetFlows<F : Any, T : Any>(
    private val create: (initialValue: T?) -> F,
    private val emit: F.(T?) -> Unit,
) {
    private val flows = ConcurrentHashMap<BluetoothDevice, F>()

    /** The headsets that have a flow. */
    val headsets: Set<BluetoothDevice>
        get() = flows.keys

    /** Gets the flow for [device], created with the value [read] returns for [device]. */
    fun getOrCreate(device: BluetoothDevice, read: (BluetoothDevice) -> T?): F =
        flows.computeIfAbsent(device) { create(read(it)) }

    /** Emits the value [read] returns for [device] to the flow for [device], when it has one. */
    fun publish(device: BluetoothDevice, read: (BluetoothDevice) -> T?) {
        flows.computeIfPresent(device) { _, flow -> flow.apply { emit(read(device)) } }
    }

    /** Emits to the flow for each headset the value [read] returns for that headset. */
    fun publishEach(read: (BluetoothDevice) -> T?) = flows.keys.forEach { publish(it, read) }
}
