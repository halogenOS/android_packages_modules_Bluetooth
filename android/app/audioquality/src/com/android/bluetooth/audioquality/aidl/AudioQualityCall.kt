/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

@file:JvmName("AudioQualityCalls")

package com.android.bluetooth.audioquality.aidl

import android.os.RemoteException

/** Outcome of a call to the audio quality service of the Bluetooth app, made by [callService]. */
sealed interface AudioQualityCall<out T> {
    /** The service returned [value]. */
    data class Returned<out T>(val value: T) : AudioQualityCall<T>

    /** The binding to the service was not connected. */
    data object NotConnected : AudioQualityCall<Nothing>

    /** The call failed with [error], such as when the Bluetooth app died during it. */
    data class Failed(val error: RemoteException) : AudioQualityCall<Nothing>
}

/** A call to the audio quality service. */
fun interface AudioQualityServiceCall<out T> {
    @Throws(RemoteException::class) fun call(service: IAudioQuality): T
}

/** Makes [call] to this service, the service of a connected binding, or to null otherwise. */
fun <T> IAudioQuality?.callService(call: AudioQualityServiceCall<T>): AudioQualityCall<T> =
    if (this == null) {
        AudioQualityCall.NotConnected
    } else {
        try {
            AudioQualityCall.Returned(call.call(this))
        } catch (e: RemoteException) {
            AudioQualityCall.Failed(e)
        }
    }
