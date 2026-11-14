/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality.aidl

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.UserHandle
import android.util.Log

private const val TAG = "AudioQualityServiceBinding"

/** The action of the service, the name of [IAudioQuality]. */
private val SERVICE_ACTION: String = IAudioQuality::class.java.name

/**
 * Binding to the audio quality service of the Bluetooth app, as the current user, the user the
 * Bluetooth stack runs in. [listener] receives the service once the binding connects, and null once
 * it disconnects. After the Bluetooth app restarts, the binding connects to the service of the new
 * process. After the binding dies, such as when the Bluetooth app is force-stopped, it binds again.
 */
class AudioQualityServiceBinding(private val context: Context, private val listener: Listener) {
    /** Receives the service of the binding. */
    fun interface Listener {
        /** Receives the service once the binding connects, and null once it disconnects. */
        fun onServiceChanged(service: IAudioQuality?)
    }

    /** Whether [connection] is bound, only read and written while this object is locked. */
    private var isBound = false

    private val connection =
        object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) =
                listener.onServiceChanged(IAudioQuality.Stub.asInterface(binder))

            override fun onServiceDisconnected(name: ComponentName) =
                listener.onServiceChanged(null)

            override fun onBindingDied(name: ComponentName) {
                listener.onServiceChanged(null)
                unbind()
                bind()
            }
        }

    /** Binds the service, and returns false when the system cannot bind it. */
    @Synchronized
    fun bind(): Boolean {
        val service = findService()
        if (service == null) {
            Log.e(TAG, "No system app has a service for $SERVICE_ACTION")
            return false
        }
        val intent = Intent(SERVICE_ACTION).setComponent(service)
        isBound =
            context.bindServiceAsUser(
                intent,
                connection,
                Context.BIND_AUTO_CREATE,
                UserHandle.CURRENT,
            )
        if (!isBound) {
            Log.e(TAG, "Binding $intent failed")
            // The system registers the connection also when it cannot bind it.
            context.unbindService(connection)
        }
        return isBound
    }

    /** Unbinds the service, when it is bound. */
    @Synchronized
    fun unbind() {
        if (isBound) {
            context.unbindService(connection)
            isBound = false
        }
    }

    /**
     * Finds the service by its action. The package of the Bluetooth app differs between builds, and
     * only a system app can declare the service.
     */
    private fun findService(): ComponentName? =
        context.packageManager
            .resolveService(Intent(SERVICE_ACTION), PackageManager.MATCH_SYSTEM_ONLY)
            ?.serviceInfo
            ?.let { ComponentName(it.packageName, it.name) }
}
