/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality

import com.android.bluetooth.audioquality.aidl.EncoderBitrateReading
import com.android.bluetooth.audioquality.aidl.IEncoderBitrateCollector
import com.android.bluetooth.audioquality.aidl.IEncoderBitrateFlow

/**
 * The LDAC bitrate the phone encodes at for one headset, emitted to binder collectors. Each
 * collector receives the latest reading first, then each new reading, see [RemoteCollectorFlow].
 */
internal class EncoderBitrateFlow(initialReading: EncoderBitrateReading?) :
    IEncoderBitrateFlow.Stub() {
    private val flow = RemoteCollectorFlow(initialReading, IEncoderBitrateCollector::emit)

    override fun collect(collector: IEncoderBitrateCollector) = flow.collect(collector)

    override fun cancel(collector: IEncoderBitrateCollector) = flow.cancel(collector)

    fun publish(reading: EncoderBitrateReading?) = flow.publish(reading)
}
