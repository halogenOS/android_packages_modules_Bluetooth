/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality.aidl;

import android.bluetooth.BluetoothCodecType;
import android.bluetooth.BluetoothDevice;
import android.content.AttributionSource;
import android.media.AudioFormat;
import com.android.bluetooth.audioquality.aidl.AudioQuality;
import com.android.bluetooth.audioquality.aidl.AudioQualityLevel;
import com.android.bluetooth.audioquality.aidl.IAudioQualityFlow;
import com.android.bluetooth.audioquality.aidl.IEncoderBitrateFlow;
import com.android.bluetooth.audioquality.aidl.IPcmFormatRequestCallback;
import com.android.bluetooth.audioquality.aidl.ISendQueueFlow;
import com.android.bluetooth.audioquality.aidl.LdacBitrate;

/**
 * Lists and sets the A2DP codec a headset uses, the audio quality levels of that codec, and the
 * LDAC bitrate for a headset. The Bluetooth stack stores the codec chosen for each headset, the
 * level set for each headset and codec, and the LDAC bitrate for each headset, and sets them again
 * on every connection. It also sets which codecs the phone encodes in hardware offload, for every
 * headset, and reports the LDAC bitrate the phone encodes at and how full the send queue for a
 * headset is.
 *
 * Callers granted BLUETOOTH_PRIVILEGED get it through AudioQualityServiceBinding, which binds the
 * service of the Bluetooth app with the name of this interface as action. Each method has a
 * parameter for the attribution source of the caller. The status codes returned are those of
 * BluetoothStatusCodes, and every method returns ERROR_BLUETOOTH_NOT_ALLOWED or
 * ERROR_MISSING_BLUETOOTH_CONNECT_PERMISSION when the Bluetooth stack does not allow the caller.
 */
interface IAudioQuality {
    /**
     * Gets the audio quality for the A2DP codec that device uses. While device is not connected,
     * the quality comes from the codec used at the last connection, with isConnected false, also
     * when the next connection plays another codec, such as after a codec choice made since. The
     * native stack builds it from the values it stored at that connection. Returns null when device
     * has neither. That is the case before the first connection with this Bluetooth stack, after
     * the user forgets device, when Bluetooth is off, and when the Bluetooth stack does not allow
     * the caller.
     */
    @JavaPassthrough(annotation="@android.annotation.RequiresPermission(allOf={android.Manifest.permission.BLUETOOTH_CONNECT,android.Manifest.permission.BLUETOOTH_PRIVILEGED})")
    @nullable AudioQuality getQuality(in BluetoothDevice device, in AttributionSource attributionSource);

    /**
     * Chooses codecType for device, one of AudioQuality.codecs that getQuality returns for device,
     * or Automatic for null, which plays the best of those codecs. The Bluetooth stack stores the
     * choice for the headset. On every connection the headset plays the chosen codec while it
     * offers that codec, and the best shared codec otherwise, and the choice stays stored. Choosing
     * SBC turns the optional codecs off for device, and Automatic or another codec turns them on.
     * The level and the LDAC bitrate stored for the headset apply to the codec it plays. Flows emit
     * the quality with the new chosenCodec at once, and with the new codecType once the native
     * stack switches codec.
     *
     * Returns SUCCESS once the choice is stored. While device is connected, the Bluetooth stack
     * requests the codec at once, or after the codec negotiation of a new connection ends. Returns
     * ERROR_BAD_PARAMETERS when codecType is not one of AudioQuality.codecs,
     * ERROR_PROFILE_NOT_CONNECTED when getQuality returns null for device, and
     * ERROR_BLUETOOTH_NOT_ENABLED while Bluetooth is off. While device is not connected, the codecs
     * are those of the last connection.
     */
    @JavaPassthrough(annotation="@android.annotation.RequiresPermission(allOf={android.Manifest.permission.BLUETOOTH_CONNECT,android.Manifest.permission.BLUETOOTH_PRIVILEGED})")
    int setCodec(in BluetoothDevice device, in @nullable BluetoothCodecType codecType, in AttributionSource attributionSource);

    /**
     * Sets device to level, one of the levels getQuality returns for device, on the codec in use
     * by device. The Bluetooth stack stores the level for the headset and the codec, and sets it
     * again each time the headset connects with that codec. Flows emit the quality once the codec
     * runs at the level.
     *
     * Returns SUCCESS once the level is stored and requested. While the codec negotiation of a new
     * connection is still going on, the level is stored and requested when the negotiation ends.
     * While the codec applies an earlier request, SUCCESS means the level is requested with the
     * next codec report, and it is stored when the native stack accepts that request.
     * Returns ERROR_BAD_PARAMETERS when the codec now in use by device does not have the level,
     * ERROR_PROFILE_NOT_CONNECTED when getQuality returns null for device,
     * ERROR_REMOTE_OPERATION_NOT_SUPPORTED when device cannot use the level, ERROR_UNKNOWN when
     * the Bluetooth stack does not accept the request, and ERROR_BLUETOOTH_NOT_ENABLED while
     * Bluetooth is off. The level is stored only with SUCCESS.
     *
     * While device is not connected, level must be one of the levels of the codec used at the
     * last connection. The Bluetooth stack stores it and returns SUCCESS, and requests it when
     * device connects with that codec. Flows emit the quality with the level at once.
     */
    @JavaPassthrough(annotation="@android.annotation.RequiresPermission(allOf={android.Manifest.permission.BLUETOOTH_CONNECT,android.Manifest.permission.BLUETOOTH_PRIVILEGED})")
    int setLevel(in BluetoothDevice device, in AudioQualityLevel level, in AttributionSource attributionSource);

    /**
     * Sets the LDAC bitrate for device, while device uses LDAC. The Bluetooth stack stores it for
     * the headset and sets it again each time the headset connects. A software encoder that runs
     * for device applies the bitrate from the next packet it sends, without a stop of the stream,
     * and hardware offload applies it when the next stream starts. Flows emit the quality with the
     * new bitrate.
     *
     * Returns SUCCESS once the Bluetooth stack stores the bitrate and the native stack applies it,
     * ERROR_BAD_PARAMETERS for a frame length outside LdacBitrateScale.values,
     * ERROR_PROFILE_NOT_CONNECTED while the quality that getQuality returns for device does not
     * include an LDAC bitrate, or while the native stack does not have an LDAC codec for device,
     * and ERROR_BLUETOOTH_NOT_ENABLED while Bluetooth is off.
     *
     * While device is not connected and used LDAC at the last connection, the Bluetooth stack
     * checks the bitrate against the LdacBitrateScale from that connection. It stores the bitrate
     * and returns SUCCESS, and sets it when device connects with LDAC. Flows emit the quality with
     * the new bitrate at once.
     */
    @JavaPassthrough(annotation="@android.annotation.RequiresPermission(allOf={android.Manifest.permission.BLUETOOTH_CONNECT,android.Manifest.permission.BLUETOOTH_PRIVILEGED})")
    int setLdacBitrate(in BluetoothDevice device, in LdacBitrate bitrate, in AttributionSource attributionSource);

    /**
     * Sets for every headset whether the phone encodes codecType, one of the codecs listed by
     * A2dpHardwareOffload.codecs, in hardware offload or in software. The Bluetooth stack stores
     * the choice, and a stream that plays with codecType restarts with the chosen encoder. On a
     * device whose audio HAL reports codecs through provider info, the choice applies after the
     * next start of Bluetooth. The flow for every headset emits the quality with the new hardware
     * offload.
     *
     * Returns SUCCESS once the choice is stored. It applies at once, except while the hardware
     * offload is DisabledByDeveloperOption. Returns ERROR_BAD_PARAMETERS when the phone cannot
     * encode codecType in hardware offload, ERROR_PROFILE_SERVICE_NOT_BOUND while the A2DP profile
     * of the Bluetooth stack does not run, and ERROR_BLUETOOTH_NOT_ENABLED while Bluetooth is off.
     */
    @JavaPassthrough(annotation="@android.annotation.RequiresPermission(allOf={android.Manifest.permission.BLUETOOTH_CONNECT,android.Manifest.permission.BLUETOOTH_PRIVILEGED})")
    int setCodecOffloaded(in BluetoothCodecType codecType, boolean offloaded, in AttributionSource attributionSource);

    /**
     * Requests a PCM format for a track of format on the A2DP codec used by device, with every
     * other parameter of the running codec config: the highest offered sample rate at or below
     * the rate of format, and the offered bit depth of format, or the highest offered bit depth
     * for a float format. The running value applies where the codec does not offer one. A codec
     * config set through
     * BluetoothA2dp.setCodecConfigPreference during the connection comes first, so the request
     * does not change it.
     *
     * Returns SUCCESS once the native stack accepts the request, and while the codec applies an
     * earlier request. The request is then built from the next codec report, unless a later format
     * request replaces it. After SUCCESS, callback gets one call once the request is done: after
     * the codec report that follows the request the native stack accepted, or when the request
     * ends without such a report, as when a later format request replaces it, when the native
     * stack does not accept it or when device disconnects. Any other status ends the request at
     * once, and callback gets no call. Returns ERROR_ALREADY_IN_TARGET_STATE
     * when the codec runs at the format already, ERROR_ANOTHER_ACTIVE_REQUEST when an app or the
     * developer options set a codec config for the connection, ERROR_PROFILE_NOT_CONNECTED when
     * device does not have an A2DP connection with a finished codec negotiation,
     * ERROR_PROFILE_SERVICE_NOT_BOUND while the A2DP profile of the Bluetooth stack does not run,
     * ERROR_REMOTE_OPERATION_NOT_SUPPORTED when device cannot use the requested codec config,
     * ERROR_UNKNOWN when the Bluetooth stack does not accept the request, and
     * ERROR_BLUETOOTH_NOT_ENABLED while Bluetooth is off.
     */
    @JavaPassthrough(annotation="@android.annotation.RequiresPermission(allOf={android.Manifest.permission.BLUETOOTH_CONNECT,android.Manifest.permission.BLUETOOTH_PRIVILEGED})")
    int requestPcmFormat(in BluetoothDevice device, in AudioFormat format, IPcmFormatRequestCallback callback, in AttributionSource attributionSource);

    /**
     * Gets the flow that emits the audio quality for device, or null when the Bluetooth stack does
     * not allow the caller. The flow lasts while the caller is bound to the service, also while
     * Bluetooth is off. It emits the quality getQuality returns for device, with isConnected
     * false once device disconnects, and null while getQuality returns null for device and while
     * Bluetooth is off.
     */
    @JavaPassthrough(annotation="@android.annotation.RequiresPermission(allOf={android.Manifest.permission.BLUETOOTH_CONNECT,android.Manifest.permission.BLUETOOTH_PRIVILEGED})")
    @nullable IAudioQualityFlow getQualityFlow(in BluetoothDevice device, in AttributionSource attributionSource);

    /**
     * Gets the flow that emits the LDAC bitrate the phone encodes at for device, or null when the
     * Bluetooth stack does not allow the caller. The flow lasts while the caller is bound to the
     * service, also while Bluetooth is off. It emits a new reading when the software encoder
     * changes the bitrate, when the codec, the active device or the hardware offload changes, and
     * when device disconnects. It emits null while Bluetooth is off. The quality from
     * getQualityFlow does not change with a reading.
     */
    @JavaPassthrough(annotation="@android.annotation.RequiresPermission(allOf={android.Manifest.permission.BLUETOOTH_CONNECT,android.Manifest.permission.BLUETOOTH_PRIVILEGED})")
    @nullable IEncoderBitrateFlow getEncoderBitrateFlow(in BluetoothDevice device, in AttributionSource attributionSource);

    /**
     * Gets the flow that emits how full the send queue for device is, or null when the Bluetooth
     * stack does not allow the caller. The flow lasts while the caller is bound to the service,
     * also while Bluetooth is off. It emits a reading every window while the phone encodes audio
     * in software for device, and null while nothing plays to it, while another headset is the
     * active device, while hardware offload encodes, while it is not connected and while
     * Bluetooth is off. The stack counts only while at least one collector collects a send queue
     * flow.
     */
    @JavaPassthrough(annotation="@android.annotation.RequiresPermission(allOf={android.Manifest.permission.BLUETOOTH_CONNECT,android.Manifest.permission.BLUETOOTH_PRIVILEGED})")
    @nullable ISendQueueFlow getSendQueueFlow(in BluetoothDevice device, in AttributionSource attributionSource);
}
