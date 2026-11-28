/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality.aidl

import android.os.Parcel
import android.os.Parcelable

/**
 * How full the send queue of the software encoder for a headset was during a window of encoder
 * ticks, and whether the stack lost packets or the link held them back. [ISendQueueFlow] emits one
 * reading per window.
 *
 * @property peakPackets the most packets that waited in the send queue at one encoder tick during
 *   the window
 * @property limitPackets the number of packets at which the stack empties the queue (the dynamic
 *   buffer size, 28 by default)
 * @property dropped whether the stack dropped packets during the window: a queue overflow or a drop
 *   in the media data path
 * @property congested whether the media data path held packets back during the window because
 *   L2CAP held 5 of this headset's
 * @property windowMillis the length of the window the reading covers, in milliseconds (500)
 */
data class SendQueueReading(
    val peakPackets: Int,
    val limitPackets: Int,
    val dropped: Boolean,
    val congested: Boolean,
    val windowMillis: Int,
) : Parcelable {
    override fun describeContents() = 0

    override fun writeToParcel(out: Parcel, flags: Int) {
        out.writeInt(peakPackets)
        out.writeInt(limitPackets)
        out.writeBoolean(dropped)
        out.writeBoolean(congested)
        out.writeInt(windowMillis)
    }

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<SendQueueReading> =
            object : Parcelable.Creator<SendQueueReading> {
                override fun createFromParcel(source: Parcel) =
                    SendQueueReading(
                        peakPackets = source.readInt(),
                        limitPackets = source.readInt(),
                        dropped = source.readBoolean(),
                        congested = source.readBoolean(),
                        windowMillis = source.readInt(),
                    )

                override fun newArray(size: Int) = arrayOfNulls<SendQueueReading>(size)
            }
    }
}
