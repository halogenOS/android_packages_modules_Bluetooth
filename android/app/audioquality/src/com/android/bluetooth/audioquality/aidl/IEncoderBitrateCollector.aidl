/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality.aidl;

import com.android.bluetooth.audioquality.aidl.EncoderBitrateReading;

/** Receives the LDAC bitrate the phone encodes at for a headset, see IEncoderBitrateFlow.collect */
oneway interface IEncoderBitrateCollector {
    /** The reading for the headset, or null while Bluetooth is off. */
    void emit(in @nullable EncoderBitrateReading reading);
}
