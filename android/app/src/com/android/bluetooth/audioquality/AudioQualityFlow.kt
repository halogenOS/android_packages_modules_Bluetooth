/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality

import com.android.bluetooth.audioquality.aidl.AudioQuality
import com.android.bluetooth.audioquality.aidl.IAudioQualityCollector
import com.android.bluetooth.audioquality.aidl.IAudioQualityFlow

/**
 * The audio quality for one headset, emitted to binder collectors. Each collector receives the
 * current quality first, then every change, see [RemoteCollectorFlow].
 */
internal class AudioQualityFlow(initialQuality: AudioQuality?) : IAudioQualityFlow.Stub() {
    private val flow = RemoteCollectorFlow(initialQuality, IAudioQualityCollector::emit)

    override fun collect(collector: IAudioQualityCollector) = flow.collect(collector)

    override fun cancel(collector: IAudioQualityCollector) = flow.cancel(collector)

    /** Emits [newQuality] to every collector, unless it equals the current quality. */
    fun publish(newQuality: AudioQuality?) = flow.publish(newQuality)
}
