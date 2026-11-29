/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality.aidl;

import com.android.bluetooth.audioquality.aidl.IEncoderBitrateCollector;

/** The LDAC bitrate the phone encodes at for one headset, see IAudioQuality.getEncoderBitrateFlow */
interface IEncoderBitrateFlow {
    /**
     * Emits to collector: the latest reading first, then each new reading, until cancel is called
     * with collector or the process that runs collector dies.
     */
    oneway void collect(IEncoderBitrateCollector collector);
    oneway void cancel(IEncoderBitrateCollector collector);
}
