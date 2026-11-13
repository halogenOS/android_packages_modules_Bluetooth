/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package android.bluetooth.audioquality;

import android.annotation.FlaggedApi;
import android.annotation.Hide;
import android.annotation.NonNull;
import android.annotation.Nullable;
import android.annotation.RequiresNoPermission;
import android.annotation.SystemApi;
import android.bluetooth.BluetoothCodecType;
import android.bluetooth.BluetoothUtils;
import android.os.Parcel;
import android.os.Parcelable;

import com.android.bluetooth.flags.Flags;

import java.util.List;
import java.util.Objects;

/**
 * Audio quality of the A2DP codec used by a headset: the levels of the codec, the one it runs at,
 * and which codecs are encoded in hardware offload by the phone.
 */
@Hide
@SystemApi
@FlaggedApi(Flags.FLAG_AUDIO_QUALITY_API)
public final class AudioQuality implements Parcelable {
    private final @NonNull BluetoothCodecType mCodecType;
    private final @NonNull List<AudioQualityLevel> mLevels;
    private final @Nullable String mCurrentLevelId;
    private final @NonNull A2dpHardwareOffload mHardwareOffload;

    /**
     * @param codecType the codec the headset uses
     * @param levels the levels of the codec, from the level that favours sound quality most to the
     *     one that favours the connection most
     * @param currentLevelId id of the level the codec runs at, or null while the codec runs at a
     *     setting that none of its levels selects
     * @param hardwareOffload which codecs are encoded in hardware offload by the phone
     */
    @Hide
    public AudioQuality(
            @NonNull BluetoothCodecType codecType,
            @NonNull List<AudioQualityLevel> levels,
            @Nullable String currentLevelId,
            @NonNull A2dpHardwareOffload hardwareOffload) {
        mCodecType = codecType;
        mLevels = List.copyOf(levels);
        mCurrentLevelId = currentLevelId;
        mHardwareOffload = hardwareOffload;
    }

    private AudioQuality(@NonNull Parcel in) {
        this(
                BluetoothCodecType.createFromParcel(in),
                in.createTypedArrayList(AudioQualityLevel.CREATOR),
                in.readString(),
                A2dpHardwareOffload.CREATOR.createFromParcel(in));
    }

    /** Returns the codec the headset uses. */
    @RequiresNoPermission
    public @NonNull BluetoothCodecType getCodecType() {
        return mCodecType;
    }

    /**
     * Returns the levels of the codec, from the level that favours sound quality most to the one
     * that favours the connection most. A codec that runs at one fixed quality has an empty list
     * of levels.
     */
    @RequiresNoPermission
    public @NonNull List<AudioQualityLevel> getLevels() {
        return mLevels;
    }

    /**
     * Returns the id of the level the codec runs at, or null while it runs at a setting none of its
     * levels selects, such as the default of the codec before a level is chosen.
     */
    @RequiresNoPermission
    public @Nullable String getCurrentLevelId() {
        return mCurrentLevelId;
    }

    /**
     * Returns which codecs are encoded in hardware offload by the phone. The choice applies to
     * every headset.
     */
    @RequiresNoPermission
    public @NonNull A2dpHardwareOffload getHardwareOffload() {
        return mHardwareOffload;
    }

    @Override
    public boolean equals(@Nullable Object o) {
        return o instanceof AudioQuality other
                && mCodecType.equals(other.mCodecType)
                && mLevels.equals(other.mLevels)
                && Objects.equals(mCurrentLevelId, other.mCurrentLevelId)
                && mHardwareOffload.equals(other.mHardwareOffload);
    }

    @Override
    public int hashCode() {
        return Objects.hash(mCodecType, mLevels, mCurrentLevelId, mHardwareOffload);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(@NonNull Parcel out, int flags) {
        mCodecType.writeToParcel(out, flags);
        out.writeTypedList(mLevels);
        BluetoothUtils.writeStringToParcel(out, mCurrentLevelId);
        mHardwareOffload.writeToParcel(out, flags);
    }

    public static final @NonNull Creator<AudioQuality> CREATOR =
            new Creator<>() {
                public AudioQuality createFromParcel(Parcel in) {
                    return new AudioQuality(in);
                }

                public AudioQuality[] newArray(int size) {
                    return new AudioQuality[size];
                }
            };
}
