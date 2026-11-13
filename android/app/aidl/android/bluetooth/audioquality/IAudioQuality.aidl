/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package android.bluetooth.audioquality;

import android.bluetooth.BluetoothCodecType;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.audioquality.AudioQuality;
import android.bluetooth.audioquality.AudioQualityLevel;
import android.bluetooth.audioquality.IAudioQualityFlow;
import android.content.AttributionSource;

/** Binder methods of the audio quality service, see AudioQualityManager */
@JavaPassthrough(annotation="@android.annotation.Hide")
interface IAudioQuality {
    @JavaPassthrough(annotation="@android.annotation.RequiresPermission(allOf={android.Manifest.permission.BLUETOOTH_CONNECT,android.Manifest.permission.BLUETOOTH_PRIVILEGED})")
    @nullable AudioQuality getQuality(in BluetoothDevice device, in AttributionSource attributionSource);
    @JavaPassthrough(annotation="@android.annotation.RequiresPermission(allOf={android.Manifest.permission.BLUETOOTH_CONNECT,android.Manifest.permission.BLUETOOTH_PRIVILEGED})")
    int setLevel(in BluetoothDevice device, in AudioQualityLevel level, in AttributionSource attributionSource);
    @JavaPassthrough(annotation="@android.annotation.RequiresPermission(allOf={android.Manifest.permission.BLUETOOTH_CONNECT,android.Manifest.permission.BLUETOOTH_PRIVILEGED})")
    int setCodecOffloaded(in BluetoothCodecType codecType, boolean offloaded, in AttributionSource attributionSource);
    @JavaPassthrough(annotation="@android.annotation.RequiresPermission(allOf={android.Manifest.permission.BLUETOOTH_CONNECT,android.Manifest.permission.BLUETOOTH_PRIVILEGED})")
    int requestPcmFormat(in BluetoothDevice device, int sampleRateHz, int encoding, in AttributionSource attributionSource);
    /**
     * Gets the flow that emits the audio quality of device, or null when the Bluetooth stack does
     * not allow the caller.
     */
    @JavaPassthrough(annotation="@android.annotation.RequiresPermission(allOf={android.Manifest.permission.BLUETOOTH_CONNECT,android.Manifest.permission.BLUETOOTH_PRIVILEGED})")
    @nullable IAudioQualityFlow getQualityFlow(in BluetoothDevice device, in AttributionSource attributionSource);
}
