/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package android.bluetooth;

import static android.Manifest.permission.BLUETOOTH_CONNECT;
import static android.Manifest.permission.BLUETOOTH_PRIVILEGED;
import static android.bluetooth.BluetoothUtils.executeFromBinder;
import static android.bluetooth.BluetoothUtils.logRemoteException;

import android.annotation.Nullable;
import android.annotation.RequiresNoPermission;
import android.annotation.RequiresPermission;
import android.bluetooth.audioquality.AudioQuality;
import android.bluetooth.audioquality.AudioQualityManager;
import android.bluetooth.audioquality.IAudioQuality;
import android.bluetooth.audioquality.IAudioQualityCollector;
import android.bluetooth.audioquality.IAudioQualityFlow;
import android.content.AttributionSource;
import android.os.RemoteException;

import com.android.internal.annotations.GuardedBy;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executor;

/**
 * The collectors given to {@link AudioQualityManager#collect}. Each one collects from every
 * Bluetooth service that comes up, until it is cancelled.
 */
final class AudioQualityCollectors {
    private static final String TAG = AudioQualityCollectors.class.getSimpleName();

    private final AttributionSource mAttributionSource;

    @GuardedBy("this")
    private final Map<AudioQualityManager.Collector, ExecutorAudioQualityCollector> mCollectors =
            new HashMap<>();

    AudioQualityCollectors(AttributionSource attributionSource) {
        mAttributionSource = attributionSource;
    }

    /**
     * Starts emitting the audio quality of {@code device} to {@code collector} on {@code executor}.
     *
     * @param service the audio quality service of the running Bluetooth stack, or null while
     *     Bluetooth is off
     * @throws IllegalArgumentException if {@code collector} already collects
     */
    @RequiresPermission(allOf = {BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED})
    synchronized void add(
            @Nullable IAudioQuality service,
            BluetoothDevice device,
            Executor executor,
            AudioQualityManager.Collector collector) {
        ExecutorAudioQualityCollector added =
                new ExecutorAudioQualityCollector(device, executor, collector);
        if (mCollectors.putIfAbsent(collector, added) != null) {
            throw new IllegalArgumentException("The collector already collects");
        }
        added.collectFrom(service);
    }

    /**
     * Stops emitting to {@code collector}. Once this returns, {@code collector} receives nothing.
     *
     * @throws IllegalArgumentException if {@code collector} does not collect
     */
    synchronized void remove(AudioQualityManager.Collector collector) {
        ExecutorAudioQualityCollector removed = mCollectors.remove(collector);
        if (removed == null) {
            throw new IllegalArgumentException("The collector does not collect");
        }
        removed.cancel();
    }

    /**
     * Collects every collector from {@code service}, the audio quality service of a Bluetooth stack
     * that came up. With null, while Bluetooth is off, every collector receives null.
     */
    @RequiresPermission(allOf = {BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED})
    synchronized void collectFrom(@Nullable IAudioQuality service) {
        mCollectors.values().forEach(collector -> collector.collectFrom(service));
    }

    private synchronized boolean isCollecting(ExecutorAudioQualityCollector collector) {
        return mCollectors.get(collector.mCollector) == collector;
    }

    /**
     * Passes the audio quality of a headset to a collector given to {@link AudioQualityManager}.
     */
    private final class ExecutorAudioQualityCollector extends IAudioQualityCollector.Stub {
        private final BluetoothDevice mDevice;
        private final Executor mExecutor;
        private final AudioQualityManager.Collector mCollector;

        @GuardedBy("AudioQualityCollectors.this")
        private @Nullable IAudioQualityFlow mFlow;

        ExecutorAudioQualityCollector(
                BluetoothDevice device,
                Executor executor,
                AudioQualityManager.Collector collector) {
            mDevice = device;
            mExecutor = executor;
            mCollector = collector;
        }

        @Override
        @RequiresNoPermission
        public void emit(@Nullable AudioQuality quality) {
            // An emit queued on the executor or in flight from the Bluetooth stack can arrive
            // after the collector was removed, and must not be passed to the app.
            executeFromBinder(
                    mExecutor,
                    () -> {
                        if (isCollecting(this)) {
                            mCollector.emit(quality);
                        }
                    });
        }

        @GuardedBy("AudioQualityCollectors.this")
        @RequiresPermission(allOf = {BLUETOOTH_CONNECT, BLUETOOTH_PRIVILEGED})
        void collectFrom(@Nullable IAudioQuality service) {
            mFlow = null;
            try {
                if (service != null) {
                    mFlow = service.getQualityFlow(mDevice, mAttributionSource);
                }
                if (mFlow != null) {
                    mFlow.collect(this);
                    return;
                }
            } catch (RemoteException e) {
                logRemoteException(TAG, e);
            }
            // Without a flow, the audio quality is unknown.
            emit(null);
        }

        @GuardedBy("AudioQualityCollectors.this")
        void cancel() {
            if (mFlow == null) {
                return;
            }
            try {
                mFlow.cancel(this);
            } catch (RemoteException e) {
                logRemoteException(TAG, e);
            }
        }
    }
}
