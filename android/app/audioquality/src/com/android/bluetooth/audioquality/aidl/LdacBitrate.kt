/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality.aidl

import android.os.BadParcelableException
import android.os.Parcel
import android.os.Parcelable

/**
 * Length of an LDAC frame in bytes, its frame header included. It sets the bitrate LDAC sends at
 * every sample rate exactly, see [LdacBitrateScale.values].
 */
@JvmInline
value class LdacFrameLength(val bytes: Int) : Comparable<LdacFrameLength> {
    override fun compareTo(other: LdacFrameLength) = bytes.compareTo(other.bytes)
}

/** Sample rates at which LDAC sends one bitrate per frame length. */
enum class LdacRateFamily(internal val parcelTag: Int) {
    /** 44.1, 88.2 and 176.4 kHz */
    KHZ_44_1(parcelTag = 1),

    /** 48 and 96 kHz, and every other sample rate */
    KHZ_48(parcelTag = 2);

    companion object {
        /** The family listed first, whose frame lengths both families take once they are synced. */
        val leading = KHZ_48
    }
}

/** A value for each [LdacRateFamily]. */
data class LdacPerRateFamily<out T>(val at44_1kHz: T, val at48kHz: T) {
    operator fun get(family: LdacRateFamily): T =
        when (family) {
            LdacRateFamily.KHZ_44_1 -> at44_1kHz
            LdacRateFamily.KHZ_48 -> at48kHz
        }

    fun <R> map(transform: (T) -> R) = LdacPerRateFamily(transform(at44_1kHz), transform(at48kHz))
}

/** These values with [value] in place of the value for [family]. */
fun <T> LdacPerRateFamily<T>.with(family: LdacRateFamily, value: T) =
    when (family) {
        LdacRateFamily.KHZ_44_1 -> copy(at44_1kHz = value)
        LdacRateFamily.KHZ_48 -> copy(at48kHz = value)
    }

/** These values with [value] in place of the value for each of [families]. */
fun <T> LdacPerRateFamily<T>.with(families: Iterable<LdacRateFamily>, value: T) =
    families.fold(this) { values, family -> values.with(family, value) }

/** The lowest and highest frame length LDAC Adaptive moves between. */
data class LdacFrameRange(val min: LdacFrameLength, val max: LdacFrameLength) {
    init {
        require(min <= max) { "LDAC frame range from $min to $max" }
    }

    operator fun get(end: LdacRangeEnd): LdacFrameLength =
        when (end) {
            LdacRangeEnd.LOWEST -> min
            LdacRangeEnd.HIGHEST -> max
        }

    /** This range with [end] at [frameLength], or as far towards it as the other end allows. */
    fun withEndAt(end: LdacRangeEnd, frameLength: LdacFrameLength) =
        when (end) {
            LdacRangeEnd.LOWEST -> copy(min = minOf(frameLength, max))
            LdacRangeEnd.HIGHEST -> copy(max = maxOf(frameLength, min))
        }
}

/** An end of an [LdacFrameRange], set by one handle of a slider over the range. */
enum class LdacRangeEnd {
    LOWEST,
    HIGHEST,
}

/**
 * A level LDAC hardware offload runs at outside its adaptive mode. [LdacOffloadFrameLengths] has
 * the frame length LDAC encodes at each level.
 */
enum class LdacOffloadLevel(internal val parcelTag: Int) {
    HIGH(parcelTag = 1),
    MID(parcelTag = 2),
    LOW(parcelTag = 3),
}

/**
 * What one slider sets of the LDAC bitrate for a headset, see [LdacQuality.buildSelection]. A
 * hardware offload selection is an [Offload] level. A frame length does not fit it.
 */
sealed class LdacBitrateSelection(internal val kind: LdacSelectionKind) {
    /** The frame length the software encoder runs at while Adaptive is off. */
    data class Fixed(val frameLength: LdacFrameLength) :
        LdacBitrateSelection(LdacSelectionKind.FIXED)

    /** The range the software encoder moves in while Adaptive is on. */
    data class Adaptive(val range: LdacFrameRange) :
        LdacBitrateSelection(LdacSelectionKind.ADAPTIVE)

    /** The level hardware offload runs at while Adaptive is off. */
    data class Offload(val level: LdacOffloadLevel) :
        LdacBitrateSelection(LdacSelectionKind.OFFLOAD)
}

/** The kinds of [LdacBitrateSelection], one for each subclass. */
internal enum class LdacSelectionKind {
    FIXED,
    ADAPTIVE,
    OFFLOAD,
}

/**
 * The LDAC bitrate set for a headset. The Bluetooth stack stores it for the headset, see
 * [IAudioQuality.setLdacBitrate].
 *
 * @property adaptive whether the software encoder moves within [adaptiveRange] with how strong the
 *   radio link is, and hardware offload runs the adaptive mode
 * @property adaptiveRange the range of each rate family while [adaptive] is on, or null for
 *   [LdacBitrateScale.defaultAdaptiveRange]
 * @property fixedFrameLength the frame length the software encoder runs at for each rate family
 *   while [adaptive] is off
 * @property offloadLevel the level hardware offload runs at while [adaptive] is off
 * @property granularSelection whether the user can set the headset to any frame length, or only to
 *   [LdacBitrateScale.steps]
 * @property syncedRateFamilies whether the user sets both rate families to the same frame lengths
 */
data class LdacBitrate(
    val adaptive: Boolean,
    val adaptiveRange: LdacPerRateFamily<LdacFrameRange?>,
    val fixedFrameLength: LdacPerRateFamily<LdacFrameLength>,
    val offloadLevel: LdacOffloadLevel,
    val granularSelection: Boolean,
    val syncedRateFamilies: Boolean,
) : Parcelable {
    /** This bitrate with both rate families synced to the frame lengths of [family]. */
    fun syncedTo(family: LdacRateFamily) =
        copy(
            syncedRateFamilies = true,
            fixedFrameLength = fixedFrameLength.map { fixedFrameLength[family] },
            adaptiveRange = adaptiveRange.map { adaptiveRange[family] },
        )

    override fun describeContents() = 0

    override fun writeToParcel(out: Parcel, flags: Int) {
        out.writeBoolean(adaptive)
        out.writePerRateFamily(adaptiveRange) { writeOptionalFrameRange(it) }
        out.writePerRateFamily(fixedFrameLength) { writeFrameLength(it) }
        out.writeInt(offloadLevel.parcelTag)
        out.writeBoolean(granularSelection)
        out.writeBoolean(syncedRateFamilies)
    }

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<LdacBitrate> =
            object : Parcelable.Creator<LdacBitrate> {
                override fun createFromParcel(source: Parcel) =
                    LdacBitrate(
                        adaptive = source.readBoolean(),
                        adaptiveRange = source.readPerRateFamily { readOptionalFrameRange() },
                        fixedFrameLength = source.readPerRateFamily { readFrameLength() },
                        offloadLevel = source.readOffloadLevel(),
                        granularSelection = source.readBoolean(),
                        syncedRateFamilies = source.readBoolean(),
                    )

                override fun newArray(size: Int) = arrayOfNulls<LdacBitrate>(size)
            }
    }
}

internal fun Parcel.writeFrameLength(frameLength: LdacFrameLength) = writeInt(frameLength.bytes)

internal fun Parcel.readFrameLength() = LdacFrameLength(readInt())

internal fun Parcel.writeFrameRange(range: LdacFrameRange) {
    writeFrameLength(range.min)
    writeFrameLength(range.max)
}

internal fun Parcel.readFrameRange() =
    LdacFrameRange(min = readFrameLength(), max = readFrameLength())

/** Writes [range], or a null value when the range is unset. */
private fun Parcel.writeOptionalFrameRange(range: LdacFrameRange?) {
    writeBoolean(range != null)
    range?.let { writeFrameRange(it) }
}

private fun Parcel.readOptionalFrameRange(): LdacFrameRange? =
    if (readBoolean()) readFrameRange() else null

internal inline fun <T> Parcel.writePerRateFamily(
    values: LdacPerRateFamily<T>,
    write: Parcel.(T) -> Unit,
) {
    write(values.at44_1kHz)
    write(values.at48kHz)
}

internal inline fun <T> Parcel.readPerRateFamily(read: Parcel.() -> T) =
    LdacPerRateFamily(at44_1kHz = read(), at48kHz = read())

internal fun Parcel.readOffloadLevel(): LdacOffloadLevel {
    val tag = readInt()
    return LdacOffloadLevel.entries.find { it.parcelTag == tag }
        ?: throw BadParcelableException("Unknown LDAC offload level $tag")
}

internal fun Parcel.writeRateFamily(family: LdacRateFamily) = writeInt(family.parcelTag)

internal fun Parcel.readRateFamily(): LdacRateFamily {
    val tag = readInt()
    return LdacRateFamily.entries.find { it.parcelTag == tag }
        ?: throw BadParcelableException("Unknown LDAC rate family $tag")
}
