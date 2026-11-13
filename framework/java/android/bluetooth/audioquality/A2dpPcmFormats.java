/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package android.bluetooth.audioquality;

import android.annotation.FlaggedApi;
import android.annotation.Hide;
import android.annotation.NonNull;
import android.annotation.RequiresNoPermission;
import android.annotation.SystemApi;
import android.bluetooth.BluetoothCodecConfig;
import android.bluetooth.BluetoothCodecStatus;
import android.media.AudioFormat;

import com.android.bluetooth.flags.Flags;

import java.util.Arrays;
import java.util.Objects;
import java.util.OptionalInt;

/**
 * The PCM formats an A2DP codec takes as input: the sample rates and the PCM encodings offered by
 * the selectable capability of the codec running on a connection.
 */
@Hide
@SystemApi
@FlaggedApi(Flags.FLAG_AUDIO_QUALITY_API)
public final class A2dpPcmFormats {
    /** A sample rate of an A2DP codec, in Hz and as BluetoothCodecConfig value. */
    private enum SampleRate {
        RATE_44100(44100, BluetoothCodecConfig.SAMPLE_RATE_44100),
        RATE_48000(48000, BluetoothCodecConfig.SAMPLE_RATE_48000),
        RATE_88200(88200, BluetoothCodecConfig.SAMPLE_RATE_88200),
        RATE_96000(96000, BluetoothCodecConfig.SAMPLE_RATE_96000),
        RATE_176400(176400, BluetoothCodecConfig.SAMPLE_RATE_176400),
        RATE_192000(192000, BluetoothCodecConfig.SAMPLE_RATE_192000);

        final int mHz;
        final @BluetoothCodecConfig.SampleRate int mCodecValue;

        SampleRate(int hz, @BluetoothCodecConfig.SampleRate int codecValue) {
            mHz = hz;
            mCodecValue = codecValue;
        }
    }

    /** A bit depth of an A2DP codec, as PCM encoding and as BluetoothCodecConfig value. */
    private enum BitsPerSample {
        BITS_16(AudioFormat.ENCODING_PCM_16BIT, BluetoothCodecConfig.BITS_PER_SAMPLE_16),
        BITS_24(AudioFormat.ENCODING_PCM_24BIT_PACKED, BluetoothCodecConfig.BITS_PER_SAMPLE_24),
        BITS_32(AudioFormat.ENCODING_PCM_32BIT, BluetoothCodecConfig.BITS_PER_SAMPLE_32);

        final int mEncoding;
        final @BluetoothCodecConfig.BitsPerSample int mCodecValue;

        BitsPerSample(int encoding, @BluetoothCodecConfig.BitsPerSample int codecValue) {
            mEncoding = encoding;
            mCodecValue = codecValue;
        }
    }

    private final @BluetoothCodecConfig.SampleRate int mSampleRates;
    private final @BluetoothCodecConfig.BitsPerSample int mBitsPerSample;

    private A2dpPcmFormats(
            @BluetoothCodecConfig.SampleRate int sampleRates,
            @BluetoothCodecConfig.BitsPerSample int bitsPerSample) {
        mSampleRates = sampleRates;
        mBitsPerSample = bitsPerSample;
    }

    /**
     * Returns the PCM formats offered by the codec running in {@code codecStatus}. Without a
     * selectable capability of the running codec, the codec offers the running format only. Without
     * a running codec, it offers none.
     */
    @RequiresNoPermission
    public static @NonNull A2dpPcmFormats offeredByRunningCodec(
            @NonNull BluetoothCodecStatus codecStatus) {
        BluetoothCodecConfig running = codecStatus.getCodecConfig();
        if (running == null) {
            return new A2dpPcmFormats(
                    BluetoothCodecConfig.SAMPLE_RATE_NONE,
                    BluetoothCodecConfig.BITS_PER_SAMPLE_NONE);
        }
        BluetoothCodecConfig offered =
                codecStatus.getCodecsSelectableCapabilities().stream()
                        .filter(
                                codec ->
                                        Objects.equals(
                                                running.getExtendedCodecType(),
                                                codec.getExtendedCodecType()))
                        .findFirst()
                        .orElse(running);
        return new A2dpPcmFormats(offered.getSampleRate(), offered.getBitsPerSample());
    }

    /** Returns the offered sample rates in Hz, from the lowest to the highest. */
    @RequiresNoPermission
    public @NonNull int[] getSampleRates() {
        return Arrays.stream(SampleRate.values())
                .filter(rate -> (mSampleRates & rate.mCodecValue) != 0)
                .mapToInt(rate -> rate.mHz)
                .sorted()
                .toArray();
    }

    /**
     * Returns the offered PCM encodings, each one of the {@code AudioFormat.ENCODING_PCM_} values.
     */
    @RequiresNoPermission
    public @NonNull int[] getEncodings() {
        return Arrays.stream(BitsPerSample.values())
                .filter(bits -> (mBitsPerSample & bits.mCodecValue) != 0)
                .mapToInt(bits -> bits.mEncoding)
                .toArray();
    }

    /**
     * Returns the {@code BluetoothCodecConfig.SAMPLE_RATE_} value of {@code hz} when the codec
     * offers it.
     */
    @Hide
    @RequiresNoPermission
    public @NonNull OptionalInt findCodecSampleRate(int hz) {
        return Arrays.stream(SampleRate.values())
                .filter(rate -> rate.mHz == hz && (mSampleRates & rate.mCodecValue) != 0)
                .mapToInt(rate -> rate.mCodecValue)
                .findFirst();
    }

    /**
     * Returns the {@code BluetoothCodecConfig.BITS_PER_SAMPLE_} value of {@code encoding} when the
     * codec offers it.
     */
    @Hide
    @RequiresNoPermission
    public @NonNull OptionalInt findCodecBitsPerSample(int encoding) {
        return Arrays.stream(BitsPerSample.values())
                .filter(
                        bits ->
                                bits.mEncoding == encoding
                                        && (mBitsPerSample & bits.mCodecValue) != 0)
                .mapToInt(bits -> bits.mCodecValue)
                .findFirst();
    }
}
