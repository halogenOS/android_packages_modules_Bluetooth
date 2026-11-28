/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality.aidl;

import com.android.bluetooth.audioquality.aidl.ISendQueueCollector;

/** The send queue readings for one headset, see IAudioQuality.getSendQueueFlow */
interface ISendQueueFlow {
    /**
     * Emits to collector: the latest reading or null first, then each new reading, until cancel
     * is called with collector or the process that runs collector dies.
     */
    oneway void collect(ISendQueueCollector collector);
    /** Stops emitting to collector. */
    oneway void cancel(ISendQueueCollector collector);
}
