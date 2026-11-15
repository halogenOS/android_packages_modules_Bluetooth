/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality.aidl;

/** Receives the end of a PCM format request, see IAudioQuality.requestPcmFormat */
oneway interface IPcmFormatRequestCallback {
    /**
     * Called once the request is done. The Bluetooth stack sends the codec report that follows
     * the request to the audio framework before this call.
     */
    void onRequestDone();
}
