/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package android.bluetooth.audioquality;

import android.bluetooth.audioquality.AudioQuality;

/** Receives the audio quality of a headset, see AudioQualityManager.Collector */
@JavaPassthrough(annotation="@android.annotation.Hide")
oneway interface IAudioQualityCollector {
    /** The audio quality of the headset, or null while it does not have an A2DP codec status. */
    void emit(in @nullable AudioQuality quality);
}
