/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality

import android.app.Service
import android.content.Intent
import android.os.IBinder

/**
 * Returns the [AudioQualityBinder] to callers granted BLUETOOTH_PRIVILEGED, and to the
 * [AudioQualityService] of the running Bluetooth stack, which binds it in this process to attach
 * itself.
 */
class AudioQualityBinderService : Service() {
    private val binder = AudioQualityBinder(this)

    override fun onBind(intent: Intent): IBinder = binder
}
