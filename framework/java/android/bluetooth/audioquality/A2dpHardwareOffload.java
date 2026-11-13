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
import android.os.Parcel;
import android.os.Parcelable;

import com.android.bluetooth.flags.Flags;

import java.util.List;
import java.util.Objects;

/**
 * Which A2DP codecs are encoded in hardware offload by the phone, and which in software. The choice
 * applies to every headset.
 */
@Hide
@SystemApi
@FlaggedApi(Flags.FLAG_AUDIO_QUALITY_API)
public final class A2dpHardwareOffload implements Parcelable {
    private final @NonNull List<BluetoothCodecType> mOffloadableCodecTypes;
    private final @NonNull List<BluetoothCodecType> mOffloadedCodecTypes;
    private final boolean mDisabled;

    /**
     * @param offloadableCodecTypes the codecs encodable in hardware offload by the phone
     * @param offloadedCodecTypes the codecs of {@code offloadableCodecTypes} encoded in hardware
     *     offload
     * @param disabled whether every codec is encoded in software, whatever the choice
     */
    @Hide
    public A2dpHardwareOffload(
            @NonNull List<BluetoothCodecType> offloadableCodecTypes,
            @NonNull List<BluetoothCodecType> offloadedCodecTypes,
            boolean disabled) {
        mOffloadableCodecTypes = List.copyOf(offloadableCodecTypes);
        mOffloadedCodecTypes = List.copyOf(offloadedCodecTypes);
        mDisabled = disabled;
    }

    private A2dpHardwareOffload(@NonNull Parcel in) {
        this(
                in.createTypedArrayList(BluetoothCodecType.CREATOR),
                in.createTypedArrayList(BluetoothCodecType.CREATOR),
                in.readBoolean());
    }

    /**
     * Returns the codecs encodable in hardware offload by the phone. {@link
     * AudioQualityManager#setCodecOffloaded} expects one of them.
     */
    @RequiresNoPermission
    public @NonNull List<BluetoothCodecType> getOffloadableCodecTypes() {
        return mOffloadableCodecTypes;
    }

    /**
     * Returns the codecs encoded in hardware offload by the phone: those chosen for it, and those
     * without a choice that the device offloads by default.
     */
    @RequiresNoPermission
    public @NonNull List<BluetoothCodecType> getOffloadedCodecTypes() {
        return mOffloadedCodecTypes;
    }

    /**
     * Returns whether the developer option sets hardware offload off on a device that supports it,
     * so every codec is encoded in software, whatever the choice. The choice applies again after
     * Bluetooth restarts with hardware offload on. A device without hardware offload support lists
     * no offloadable codec instead.
     */
    @RequiresNoPermission
    public boolean isDisabled() {
        return mDisabled;
    }

    @Override
    public boolean equals(@Nullable Object o) {
        return o instanceof A2dpHardwareOffload other
                && mOffloadableCodecTypes.equals(other.mOffloadableCodecTypes)
                && mOffloadedCodecTypes.equals(other.mOffloadedCodecTypes)
                && mDisabled == other.mDisabled;
    }

    @Override
    public int hashCode() {
        return Objects.hash(mOffloadableCodecTypes, mOffloadedCodecTypes, mDisabled);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(@NonNull Parcel out, int flags) {
        out.writeTypedList(mOffloadableCodecTypes);
        out.writeTypedList(mOffloadedCodecTypes);
        out.writeBoolean(mDisabled);
    }

    public static final @NonNull Creator<A2dpHardwareOffload> CREATOR =
            new Creator<>() {
                public A2dpHardwareOffload createFromParcel(Parcel in) {
                    return new A2dpHardwareOffload(in);
                }

                public A2dpHardwareOffload[] newArray(int size) {
                    return new A2dpHardwareOffload[size];
                }
            };
}
