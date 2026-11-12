/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package android.bluetooth.audioquality;

import static java.util.Objects.requireNonNull;

import android.annotation.FlaggedApi;
import android.annotation.Hide;
import android.annotation.IntRange;
import android.annotation.NonNull;
import android.annotation.Nullable;
import android.annotation.RequiresNoPermission;
import android.annotation.SystemApi;
import android.bluetooth.BluetoothUtils;
import android.os.Parcel;
import android.os.Parcelable;

import com.android.bluetooth.flags.Flags;

import java.util.Objects;

/**
 * A quality level a headset can be set to on the A2DP codec it uses. The Bluetooth stack defines
 * the levels of each codec.
 */
@Hide
@SystemApi
@FlaggedApi(Flags.FLAG_AUDIO_QUALITY_API)
public final class AudioQualityLevel implements Parcelable {
    /** Bitrate the codec sends at on a level: {@link Fixed} or {@link Adaptive}. */
    public abstract static class Bitrate {
        private static final int PARCEL_NONE = 0;
        private static final int PARCEL_FIXED = 1;
        private static final int PARCEL_ADAPTIVE = 2;

        private Bitrate() {}

        abstract void writeTo(@NonNull Parcel out);

        private static void writeNullableTo(@NonNull Parcel out, @Nullable Bitrate bitrate) {
            if (bitrate == null) {
                out.writeInt(PARCEL_NONE);
            } else {
                bitrate.writeTo(out);
            }
        }

        private static @Nullable Bitrate readFromParcel(@NonNull Parcel in) {
            return switch (in.readInt()) {
                case PARCEL_FIXED -> new Fixed(in.readInt());
                case PARCEL_ADAPTIVE -> new Adaptive();
                default -> null;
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

    private final @NonNull String mId;
    private final @NonNull String mName;
    private final @Nullable Bitrate mBitrate;

    /**
     * @param id identifies the level among the levels of its codec
     * @param name name of the level shown to the user
     * @param bitrate bitrate of the level, or null when the codec does not define one
     */
    @Hide
    public AudioQualityLevel(@NonNull String id, @NonNull String name, @Nullable Bitrate bitrate) {
        mId = id;
        mName = name;
        mBitrate = bitrate;
    }

    private AudioQualityLevel(@NonNull Parcel in) {
        this(
                requireNonNull(in.readString()),
                requireNonNull(in.readString()),
                Bitrate.readFromParcel(in));
    }

    /**
     * Returns the id of the level. The id is the same across builds. {@link
     * AudioQualityManager#setLevel} takes it.
     */
    @RequiresNoPermission
    public @NonNull String getId() {
        return mId;
    }

    /** Returns the name of the level shown to the user, as the Bluetooth stack defines it. */
    @RequiresNoPermission
    public @NonNull String getName() {
        return mName;
    }

    /** Returns the bitrate of the level, or null when the codec does not define one. */
    @RequiresNoPermission
    public @Nullable Bitrate getBitrate() {
        return mBitrate;
    }

    @Override
    public boolean equals(@Nullable Object o) {
        return o instanceof AudioQualityLevel other
                && mId.equals(other.mId)
                && mName.equals(other.mName)
                && Objects.equals(mBitrate, other.mBitrate);
    }

    @Override
    public int hashCode() {
        return Objects.hash(mId, mName, mBitrate);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(@NonNull Parcel out, int flags) {
        BluetoothUtils.writeStringToParcel(out, mId);
        BluetoothUtils.writeStringToParcel(out, mName);
        Bitrate.writeNullableTo(out, mBitrate);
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
