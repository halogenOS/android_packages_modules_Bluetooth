/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality

import android.bluetooth.audioquality.AudioQuality
import android.bluetooth.audioquality.IAudioQualityCollector
import android.bluetooth.audioquality.IAudioQualityFlow
import android.os.IInterface
import android.os.RemoteCallbackList
import android.os.RemoteException
import android.util.Log

private const val TAG = "AudioQualityFlow"

/**
 * The audio quality of one headset, emitted to binder collectors. Each collector receives the
 * current quality first, then every change.
 *
 * [collect], [cancel] and [publish] lock the collector list. So a collector never receives a
 * quality older than one it already received, and receives nothing once [cancel] ran.
 */
internal class AudioQualityFlow(initialQuality: AudioQuality?) : IAudioQualityFlow.Stub() {
    private val collectors = RemoteCallbackList<IAudioQualityCollector>()

    /** Only read and written while [collectors] is locked. */
    private var quality = initialQuality

    override fun collect(collector: IAudioQualityCollector) {
        synchronized(collectors) {
            if (collectors.register(collector)) {
                collector.send(quality)
            } else {
                Log.w(TAG, "collect: the list did not add the collector")
            }
        }
    }

    override fun cancel(collector: IAudioQualityCollector) {
        synchronized(collectors) {
            if (!collectors.unregister(collector)) {
                Log.w(TAG, "cancel: the collector does not collect")
            }
        }
    }

    /** Emits [newQuality] to every collector, unless it equals the current quality. */
    fun publish(newQuality: AudioQuality?) {
        synchronized(collectors) {
            if (newQuality == quality) return
            quality = newQuality
            collectors.forEachRegistered { it.send(newQuality) }
        }
    }

    fun kill() = collectors.kill()
}

private inline fun <E : IInterface> RemoteCallbackList<E>.forEachRegistered(action: (E) -> Unit) {
    val count = beginBroadcast()
    try {
        repeat(count) { index -> action(getBroadcastItem(index)) }
    } finally {
        finishBroadcast()
    }
}

private fun IAudioQualityCollector.send(quality: AudioQuality?) {
    try {
        emit(quality)
    } catch (e: RemoteException) {
        // The process that runs the collector died. The callback list removes dead collectors by
        // itself.
        Log.w(TAG, "Could not emit to a collector", e)
    }
}
