/*
 * Copyright (C) 2018 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.bluetooth.a2dp;

import static java.util.Objects.requireNonNull;

import android.annotation.Nullable;
import android.bluetooth.BluetoothCodecConfig;
import android.bluetooth.BluetoothCodecConfig.CodecPriority;
import android.bluetooth.BluetoothCodecStatus;
import android.bluetooth.BluetoothCodecType;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.res.Resources;
import android.content.res.Resources.NotFoundException;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.os.SystemProperties;
import android.util.Log;

import com.android.bluetooth.R;
import com.android.bluetooth.audioquality.aidl.A2dpPcmFormats;
import com.android.bluetooth.flags.Flags;
import com.android.modules.utils.build.SdkLevel;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

/*
 * A2DP Codec Configuration setup.
 */
class A2dpCodecConfig implements CodecStatusListener {
    private static final String TAG = A2dpCodecConfig.class.getSimpleName();

    private final Context mContext;
    private final A2dpNativeInterface mA2dpNativeInterface;

    private final CodecConfigRequestQueue mRequestQueue = new CodecConfigRequestQueue();

    /**
     * The codec choice of each connected device that the last chosen codec request on the
     * connection was built from, empty for Automatic.
     */
    private final Map<BluetoothDevice, Optional<BluetoothCodecType>> mAppliedCodecChoices =
            new HashMap<>();

    private long mDisconnectEpoch = 0;

    private final BluetoothCodecConfig[] mCodecConfigPriorities;
    private @CodecPriority int mA2dpSourceCodecPrioritySbc =
            BluetoothCodecConfig.CODEC_PRIORITY_DEFAULT;
    private @CodecPriority int mA2dpSourceCodecPriorityAac =
            BluetoothCodecConfig.CODEC_PRIORITY_DEFAULT;
    private @CodecPriority int mA2dpSourceCodecPriorityAptx =
            BluetoothCodecConfig.CODEC_PRIORITY_DEFAULT;
    private @CodecPriority int mA2dpSourceCodecPriorityAptxHd =
            BluetoothCodecConfig.CODEC_PRIORITY_DEFAULT;
    private @CodecPriority int mA2dpSourceCodecPriorityLdac =
            BluetoothCodecConfig.CODEC_PRIORITY_DEFAULT;
    private @CodecPriority int mA2dpSourceCodecPriorityOpus =
            BluetoothCodecConfig.CODEC_PRIORITY_DEFAULT;
    private @CodecPriority int mA2dpSourceCodecPriorityLhdcv5 =
            BluetoothCodecConfig.CODEC_PRIORITY_DISABLED;

    private BluetoothCodecConfig[] mCodecConfigOffloading = new BluetoothCodecConfig[0];

    A2dpCodecConfig(
            Context context, A2dpNativeInterface a2dpNativeInterface, AudioManager audioManager) {
        mContext = context;
        mA2dpNativeInterface = a2dpNativeInterface;
        mCodecConfigPriorities = assignCodecConfigPriorities();
        mCodecConfigOffloading =
                audioManager.getHwOffloadFormatsSupportedForA2dp().toArray(mCodecConfigOffloading);
    }

    BluetoothCodecConfig[] codecConfigPriorities() {
        return mCodecConfigPriorities;
    }

    BluetoothCodecConfig[] codecConfigOffloading() {
        return mCodecConfigOffloading;
    }

    CodecConfigRequestResult setCodecConfigPreference(
            BluetoothDevice device,
            BluetoothCodecStatus codecStatus,
            BluetoothCodecConfig newCodecConfig) {
        return mRequestQueue.submit(
                device,
                codecStatus,
                new CodecConfigRequest(
                        CodecConfigRequestKind.APP_CODEC_CONFIG,
                        status -> send(device, status, newCodecConfig),
                        null));
    }

    @Override
    public void onCodecStatusReported(
            BluetoothDevice device, CodecStatusReport previous, CodecStatusReport current) {
        mRequestQueue.onCodecStatusReported(device, current.getCodecStatus());
    }

    @Override
    public void onDisconnected(BluetoothDevice device) {
        mRequestQueue.onDisconnected(device);
        synchronized (mAppliedCodecChoices) {
            mDisconnectEpoch++;
            mAppliedCodecChoices.remove(device);
        }
    }

    private CodecConfigRequestResult send(
            BluetoothDevice device,
            BluetoothCodecStatus codecStatus,
            BluetoothCodecConfig newCodecConfig) {
        requireNonNull(codecStatus);

        // Check whether the codecConfig is selectable for this Bluetooth device.
        List<BluetoothCodecConfig> selectableCodecs = codecStatus.getCodecsSelectableCapabilities();
        if (!selectableCodecs.stream().anyMatch(codec -> codec.isMandatoryCodec())) {
            // Do not set codec preference to native if the selectableCodecs not contain mandatory
            // codec. The reason could be remote codec negotiation is not completed yet.
            Log.w(TAG, "setCodecConfigPreference: must have mandatory codec before changing.");
            return CodecConfigRequestResult.NOT_READY;
        }
        if (!codecStatus.isCodecConfigSelectable(newCodecConfig)) {
            Log.w(
                    TAG,
                    "setCodecConfigPreference: invalid codec " + Objects.toString(newCodecConfig));
            return CodecConfigRequestResult.NOT_SELECTABLE;
        }

        // Check whether the codecConfig would change current codec config.
        int prioritizedCodecType = getPrioritizedCodecType(newCodecConfig, selectableCodecs);
        BluetoothCodecConfig currentCodecConfig = codecStatus.getCodecConfig();
        if (prioritizedCodecType == currentCodecConfig.getCodecType()
                && (prioritizedCodecType != newCodecConfig.getCodecType()
                        || (currentCodecConfig.similarCodecFeedingParameters(newCodecConfig)
                                && currentCodecConfig.sameCodecSpecificParameters(
                                        newCodecConfig)))) {
            // Same codec with same parameters, no need to send this request to native.
            Log.w(TAG, "setCodecConfigPreference: codec not changed.");
            return CodecConfigRequestResult.UNCHANGED;
        }

        return sendToNative(device, new BluetoothCodecConfig[] {newCodecConfig});
    }

    private CodecConfigRequestResult sendToNative(
            BluetoothDevice device, BluetoothCodecConfig[] codecConfigArray) {
        return mA2dpNativeInterface.setCodecConfigPreference(device, codecConfigArray)
                ? CodecConfigRequestResult.SENT
                : CodecConfigRequestResult.REJECTED_BY_STACK;
    }

    /**
     * Requests {@code level} of the running codec, with every other parameter of the running
     * config. When the request waits for a codec report, {@code onDeferredOutcome} gets its
     * outcome, which is NOT_SELECTABLE when the connection switched codec while it waited.
     */
    CodecConfigRequestResult requestQualityLevel(
            BluetoothDevice device,
            BluetoothCodecStatus codecStatus,
            CodecQualityLevel level,
            Consumer<CodecConfigRequestResult> onDeferredOutcome) {
        BluetoothCodecType levelCodec = codecStatus.getCodecConfig().getExtendedCodecType();
        return mRequestQueue.submit(
                device,
                codecStatus,
                new CodecConfigRequest(
                        CodecConfigRequestKind.QUALITY_LEVEL,
                        status ->
                                Objects.equals(
                                                status.getCodecConfig().getExtendedCodecType(),
                                                levelCodec)
                                        ? send(
                                                device,
                                                status,
                                                buildFromRunningConfig(status)
                                                        .setCodecSpecific1(
                                                                level.getCodecSpecific1())
                                                        .build())
                                        : CodecConfigRequestResult.NOT_SELECTABLE,
                        onDeferredOutcome));
    }

    /**
     * Requests the PCM format that the running codec offers for {@code format}. When the result is
     * SENT or WAITING_FOR_REPORT, {@code onDone} runs once the request is done.
     */
    CodecConfigRequestResult requestPcmFormat(
            BluetoothDevice device,
            BluetoothCodecStatus codecStatus,
            AudioFormat format,
            Runnable onDone) {
        return mRequestQueue.submit(
                device,
                codecStatus,
                new CodecConfigRequest(
                        CodecConfigRequestKind.PCM_FORMAT,
                        status -> send(device, status, buildPcmFormatRequest(status, format)),
                        null,
                        onDone));
    }

    private static BluetoothCodecConfig buildPcmFormatRequest(
            BluetoothCodecStatus codecStatus, AudioFormat format) {
        BluetoothCodecConfig running = codecStatus.getCodecConfig();
        A2dpPcmFormats offered = A2dpPcmFormats.offeredByRunningCodec(codecStatus);
        return buildFromRunningConfig(codecStatus)
                .setSampleRate(
                        offered.findCodecSampleRateFor(format.getSampleRate())
                                .orElse(running.getSampleRate()))
                .setBitsPerSample(
                        offered.findCodecBitsPerSampleFor(format.getEncoding())
                                .orElse(running.getBitsPerSample()))
                .build();
    }

    /**
     * Starts a request with every parameter of the running config. The request uses the priority
     * reported for the running codec, so it does not change the codec used by the connection.
     */
    private static BluetoothCodecConfig.Builder buildFromRunningConfig(
            BluetoothCodecStatus codecStatus) {
        BluetoothCodecConfig running = codecStatus.getCodecConfig();
        return new BluetoothCodecConfig.Builder()
                .setExtendedCodecType(running.getExtendedCodecType())
                .setCodecPriority(running.getCodecPriority())
                .setSampleRate(running.getSampleRate())
                .setBitsPerSample(running.getBitsPerSample())
                .setChannelMode(running.getChannelMode())
                .setCodecSpecific1(running.getCodecSpecific1())
                .setCodecSpecific2(running.getCodecSpecific2())
                .setCodecSpecific3(running.getCodecSpecific3())
                .setCodecSpecific4(running.getCodecSpecific4());
    }

    /**
     * Requests the codec priorities that put the codec {@code chosenCodec} returns on top while the
     * device offers it, and the default codec priorities otherwise or for null, which is Automatic.
     * {@code chosenCodec} is read when the request is sent, so a request that waited for a codec
     * report sends the latest choice. The request is built from the codec status it is sent with.
     *
     * <p>A codec that an app, the developer options or the low latency mode put on top keeps its
     * priority until the choice changes: the request lowers or replaces a codec running at the
     * highest priority only for a choice other than the one the last request on the connection was
     * built from.
     */
    CodecConfigRequestResult requestChosenCodec(
            BluetoothDevice device,
            BluetoothCodecStatus codecStatus,
            Supplier<BluetoothCodecType> chosenCodec) {
        return mRequestQueue.submit(
                device,
                codecStatus,
                new CodecConfigRequest(
                        CodecConfigRequestKind.CHOSEN_CODEC,
                        status -> sendChosenCodec(device, status, chosenCodec.get()),
                        null));
    }

    private CodecConfigRequestResult sendChosenCodec(
            BluetoothDevice device,
            BluetoothCodecStatus codecStatus,
            @Nullable BluetoothCodecType chosenCodec) {
        List<BluetoothCodecConfig> selectableCodecs = codecStatus.getCodecsSelectableCapabilities();
        BluetoothCodecConfig running = codecStatus.getCodecConfig();
        if (running == null
                || selectableCodecs.stream().noneMatch(BluetoothCodecConfig::isMandatoryCodec)) {
            Log.w(TAG, "sendChosenCodec: must have mandatory codec before changing.");
            return CodecConfigRequestResult.NOT_READY;
        }
        Optional<BluetoothCodecType> choice = Optional.ofNullable(chosenCodec);
        final long disconnectEpoch;
        final Optional<BluetoothCodecType> appliedChoice;
        synchronized (mAppliedCodecChoices) {
            disconnectEpoch = mDisconnectEpoch;
            appliedChoice = mAppliedCodecChoices.get(device);
        }
        boolean isNewChoice = !choice.equals(appliedChoice);
        boolean isChosenCodecOffered =
                chosenCodec != null
                        && selectableCodecs.stream()
                                .anyMatch(
                                        codec -> chosenCodec.equals(codec.getExtendedCodecType()));
        boolean runsChosenCodec =
                isChosenCodecOffered && chosenCodec.equals(running.getExtendedCodecType());
        boolean runsOnTop =
                running.getCodecPriority() == BluetoothCodecConfig.CODEC_PRIORITY_HIGHEST;
        CodecConfigRequestResult result;
        if (runsOnTop && !runsChosenCodec && !isNewChoice) {
            Log.i(TAG, "sendChosenCodec: another request put the running codec on top.");
            result = CodecConfigRequestResult.UNCHANGED;
        } else if (isChosenCodecOffered && !runsChosenCodec) {
            result =
                    sendCodecPriority(
                            device,
                            new BluetoothCodecConfig.Builder().setExtendedCodecType(chosenCodec),
                            BluetoothCodecConfig.CODEC_PRIORITY_HIGHEST);
        } else if (runsOnTop != runsChosenCodec) {
            result =
                    sendCodecPriority(
                            device,
                            buildFromRunningConfig(codecStatus),
                            runsChosenCodec
                                    ? BluetoothCodecConfig.CODEC_PRIORITY_HIGHEST
                                    : BluetoothCodecConfig.CODEC_PRIORITY_DEFAULT);
        } else {
            result = CodecConfigRequestResult.UNCHANGED;
        }
        if (result != CodecConfigRequestResult.REJECTED_BY_STACK) {
            synchronized (mAppliedCodecChoices) {
                if (mDisconnectEpoch == disconnectEpoch) {
                    mAppliedCodecChoices.put(device, choice);
                }
            }
        }
        return result;
    }

    private CodecConfigRequestResult sendCodecPriority(
            BluetoothDevice device,
            BluetoothCodecConfig.Builder codec,
            @CodecPriority int priority) {
        return sendToNative(
                device, new BluetoothCodecConfig[] {codec.setCodecPriority(priority).build()});
    }

    void enableOptionalCodecs(BluetoothDevice device, BluetoothCodecStatus currentCodecStatus) {
        if (currentCodecStatus != null && !currentCodecStatus.getCodecConfig().isMandatoryCodec()) {
            Log.i(
                    TAG,
                    "enableOptionalCodecs: already using optional codec "
                            + BluetoothCodecConfig.getCodecName(
                                    currentCodecStatus.getCodecConfig().getCodecType()));
            if (!Flags.synchronizeCodecPreferencesAndPriority()) {
                return;
            }

            // Check if the priority of the mandatory codec is set to default.
            for (BluetoothCodecConfig codecConfig :
                    currentCodecStatus.getCodecsSelectableCapabilities()) {
                if (codecConfig.isMandatoryCodec()
                        && codecConfig.getCodecPriority()
                                != BluetoothCodecConfig.CODEC_PRIORITY_HIGHEST) {
                    Log.i(
                            TAG,
                            "enableOptionalCodecs: mandatory codec priority already set to"
                                    + " default.");
                    return;
                }
            }
            Log.i(
                    TAG,
                    "enableOptionalCodecs: incorrect mandatory codec priority, set codec"
                            + " again");
        }

        BluetoothCodecConfig[] codecConfigArray = assignCodecConfigPriorities();
        if (codecConfigArray == null) {
            return;
        }

        // Set the mandatory codec's priority to default, and remove the rest
        for (int i = 0; i < codecConfigArray.length; i++) {
            BluetoothCodecConfig codecConfig = codecConfigArray[i];
            if (!codecConfig.isMandatoryCodec()) {
                codecConfigArray[i] = null;
            }
        }

        requestCodecPriorities(
                device,
                currentCodecStatus,
                CodecConfigRequestKind.OPTIONAL_CODECS,
                codecConfigArray);
    }

    void disableOptionalCodecs(BluetoothDevice device, BluetoothCodecStatus currentCodecStatus) {
        BluetoothCodecConfig currentCodecConfig = currentCodecStatus.getCodecConfig();
        if (currentCodecConfig != null && currentCodecConfig.isMandatoryCodec()) {
            Log.i(TAG, "disableOptionalCodecs: already using mandatory codec.");
            if (!Flags.synchronizeCodecPreferencesAndPriority()) {
                return;
            }

            // Check if the mandatory codec has the highest priority
            if (currentCodecConfig.getCodecPriority()
                    == BluetoothCodecConfig.CODEC_PRIORITY_HIGHEST) {
                Log.i(
                        TAG,
                        "disableOptionalCodecs: mandatory codec priority already set to"
                                + " highest.");
                return;
            }
            Log.i(
                    TAG,
                    "disableOptionalCodecs: incorrect mandatory codec priority, set codec"
                            + " again");
        }

        BluetoothCodecConfig[] codecConfigArray = assignCodecConfigPriorities();
        if (codecConfigArray == null) {
            return;
        }
        // Set the mandatory codec's priority to highest, and remove the rest
        for (int i = 0; i < codecConfigArray.length; i++) {
            BluetoothCodecConfig codecConfig = codecConfigArray[i];
            if (codecConfig.isMandatoryCodec()) {
                codecConfig.setCodecPriority(BluetoothCodecConfig.CODEC_PRIORITY_HIGHEST);
            } else {
                codecConfigArray[i] = null;
            }
        }
        requestCodecPriorities(
                device,
                currentCodecStatus,
                CodecConfigRequestKind.OPTIONAL_CODECS,
                codecConfigArray);
    }

    /** Requests the codec priorities in {@code codecConfigArray}. */
    private void requestCodecPriorities(
            BluetoothDevice device,
            BluetoothCodecStatus codecStatus,
            CodecConfigRequestKind kind,
            BluetoothCodecConfig[] codecConfigArray) {
        CodecConfigRequestResult result =
                mRequestQueue.submit(
                        device,
                        codecStatus,
                        new CodecConfigRequest(
                                kind,
                                unusedStatus -> sendToNative(device, codecConfigArray),
                                null));
        Log.i(TAG, kind + " request for " + device + ": " + result);
    }

    // Get the codec type of the highest priority of selectableCodecs and codecConfig.
    private static int getPrioritizedCodecType(
            BluetoothCodecConfig codecConfig, List<BluetoothCodecConfig> selectableCodecs) {
        BluetoothCodecConfig prioritizedCodecConfig = codecConfig;
        for (BluetoothCodecConfig config : selectableCodecs) {
            if (prioritizedCodecConfig == null) {
                prioritizedCodecConfig = config;
            }
            if (config.getCodecPriority() > prioritizedCodecConfig.getCodecPriority()) {
                prioritizedCodecConfig = config;
            }
        }
        return prioritizedCodecConfig.getCodecType();
    }

    // Assign the A2DP Source codec config priorities
    private BluetoothCodecConfig[] assignCodecConfigPriorities() {
        Resources resources = mContext.getResources();
        if (resources == null) {
            return null;
        }

        int value;
        try {
            value =
                    SystemProperties.getInt(
                            "bluetooth.a2dp.source.sbc_priority.config",
                            resources.getInteger(R.integer.a2dp_source_codec_priority_sbc));
        } catch (NotFoundException e) {
            value = BluetoothCodecConfig.CODEC_PRIORITY_DEFAULT;
        }
        if ((value >= BluetoothCodecConfig.CODEC_PRIORITY_DISABLED)
                && (value < BluetoothCodecConfig.CODEC_PRIORITY_HIGHEST)) {
            mA2dpSourceCodecPrioritySbc = value;
        }

        try {
            value =
                    SystemProperties.getInt(
                            "bluetooth.a2dp.source.aac_priority.config",
                            resources.getInteger(R.integer.a2dp_source_codec_priority_aac));
        } catch (NotFoundException e) {
            value = BluetoothCodecConfig.CODEC_PRIORITY_DEFAULT;
        }
        if ((value >= BluetoothCodecConfig.CODEC_PRIORITY_DISABLED)
                && (value < BluetoothCodecConfig.CODEC_PRIORITY_HIGHEST)) {
            mA2dpSourceCodecPriorityAac = value;
        }

        try {
            value =
                    SystemProperties.getInt(
                            "bluetooth.a2dp.source.aptx_priority.config",
                            resources.getInteger(R.integer.a2dp_source_codec_priority_aptx));
        } catch (NotFoundException e) {
            value = BluetoothCodecConfig.CODEC_PRIORITY_DEFAULT;
        }
        if ((value >= BluetoothCodecConfig.CODEC_PRIORITY_DISABLED)
                && (value < BluetoothCodecConfig.CODEC_PRIORITY_HIGHEST)) {
            mA2dpSourceCodecPriorityAptx = value;
        }

        try {
            value =
                    SystemProperties.getInt(
                            "bluetooth.a2dp.source.aptx_hd_priority.config",
                            resources.getInteger(R.integer.a2dp_source_codec_priority_aptx_hd));
        } catch (NotFoundException e) {
            value = BluetoothCodecConfig.CODEC_PRIORITY_DEFAULT;
        }
        if ((value >= BluetoothCodecConfig.CODEC_PRIORITY_DISABLED)
                && (value < BluetoothCodecConfig.CODEC_PRIORITY_HIGHEST)) {
            mA2dpSourceCodecPriorityAptxHd = value;
        }

        try {
            value =
                    SystemProperties.getInt(
                            "bluetooth.a2dp.source.ldac_priority.config",
                            resources.getInteger(R.integer.a2dp_source_codec_priority_ldac));
        } catch (NotFoundException e) {
            value = BluetoothCodecConfig.CODEC_PRIORITY_DEFAULT;
        }
        if ((value >= BluetoothCodecConfig.CODEC_PRIORITY_DISABLED)
                && (value < BluetoothCodecConfig.CODEC_PRIORITY_HIGHEST)) {
            mA2dpSourceCodecPriorityLdac = value;
        }

        try {
            value = resources.getInteger(R.integer.a2dp_source_codec_priority_opus);
        } catch (NotFoundException e) {
            value = BluetoothCodecConfig.CODEC_PRIORITY_DEFAULT;
        }
        if ((value >= BluetoothCodecConfig.CODEC_PRIORITY_DISABLED)
                && (value < BluetoothCodecConfig.CODEC_PRIORITY_HIGHEST)) {
            mA2dpSourceCodecPriorityOpus = value;
        }

        // LHDCv5 codec is not supported on Android 16 Baklava, the audio framework
        // will not recognize the codec type and default to SBC as default
        // configuration, which is often offloaded. This configuration can be overridden
        // by setting the system property for LHDCv5 codec priority, e.g. in case SBC
        // is not offloaded on the platform.
        value =
                SystemProperties.getInt(
                        "bluetooth.a2dp.source.lhdcv5_priority.config",
                        SdkLevel.isAtLeastC()
                                ? 5002
                                : BluetoothCodecConfig.CODEC_PRIORITY_DISABLED);

        if ((value >= BluetoothCodecConfig.CODEC_PRIORITY_DISABLED)
                && (value < BluetoothCodecConfig.CODEC_PRIORITY_HIGHEST)) {
            mA2dpSourceCodecPriorityLhdcv5 = value;
        }

        BluetoothCodecConfig codecConfig;
        BluetoothCodecConfig[] codecConfigArray = new BluetoothCodecConfig[8];
        codecConfig =
                new BluetoothCodecConfig.Builder()
                        .setCodecType(BluetoothCodecConfig.SOURCE_CODEC_TYPE_SBC)
                        .setCodecPriority(mA2dpSourceCodecPrioritySbc)
                        .build();
        codecConfigArray[0] = codecConfig;
        codecConfig =
                new BluetoothCodecConfig.Builder()
                        .setCodecType(BluetoothCodecConfig.SOURCE_CODEC_TYPE_AAC)
                        .setCodecPriority(mA2dpSourceCodecPriorityAac)
                        .build();
        codecConfigArray[1] = codecConfig;
        codecConfig =
                new BluetoothCodecConfig.Builder()
                        .setCodecType(BluetoothCodecConfig.SOURCE_CODEC_TYPE_APTX)
                        .setCodecPriority(mA2dpSourceCodecPriorityAptx)
                        .build();
        codecConfigArray[2] = codecConfig;
        codecConfig =
                new BluetoothCodecConfig.Builder()
                        .setCodecType(BluetoothCodecConfig.SOURCE_CODEC_TYPE_APTX_HD)
                        .setCodecPriority(mA2dpSourceCodecPriorityAptxHd)
                        .build();
        codecConfigArray[3] = codecConfig;
        codecConfig =
                new BluetoothCodecConfig.Builder()
                        .setCodecType(BluetoothCodecConfig.SOURCE_CODEC_TYPE_LDAC)
                        .setCodecPriority(mA2dpSourceCodecPriorityLdac)
                        .build();
        codecConfigArray[4] = codecConfig;
        codecConfig =
                new BluetoothCodecConfig.Builder()
                        .setCodecType(BluetoothCodecConfig.SOURCE_CODEC_TYPE_OPUS)
                        .setCodecPriority(mA2dpSourceCodecPriorityOpus)
                        .build();
        codecConfigArray[5] = codecConfig;
        codecConfig =
                new BluetoothCodecConfig.Builder()
                        .setExtendedCodecType(
                                new BluetoothCodecType(
                                        7, BluetoothCodecType.CODEC_ID_LHDCV5, "LHDCV5"))
                        .setCodecPriority(mA2dpSourceCodecPriorityLhdcv5)
                        .build();
        codecConfigArray[6] = codecConfig;
        codecConfig =
                new BluetoothCodecConfig.Builder()
                        .setCodecType(BluetoothCodecConfig.SOURCE_CODEC_TYPE_SBC)
                        .setCodecPriority(mA2dpSourceCodecPrioritySbc)
                        .setCodecSpecific1(0x1337)
                        .build();
        codecConfigArray[7] = codecConfig;

        return codecConfigArray;
    }

    public void switchCodecByBufferSize(
            BluetoothDevice device, boolean isLowLatency, BluetoothCodecStatus currentCodecStatus) {
        if (Flags.a2dpHandleSaReconfigInNative()) {
            throw new IllegalStateException("Reconfig is in native");
        }
        int currentCodecType = currentCodecStatus.getCodecConfig().getCodecType();
        if ((isLowLatency && currentCodecType == BluetoothCodecConfig.SOURCE_CODEC_TYPE_OPUS)
                || (!isLowLatency
                        && currentCodecType != BluetoothCodecConfig.SOURCE_CODEC_TYPE_OPUS)) {
            return;
        }
        BluetoothCodecConfig[] codecConfigArray = assignCodecConfigPriorities();
        for (int i = 0; i < codecConfigArray.length; i++) {
            BluetoothCodecConfig codecConfig = codecConfigArray[i];
            if (codecConfig.getCodecType() == BluetoothCodecConfig.SOURCE_CODEC_TYPE_OPUS) {
                if (isLowLatency) {
                    codecConfig.setCodecPriority(BluetoothCodecConfig.CODEC_PRIORITY_HIGHEST);
                } else {
                    codecConfig.setCodecPriority(BluetoothCodecConfig.CODEC_PRIORITY_DISABLED);
                }
            } else {
                codecConfigArray[i] = null;
            }
        }
        requestCodecPriorities(
                device,
                currentCodecStatus,
                CodecConfigRequestKind.LOW_LATENCY_CODEC,
                codecConfigArray);
    }
}
