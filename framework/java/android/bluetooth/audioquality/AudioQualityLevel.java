/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package android.bluetooth.audioquality;

import android.annotation.FlaggedApi;
import android.annotation.Hide;
import android.annotation.IntRange;
import android.annotation.NonNull;
import android.annotation.Nullable;
import android.annotation.RequiresNoPermission;
import android.annotation.SystemApi;
import android.os.BadParcelableException;
import android.os.Parcel;
import android.os.Parcelable;

import com.android.bluetooth.flags.Flags;

import java.util.Objects;

/**
 * A quality level a headset can be set to on the A2DP codec in use by that headset: one of the
 * encoder modes run by the codec in the Bluetooth stack. {@link AudioQualityManager#setLevel} sets
 * the headset to it.
 */
@Hide
@SystemApi
@FlaggedApi(Flags.FLAG_AUDIO_QUALITY_API)
public final class AudioQualityLevel implements Parcelable {
    /**
     * Bitrate the codec sends at on a level: {@link Fixed}, {@link Variable} or {@link Adaptive}.
     */
    public abstract static class Bitrate {
        private static final int PARCEL_FIXED = 1;
        private static final int PARCEL_VARIABLE = 2;
        private static final int PARCEL_ADAPTIVE = 3;

        private Bitrate() {}

        abstract void writeTo(@NonNull Parcel out);

        private static @NonNull Bitrate readFromParcel(@NonNull Parcel in) {
            int kind = in.readInt();
            return switch (kind) {
                case PARCEL_FIXED -> new Fixed(in.readInt());
                case PARCEL_VARIABLE -> new Variable();
                case PARCEL_ADAPTIVE -> new Adaptive();
                default -> throw new BadParcelableException("Unknown bitrate kind " + kind);
            };
        }

        /** The codec sends at a fixed number of bits per second. */
        public static final class Fixed extends Bitrate {
            private final int mBitsPerSecond;

            @Hide
            public Fixed(@IntRange(from = 1) int bitsPerSecond) {
                mBitsPerSecond = bitsPerSecond;
            }

            /** Returns the bits per second the codec sends at. */
            @RequiresNoPermission
            public @IntRange(from = 1) int getBitsPerSecond() {
                return mBitsPerSecond;
            }

            @Override
            public boolean equals(@Nullable Object o) {
                return o instanceof Fixed other && mBitsPerSecond == other.mBitsPerSecond;
            }

            @Override
            public int hashCode() {
                return Integer.hashCode(mBitsPerSecond);
            }

            @Override
            void writeTo(@NonNull Parcel out) {
                out.writeInt(PARCEL_FIXED);
                out.writeInt(mBitsPerSecond);
            }
        }

        /** The codec follows the sound with its bitrate. */
        public static final class Variable extends Bitrate {
            @Hide
            public Variable() {}

            @Override
            public boolean equals(@Nullable Object o) {
                return o instanceof Variable;
            }

            @Override
            public int hashCode() {
                return Variable.class.hashCode();
            }

            @Override
            void writeTo(@NonNull Parcel out) {
                out.writeInt(PARCEL_VARIABLE);
            }
        }

        /** The codec follows the strength of the radio link with its bitrate. */
        public static final class Adaptive extends Bitrate {
            @Hide
            public Adaptive() {}

            @Override
            public boolean equals(@Nullable Object o) {
                return o instanceof Adaptive;
            }

            @Override
            public int hashCode() {
                return Adaptive.class.hashCode();
            }

            @Override
            void writeTo(@NonNull Parcel out) {
                out.writeInt(PARCEL_ADAPTIVE);
            }
        }
    }

    private final long mQualityMode;
    private final @NonNull Bitrate mBitrate;

    /**
     * @param qualityMode encoder constant of the mode selected by the level
     * @param bitrate bitrate of the level
     */
    @Hide
    public AudioQualityLevel(long qualityMode, @NonNull Bitrate bitrate) {
        mQualityMode = qualityMode;
        mBitrate = bitrate;
    }

    private AudioQualityLevel(@NonNull Parcel in) {
        this(in.readLong(), Bitrate.readFromParcel(in));
    }

    /** Returns the encoder constant of the mode selected by the level. */
    @Hide
    @RequiresNoPermission
    public long getQualityMode() {
        return mQualityMode;
    }

    /** Returns the bitrate of the level. */
    @RequiresNoPermission
    public @NonNull Bitrate getBitrate() {
        return mBitrate;
    }

    @Override
    public boolean equals(@Nullable Object o) {
        return o instanceof AudioQualityLevel other
                && mQualityMode == other.mQualityMode
                && mBitrate.equals(other.mBitrate);
    }

    @Override
    public int hashCode() {
        return Objects.hash(mQualityMode, mBitrate);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(@NonNull Parcel out, int flags) {
        out.writeLong(mQualityMode);
        mBitrate.writeTo(out);
    }

    public static final @NonNull Creator<AudioQualityLevel> CREATOR =
            new Creator<>() {
                public AudioQualityLevel createFromParcel(Parcel in) {
                    return new AudioQualityLevel(in);
                }

                public AudioQualityLevel[] newArray(int size) {
                    return new AudioQualityLevel[size];
                }
            };
}
