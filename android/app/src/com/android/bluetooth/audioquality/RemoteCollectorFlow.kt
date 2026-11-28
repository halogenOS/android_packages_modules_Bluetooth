/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality

import android.os.IInterface
import android.os.RemoteCallbackList
import android.os.RemoteException
import android.util.Log

private const val TAG = "RemoteCollectorFlow"

/**
 * A value for one headset, emitted to binder collectors through [emit]. Each collector receives the
 * latest value first, then every change. [onCollectorsChanged] runs after a collector starts,
 * cancels or dies.
 *
 * [collect], [cancel] and [publish] lock the collector list. So a collector never receives a value
 * older than one it already received, and receives nothing once [cancel] ran.
 */
internal class RemoteCollectorFlow<C : IInterface, T : Any>(
    initialValue: T?,
    private val emit: C.(T?) -> Unit,
    private val onCollectorsChanged: () -> Unit = {},
) {
    private val collectors =
        object : RemoteCallbackList<C>() {
            override fun onCallbackDied(callback: C) = onCollectorsChanged()
        }

    /** Only read and written while [collectors] is locked. */
    private var value = initialValue

    /** Whether a collector collects this flow. */
    val isCollected: Boolean
        get() = collectors.registeredCallbackCount > 0

    fun collect(collector: C) {
        synchronized(collectors) {
            if (collectors.register(collector)) {
                collector.send(value)
            } else {
                Log.w(TAG, "collect: the list did not add the collector")
            }
        }
        onCollectorsChanged()
    }

    fun cancel(collector: C) {
        synchronized(collectors) {
            if (!collectors.unregister(collector)) {
                Log.w(TAG, "cancel: the collector does not collect")
            }
        }
        onCollectorsChanged()
    }

    /** Emits [newValue] to every collector, unless it equals the latest value. */
    fun publish(newValue: T?) {
        synchronized(collectors) {
            if (newValue == value) return
            value = newValue
            collectors.forEachRegistered { it.send(newValue) }
        }
    }

    private fun C.send(value: T?) {
        try {
            emit(value)
        } catch (e: RemoteException) {
            // The process that runs the collector died. The callback list removes dead collectors
            // by itself.
            Log.w(TAG, "Could not emit to a collector", e)
        }
    }
}

private inline fun <E : IInterface> RemoteCallbackList<E>.forEachRegistered(action: (E) -> Unit) {
    val count = beginBroadcast()
    try {
        repeat(count) { index -> action(getBroadcastItem(index)) }
    } finally {
        finishBroadcast()
    }
}
