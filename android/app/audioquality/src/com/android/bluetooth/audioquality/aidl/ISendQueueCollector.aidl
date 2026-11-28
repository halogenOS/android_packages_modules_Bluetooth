/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality.aidl;

import com.android.bluetooth.audioquality.aidl.SendQueueReading;

/** Receives the send queue readings for a headset, see ISendQueueFlow.collect */
oneway interface ISendQueueCollector {
    /**
     * The reading of the last window, or null while the phone does not encode audio in software
     * for the headset.
     */
    void emit(in @nullable SendQueueReading reading);
}
