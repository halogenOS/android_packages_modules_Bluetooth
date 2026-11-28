/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality

import com.android.bluetooth.audioquality.aidl.ISendQueueCollector
import com.android.bluetooth.audioquality.aidl.ISendQueueFlow
import com.android.bluetooth.audioquality.aidl.SendQueueReading

/**
 * The send queue readings for one headset, emitted to binder collectors. Each collector receives
 * the latest reading or null first, then each new reading, see [RemoteCollectorFlow].
 * [onCollectorsChanged] runs after a collector starts, cancels or dies.
 */
internal class SendQueueFlow(onCollectorsChanged: () -> Unit) : ISendQueueFlow.Stub() {
    private val flow =
        RemoteCollectorFlow<ISendQueueCollector, SendQueueReading>(
            initialValue = null,
            emit = ISendQueueCollector::emit,
            onCollectorsChanged = onCollectorsChanged,
        )

    /** Whether a collector collects this flow. */
    val isCollected: Boolean
        get() = flow.isCollected

    override fun collect(collector: ISendQueueCollector) = flow.collect(collector)

    override fun cancel(collector: ISendQueueCollector) = flow.cancel(collector)

    /** Emits [reading] to every collector, unless it equals the latest reading. */
    fun publish(reading: SendQueueReading?) = flow.publish(reading)
}
