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
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothStatusCodes;
import android.bluetooth.annotations.RequiresBluetoothConnectPermission;
import android.content.AttributionSource;
import android.content.Context;
import android.os.RemoteException;

import com.android.bluetooth.flags.Flags;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.concurrent.Executor;

/**
 * Lists and sets the audio quality levels of the A2DP codec a headset uses. The Bluetooth stack
 * stores the level set for each headset and codec, and sets it again on every connection.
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
         * Receives the audio quality of the headset: its codec, the levels of the codec and the
         * level it runs at. It is null while the headset does not have an A2DP codec status, and
         * while Bluetooth is off.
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
     * Sets {@code device} to the level with the id {@code levelId} on the codec it uses. The
     * Bluetooth stack stores the level for the headset and the codec, and sets it again each time
     * the headset connects with that codec. Collectors receive the quality once the codec runs at
     * the level.
     *
     * @param levelId id of one of the levels {@link #getQuality} returns for {@code device}
     * @return {@link BluetoothStatusCodes#SUCCESS} once the level is stored and requested. While
     *     the codec negotiation of a new connection is still going on, the level is stored and
     *     requested when the negotiation ends. {@link BluetoothStatusCodes#ERROR_BAD_PARAMETERS}
     *     when the codec {@code device} uses now does not have a level with the id, {@link
     *     BluetoothStatusCodes#ERROR_PROFILE_NOT_CONNECTED} when {@code device} does not have an
     *     A2DP connection, {@link BluetoothStatusCodes#ERROR_REMOTE_OPERATION_NOT_SUPPORTED} when
     *     {@code device} cannot use the level, and {@link BluetoothStatusCodes#ERROR_UNKNOWN} when
     *     the Bluetooth stack does not accept the request. The level is stored only with {@link
     *     BluetoothStatusCodes#SUCCESS}.
     */
    @RequiresBluetoothConnectPermission
    @RequiresPermission(allOf = {BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED})
    public @SetLevelStatus int setLevel(@NonNull BluetoothDevice device, @NonNull String levelId) {
        requireNonNull(device);
        requireNonNull(levelId);
        IAudioQuality service = mAdapter.getAudioQuality();
        if (service == null) {
            return BluetoothStatusCodes.ERROR_BLUETOOTH_NOT_ENABLED;
        }
        try {
            return service.setLevel(device, levelId, mAttributionSource);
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
