/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package android.bluetooth.audioquality;

import static android.Manifest.permission.BLUETOOTH_CONNECT;
import static android.Manifest.permission.BLUETOOTH_PRIVILEGED;
import static android.bluetooth.BluetoothUtils.logRemoteException;

import static java.util.Objects.requireNonNull;

import android.annotation.CallbackExecutor;
import android.annotation.FlaggedApi;
import android.annotation.Hide;
import android.annotation.IntDef;
import android.annotation.NonNull;
import android.annotation.Nullable;
import android.annotation.RequiresPermission;
import android.annotation.SystemApi;
import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothCodecType;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothStatusCodes;
import android.bluetooth.annotations.RequiresBluetoothConnectPermission;
import android.content.AttributionSource;
import android.content.Context;
import android.media.AudioFormat;
import android.os.RemoteException;

import com.android.bluetooth.flags.Flags;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.concurrent.Executor;

/**
 * Lists and sets the audio quality levels of the A2DP codec a headset uses. The Bluetooth stack
 * stores the level set for each headset and codec, and sets it again on every connection. It also
 * chooses which codecs are encoded in hardware offload by the phone, for every headset.
 *
 * <p>Get an instance with {@link Context#getSystemService(Class)}. It is null on a device without
 * Bluetooth.
 */
@Hide
@SystemApi
@FlaggedApi(Flags.FLAG_AUDIO_QUALITY_API)
public final class AudioQualityManager {
    private static final String TAG = AudioQualityManager.class.getSimpleName();

    /** Name the manager is registered under in the system service registry. */
    @Hide public static final String SERVICE_NAME = "bluetooth_audio_quality";

    /** Receives the audio quality of a headset. */
    public interface Collector {
        /**
         * Receives the audio quality of the headset: the codec used by the headset, the levels of
         * that codec, the level it runs at, and which codecs are encoded in hardware offload by the
         * phone. It is null while the headset does not have an A2DP codec status, and while
         * Bluetooth is off.
         */
        void emit(@Nullable AudioQuality quality);
    }

    @Hide
    @Retention(RetentionPolicy.SOURCE)
    @IntDef(
            value = {
                BluetoothStatusCodes.SUCCESS,
                BluetoothStatusCodes.ERROR_BLUETOOTH_NOT_ENABLED,
                BluetoothStatusCodes.ERROR_BLUETOOTH_NOT_ALLOWED,
                BluetoothStatusCodes.ERROR_MISSING_BLUETOOTH_CONNECT_PERMISSION,
                BluetoothStatusCodes.ERROR_PROFILE_NOT_CONNECTED,
                BluetoothStatusCodes.ERROR_BAD_PARAMETERS,
                BluetoothStatusCodes.ERROR_REMOTE_OPERATION_NOT_SUPPORTED,
                BluetoothStatusCodes.ERROR_UNKNOWN,
            })
    public @interface SetLevelStatus {}

    @Hide
    @Retention(RetentionPolicy.SOURCE)
    @IntDef(
            value = {
                BluetoothStatusCodes.SUCCESS,
                BluetoothStatusCodes.ERROR_BLUETOOTH_NOT_ENABLED,
                BluetoothStatusCodes.ERROR_BLUETOOTH_NOT_ALLOWED,
                BluetoothStatusCodes.ERROR_MISSING_BLUETOOTH_CONNECT_PERMISSION,
                BluetoothStatusCodes.ERROR_PROFILE_SERVICE_NOT_BOUND,
                BluetoothStatusCodes.ERROR_BAD_PARAMETERS,
                BluetoothStatusCodes.ERROR_UNKNOWN,
            })
    public @interface SetCodecOffloadedStatus {}

    @Hide
    @Retention(RetentionPolicy.SOURCE)
    @IntDef(
            value = {
                BluetoothStatusCodes.SUCCESS,
                BluetoothStatusCodes.ERROR_BLUETOOTH_NOT_ENABLED,
                BluetoothStatusCodes.ERROR_BLUETOOTH_NOT_ALLOWED,
                BluetoothStatusCodes.ERROR_MISSING_BLUETOOTH_CONNECT_PERMISSION,
                BluetoothStatusCodes.ERROR_PROFILE_SERVICE_NOT_BOUND,
                BluetoothStatusCodes.ERROR_PROFILE_NOT_CONNECTED,
                BluetoothStatusCodes.ERROR_ANOTHER_ACTIVE_REQUEST,
                BluetoothStatusCodes.ERROR_REMOTE_OPERATION_NOT_SUPPORTED,
                BluetoothStatusCodes.ERROR_BAD_PARAMETERS,
                BluetoothStatusCodes.ERROR_UNKNOWN,
            })
    public @interface RequestPcmFormatStatus {}

    private final BluetoothAdapter mAdapter;
    private final AttributionSource mAttributionSource;

    /** Use {@link Context#getSystemService(Class)} instead. */
    @Hide
    public AudioQualityManager(@NonNull BluetoothAdapter adapter) {
        mAdapter = requireNonNull(adapter);
        mAttributionSource = mAdapter.getAttributionSource();
    }

    /**
     * Gets the audio quality of the A2DP codec {@code device} uses.
     *
     * @return the quality, or null when {@code device} does not have an A2DP codec status, when
     *     Bluetooth is off, or when the Bluetooth stack does not allow the caller
     */
    @RequiresBluetoothConnectPermission
    @RequiresPermission(allOf = {BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED})
    public @Nullable AudioQuality getQuality(@NonNull BluetoothDevice device) {
        requireNonNull(device);
        IAudioQuality service = mAdapter.getAudioQuality();
        if (service == null) {
            return null;
        }
        try {
            return service.getQuality(device, mAttributionSource);
        } catch (RemoteException e) {
            logRemoteException(TAG, e);
            return null;
        }
    }

    /**
     * Sets {@code device} to {@code level} on the codec in use by {@code device}. The Bluetooth
     * stack stores the level for the headset and the codec, and sets it again each time the headset
     * connects with that codec. Collectors receive the quality once the codec runs at the level.
     *
     * @param level one of the levels returned by {@link #getQuality} for {@code device}
     * @return {@link BluetoothStatusCodes#SUCCESS} once the level is stored and requested. While
     *     the codec negotiation of a new connection is still going on, the level is stored and
     *     requested when the negotiation ends. {@link BluetoothStatusCodes#ERROR_BAD_PARAMETERS}
     *     when the codec now in use by {@code device} does not have the level, {@link
     *     BluetoothStatusCodes#ERROR_PROFILE_NOT_CONNECTED} when {@code device} does not have an
     *     A2DP connection, {@link BluetoothStatusCodes#ERROR_REMOTE_OPERATION_NOT_SUPPORTED} when
     *     {@code device} cannot use the level, and {@link BluetoothStatusCodes#ERROR_UNKNOWN} when
     *     the Bluetooth stack does not accept the request. The level is stored only with {@link
     *     BluetoothStatusCodes#SUCCESS}.
     */
    @RequiresBluetoothConnectPermission
    @RequiresPermission(allOf = {BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED})
    public @SetLevelStatus int setLevel(
            @NonNull BluetoothDevice device, @NonNull AudioQualityLevel level) {
        requireNonNull(device);
        requireNonNull(level);
        IAudioQuality service = mAdapter.getAudioQuality();
        if (service == null) {
            return BluetoothStatusCodes.ERROR_BLUETOOTH_NOT_ENABLED;
        }
        try {
            return service.setLevel(device, level, mAttributionSource);
        } catch (RemoteException e) {
            logRemoteException(TAG, e);
            return BluetoothStatusCodes.ERROR_UNKNOWN;
        }
    }

    /**
     * Requests the sample rate and the PCM encoding of {@code format} on the A2DP codec used by
     * {@code device}, each where {@link A2dpPcmFormats#offeredByRunningCodec} offers it, with every
     * other parameter of the running codec config. The running value applies for a value not
     * offered by the codec. A codec config set through {@link
     * BluetoothA2dp#setCodecConfigPreference} during the connection comes first, so the request
     * does not change it.
     *
     * @return {@link BluetoothStatusCodes#SUCCESS} once the native stack accepts the request, and
     *     when the codec runs at the format already. {@link
     *     BluetoothStatusCodes#ERROR_ANOTHER_ACTIVE_REQUEST} when an app or the developer options
     *     set a codec config for the connection, {@link
     *     BluetoothStatusCodes#ERROR_PROFILE_NOT_CONNECTED} when {@code device} does not have an
     *     A2DP connection with a finished codec negotiation, {@link
     *     BluetoothStatusCodes#ERROR_PROFILE_SERVICE_NOT_BOUND} while the A2DP profile of the
     *     Bluetooth stack does not run, {@link
     *     BluetoothStatusCodes#ERROR_REMOTE_OPERATION_NOT_SUPPORTED} when {@code device} cannot use
     *     the requested codec config, {@link BluetoothStatusCodes#ERROR_BAD_PARAMETERS} when the
     *     encoding of {@code format} is not an audio encoding, and {@link
     *     BluetoothStatusCodes#ERROR_UNKNOWN} when the Bluetooth stack does not accept the request
     */
    @RequiresBluetoothConnectPermission
    @RequiresPermission(allOf = {BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED})
    public @RequestPcmFormatStatus int requestPcmFormat(
            @NonNull BluetoothDevice device, @NonNull AudioFormat format) {
        requireNonNull(device);
        requireNonNull(format);
        IAudioQuality service = mAdapter.getAudioQuality();
        if (service == null) {
            return BluetoothStatusCodes.ERROR_BLUETOOTH_NOT_ENABLED;
        }
        try {
            return service.requestPcmFormat(
                    device, format.getSampleRate(), format.getEncoding(), mAttributionSource);
        } catch (RemoteException e) {
            logRemoteException(TAG, e);
            return BluetoothStatusCodes.ERROR_UNKNOWN;
        }
    }

    /**
     * Chooses for every headset whether the phone encodes {@code codecType} in hardware offload or
     * in software. The Bluetooth stack stores the choice, and a stream that plays with {@code
     * codecType} restarts with the chosen encoder. On a device whose audio HAL reports codecs
     * through provider info, the choice applies after the next start of Bluetooth. Collectors
     * of every headset receive the quality with the new {@link AudioQuality#getHardwareOffload}.
     *
     * @param codecType one of the codecs {@link A2dpHardwareOffload#getOffloadableCodecTypes}
     *     returns
     * @param offloaded whether the phone encodes {@code codecType} in hardware offload
     * @return {@link BluetoothStatusCodes#SUCCESS} once the choice is stored. It applies at once,
     *     except while {@link A2dpHardwareOffload#isDisabled} is true. {@link
     *     BluetoothStatusCodes#ERROR_BAD_PARAMETERS} when the phone cannot encode {@code codecType}
     *     in hardware offload, and {@link BluetoothStatusCodes#ERROR_PROFILE_SERVICE_NOT_BOUND}
     *     while the A2DP profile of the Bluetooth stack does not run
     */
    @RequiresBluetoothConnectPermission
    @RequiresPermission(allOf = {BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED})
    public @SetCodecOffloadedStatus int setCodecOffloaded(
            @NonNull BluetoothCodecType codecType, boolean offloaded) {
        requireNonNull(codecType);
        IAudioQuality service = mAdapter.getAudioQuality();
        if (service == null) {
            return BluetoothStatusCodes.ERROR_BLUETOOTH_NOT_ENABLED;
        }
        try {
            return service.setCodecOffloaded(codecType, offloaded, mAttributionSource);
        } catch (RemoteException e) {
            logRemoteException(TAG, e);
            return BluetoothStatusCodes.ERROR_UNKNOWN;
        }
    }

    /**
     * Emits the audio quality of {@code device} to {@code collector}: the current quality first,
     * then every change, until {@link #cancel}. The collection lasts also while Bluetooth is off
     * and when the Bluetooth stack restarts. Each time the Bluetooth stack starts, the collection
     * emits the current quality first again.
     *
     * @throws IllegalArgumentException if {@code collector} already collects
     */
    @RequiresBluetoothConnectPermission
    @RequiresPermission(allOf = {BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED})
    public void collect(
            @NonNull BluetoothDevice device,
            @NonNull @CallbackExecutor Executor executor,
            @NonNull Collector collector) {
        mAdapter.collectAudioQuality(
                requireNonNull(device), requireNonNull(executor), requireNonNull(collector));
    }

    /**
     * Stops emitting to a collector passed to {@link #collect}. Once this returns, the collector
     * receives nothing.
     *
     * @throws IllegalArgumentException if {@code collector} does not collect
     */
    @RequiresBluetoothConnectPermission
    @RequiresPermission(allOf = {BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED})
    public void cancel(@NonNull Collector collector) {
        mAdapter.cancelAudioQualityCollection(requireNonNull(collector));
    }
}
