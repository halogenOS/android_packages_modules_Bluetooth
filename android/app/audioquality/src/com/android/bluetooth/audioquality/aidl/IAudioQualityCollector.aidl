/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality.aidl;

import com.android.bluetooth.audioquality.aidl.AudioQuality;

/** Receives the audio quality for a headset, see IAudioQualityFlow.collect */
oneway interface IAudioQualityCollector {
    /**
     * The audio quality for the headset, or null while it does not have an A2DP codec status and
     * while Bluetooth is off.
     */
    void emit(in @nullable AudioQuality quality);
}
