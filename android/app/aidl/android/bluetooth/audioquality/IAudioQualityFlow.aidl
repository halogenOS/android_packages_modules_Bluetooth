/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package android.bluetooth.audioquality;

import android.bluetooth.audioquality.IAudioQualityCollector;

/** The audio quality of one headset, see AudioQualityManager.collect */
@JavaPassthrough(annotation="@android.annotation.Hide")
interface IAudioQualityFlow {
    /**
     * Emits the audio quality to collector: the current quality first, then every change, until
     * cancel is called with collector or the process that runs collector dies.
     */
    oneway void collect(IAudioQualityCollector collector);
    /** Stops emitting to collector. */
    oneway void cancel(IAudioQualityCollector collector);
}
