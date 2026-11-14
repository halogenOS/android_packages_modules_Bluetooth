/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality.aidl;

import com.android.bluetooth.audioquality.aidl.IAudioQualityCollector;

/** The audio quality for one headset, see IAudioQuality.getQualityFlow */
interface IAudioQualityFlow {
    /**
     * Emits the audio quality to collector: the current quality first, then every change, until
     * cancel is called with collector or the process that runs collector dies.
     */
    oneway void collect(IAudioQualityCollector collector);
    /** Stops emitting to collector. */
    oneway void cancel(IAudioQualityCollector collector);
}
