/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.storage

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.android.bluetooth.TestUtils.mockGetRemoteDevice
import com.android.bluetooth.btservice.AdapterService
import java.io.File
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyString
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * Stubs this adapter service mock so that a [BluetoothStorageManager] built on it keeps its files
 * in [folder] and finds [devices] by address. No device is bonded.
 */
fun AdapterService.stubStorageFiles(folder: File, vararg devices: BluetoothDevice) {
    val context: Context = ApplicationProvider.getApplicationContext()
    val packageManager = mock<PackageManager> { on { getNameForUid(anyInt()) } doReturn "test.app" }
    doReturn(emptySet<BluetoothDevice>()).whenever(this).bondedDevices
    doReturn(this).whenever(this).createDeviceProtectedStorageContext()
    doReturn(context.applicationInfo).whenever(this).applicationInfo
    doReturn("com.android.bluetooth").whenever(this).packageName
    doReturn(folder).whenever(this).filesDir
    whenever(getDatabasePath(anyString())).thenAnswer { File(folder, it.getArgument(0) as String) }
    doReturn(packageManager).whenever(this).packageManager
    mockGetRemoteDevice(this, *devices)
}
