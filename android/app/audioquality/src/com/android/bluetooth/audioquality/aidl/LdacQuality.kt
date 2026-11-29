/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality.aidl

import android.os.BadParcelableException
import android.os.Parcel
import android.os.Parcelable
import kotlin.math.abs

/** The bitrate LDAC sends at [frameLength], for each rate family. */
data class LdacFrameBitrate(
    val frameLength: LdacFrameLength,
    val bitrate: LdacPerRateFamily<AudioQualityLevel.Bitrate.Fixed>,
)

/**
 * The bitrates of the frame lengths from [shortest] on, one byte apart, with the bitrate of each in
 * bits per second for each rate family.
 */
class LdacFrameBitrates(
    private val shortest: LdacFrameLength,
    bitsPerSecondAt44_1kHz: IntArray,
    bitsPerSecondAt48kHz: IntArray,
) : AbstractList<LdacFrameBitrate>() {
    private val bitsPerSecond =
        LdacPerRateFamily(at44_1kHz = bitsPerSecondAt44_1kHz, at48kHz = bitsPerSecondAt48kHz)

    init {
        require(bitsPerSecondAt44_1kHz.isNotEmpty()) { "LDAC bitrates without a frame length" }
        require(bitsPerSecondAt44_1kHz.size == bitsPerSecondAt48kHz.size) {
            "LDAC bitrates of ${bitsPerSecondAt44_1kHz.size} and ${bitsPerSecondAt48kHz.size} frames"
        }
    }

    override val size
        get() = bitsPerSecond.at44_1kHz.size

    /** The frame lengths of the bitrates, shortest to longest. */
    val frameLengths: ClosedRange<LdacFrameLength>
        get() = shortest..LdacFrameLength(shortest.bytes + size - 1)

    override fun get(index: Int) =
        LdacFrameBitrate(
            frameLength = LdacFrameLength(shortest.bytes + index),
            bitrate = bitsPerSecond.map { AudioQualityLevel.Bitrate.Fixed(it[index]) },
        )

    /** The bitrate LDAC sends at [frameLength], one of [frameLengths], for [family]. */
    fun bitrateAt(frameLength: LdacFrameLength, family: LdacRateFamily) =
        AudioQualityLevel.Bitrate.Fixed(bitsPerSecond[family][indexOf(frameLength)])

    private fun indexOf(frameLength: LdacFrameLength): Int {
        require(frameLength in frameLengths) {
            "LDAC frame length $frameLength outside $frameLengths"
        }
        return frameLength.bytes - shortest.bytes
    }

    internal fun writeToParcel(out: Parcel) {
        out.writeFrameLength(shortest)
        out.writeIntArray(bitsPerSecond.at44_1kHz)
        out.writeIntArray(bitsPerSecond.at48kHz)
    }
}

/** The frame length LDAC hardware offload encodes at, for each [LdacOffloadLevel]. */
data class LdacOffloadFrameLengths(
    val high: LdacFrameLength,
    val mid: LdacFrameLength,
    val low: LdacFrameLength,
) {
    operator fun get(level: LdacOffloadLevel): LdacFrameLength =
        when (level) {
            LdacOffloadLevel.HIGH -> high
            LdacOffloadLevel.MID -> mid
            LdacOffloadLevel.LOW -> low
        }

    /** The level that encodes at [frameLength], or null when no level encodes at it. */
    fun levelAt(frameLength: LdacFrameLength): LdacOffloadLevel? =
        LdacOffloadLevel.entries.find { this[it] == frameLength }
}

/**
 * What the LDAC bitrate of a headset can be set to, decided by the Bluetooth stack.
 *
 * @property values the bitrate of every frame length the LDAC encoder runs at, shortest first
 * @property steps the frame lengths a headset is set to while [LdacBitrate.granularSelection] is
 *   off: those of the software encoder, or the frame lengths of the [LdacOffloadLevel]s while the
 *   phone encodes LDAC in hardware offload
 * @property linkLimit the longest frame the link of the headset carries
 * @property defaultAdaptiveRange the range of Adaptive while [LdacBitrate.adaptiveRange] is null
 * @property offloadFrameLengths the frame length of each [LdacOffloadLevel]
 */
data class LdacBitrateScale(
    val values: LdacFrameBitrates,
    val steps: List<LdacFrameLength>,
    val linkLimit: LdacFrameLength,
    val defaultAdaptiveRange: LdacFrameRange,
    val offloadFrameLengths: LdacOffloadFrameLengths,
) {
    /** The bitrate LDAC sends at [frameLength], one of [LdacFrameBitrates.frameLengths]. */
    fun bitrateAt(frameLength: LdacFrameLength, family: LdacRateFamily) =
        values.bitrateAt(frameLength, family)

    /**
     * [frameLength] moved to at most [linkLimit] and to at least the shortest of [values]. Below a
     * link limit shorter than every frame length, it is the shortest of [values].
     */
    fun clamp(frameLength: LdacFrameLength): LdacFrameLength =
        frameLength.coerceAtMost(linkLimit).coerceAtLeast(values.frameLengths.start)

    /** [range] with both ends moved as [clamp] moves a frame length. */
    fun clamp(range: LdacFrameRange) =
        LdacFrameRange(min = clamp(range.min), max = clamp(range.max))

    /**
     * The frame length that [offloadFrameLengths] has for [level], after [clamp] limits it to the
     * link limit.
     */
    fun clampOffloadFrameLength(level: LdacOffloadLevel) = clamp(offloadFrameLengths[level])
}

/**
 * The LDAC part of [AudioQuality], while the headset uses LDAC over an open stream or used LDAC at
 * the last connection.
 *
 * @property bitrate the bitrate set for the headset
 * @property scale what [bitrate] can be set to
 * @property encodedInHardware whether the phone encodes LDAC in hardware offload, which applies
 *   [LdacBitrate.offloadLevel] or Adaptive when a stream starts
 * @property encoderBitrate the bitrate the phone encodes at: read from the software encoder, or
 *   from the audio session in hardware offload while [encodedInHardware] is on
 */
data class LdacQuality(
    val bitrate: LdacBitrate,
    val scale: LdacBitrateScale,
    val encodedInHardware: Boolean,
    val encoderBitrate: EncoderBitrateReading,
) : Parcelable {
    private val selectionKind =
        when {
            encodedInHardware -> LdacSelectionKind.OFFLOAD
            bitrate.adaptive -> LdacSelectionKind.ADAPTIVE
            else -> LdacSelectionKind.FIXED
        }

    /**
     * Whether the user sets the headset to any frame length. Hardware offload accepts only the
     * frame lengths of its levels.
     */
    val isGranular
        get() = bitrate.granularSelection && !encodedInHardware

    /**
     * Whether both rate families run at the same frame lengths. Hardware offload runs one level for
     * both.
     */
    val isSynced
        get() = bitrate.syncedRateFamilies || encodedInHardware

    /**
     * Whether the user sets the range Adaptive moves in. Hardware offload runs an adaptive mode of
     * its own.
     */
    val hasAdaptiveRange
        get() = selectionKind == LdacSelectionKind.ADAPTIVE

    /**
     * The frame lengths the user can set, shortest first, up to the link limit: every frame length
     * while [isGranular], otherwise the steps, and with [hasAdaptiveRange] also the ends of the
     * default range.
     */
    val stops: List<LdacFrameLength>
        get() {
            val candidates =
                when {
                    isGranular -> scale.values.map { it.frameLength }
                    hasAdaptiveRange ->
                        scale.steps + scale.defaultAdaptiveRange.let { listOf(it.min, it.max) }
                    else -> scale.steps
                }
            return candidates.filter { it <= scale.linkLimit }.distinct().sorted()
        }

    /**
     * The one of [stops] whose bitrate for [family] is nearest to [target], or null without one.
     */
    fun nearestStop(
        family: LdacRateFamily,
        target: AudioQualityLevel.Bitrate.Fixed,
    ): LdacFrameLength? = stops.nearestTo(family, target)

    /**
     * The one of [stops] whose bitrate for [family] is nearest to [target], or null while [target]
     * lies below the bitrate for [family] at the shortest stop or above the bitrate for [family] at
     * the longest stop.
     */
    fun nearestStopWithin(
        family: LdacRateFamily,
        target: AudioQualityLevel.Bitrate.Fixed,
    ): LdacFrameLength? {
        val stopList = stops
        fun bitsPerSecondAt(stop: LdacFrameLength) = scale.bitrateAt(stop, family).bitsPerSecond
        val shortest = stopList.firstOrNull() ?: return null
        val span = bitsPerSecondAt(shortest)..bitsPerSecondAt(stopList.last())
        return if (target.bitsPerSecond in span) stopList.nearestTo(family, target) else null
    }

    private fun List<LdacFrameLength>.nearestTo(
        family: LdacRateFamily,
        target: AudioQualityLevel.Bitrate.Fixed,
    ): LdacFrameLength? = minByOrNull {
        abs(scale.bitrateAt(it, family).bitsPerSecond - target.bitsPerSecond)
    }

    /** Whether a slider sets [bitrate]. Hardware offload runs Adaptive without a range to set. */
    val showsSliders
        get() = !(encodedInHardware && bitrate.adaptive)

    /**
     * What a slider for [family] sets of [bitrate]: the hardware offload level while
     * [encodedInHardware], otherwise the range of Adaptive or the frame length for [family], moved
     * by [LdacBitrateScale.clamp].
     */
    fun buildSelection(family: LdacRateFamily): LdacBitrateSelection =
        when (selectionKind) {
            LdacSelectionKind.OFFLOAD -> LdacBitrateSelection.Offload(bitrate.offloadLevel)
            LdacSelectionKind.ADAPTIVE ->
                LdacBitrateSelection.Adaptive(
                    scale.clamp(bitrate.adaptiveRange[family] ?: scale.defaultAdaptiveRange)
                )
            LdacSelectionKind.FIXED ->
                LdacBitrateSelection.Fixed(scale.clamp(bitrate.fixedFrameLength[family]))
        }

    /**
     * [bitrate] with [selection] set for each of [families], or null when [selection] is not the
     * kind [buildSelection] gives for this quality. A hardware offload level applies to both
     * families.
     */
    fun withSelection(
        families: Iterable<LdacRateFamily>,
        selection: LdacBitrateSelection,
    ): LdacBitrate? {
        if (selection.kind != selectionKind) return null
        return when (selection) {
            is LdacBitrateSelection.Fixed ->
                bitrate.copy(
                    fixedFrameLength =
                        bitrate.fixedFrameLength.with(families, selection.frameLength)
                )
            is LdacBitrateSelection.Adaptive ->
                bitrate.copy(adaptiveRange = bitrate.adaptiveRange.with(families, selection.range))
            is LdacBitrateSelection.Offload -> bitrate.copy(offloadLevel = selection.level)
        }
    }

    override fun describeContents() = 0

    override fun writeToParcel(out: Parcel, flags: Int) {
        bitrate.writeToParcel(out, flags)
        out.writeBitrateScale(scale)
        out.writeBoolean(encodedInHardware)
        encoderBitrate.writeToParcel(out, flags)
    }

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<LdacQuality> =
            object : Parcelable.Creator<LdacQuality> {
                override fun createFromParcel(source: Parcel) =
                    LdacQuality(
                        bitrate = LdacBitrate.CREATOR.createFromParcel(source),
                        scale = source.readBitrateScale(),
                        encodedInHardware = source.readBoolean(),
                        encoderBitrate = EncoderBitrateReading.CREATOR.createFromParcel(source),
                    )

                override fun newArray(size: Int) = arrayOfNulls<LdacQuality>(size)
            }
    }
}

private fun Parcel.writeBitrateScale(scale: LdacBitrateScale) {
    scale.values.writeToParcel(this)
    writeInt(scale.steps.size)
    scale.steps.forEach { writeFrameLength(it) }
    writeFrameLength(scale.linkLimit)
    writeFrameRange(scale.defaultAdaptiveRange)
    writeFrameLength(scale.offloadFrameLengths.high)
    writeFrameLength(scale.offloadFrameLengths.mid)
    writeFrameLength(scale.offloadFrameLengths.low)
}

private fun Parcel.readBitrateScale() =
    LdacBitrateScale(
        values =
            LdacFrameBitrates(
                shortest = readFrameLength(),
                bitsPerSecondAt44_1kHz = readIntArray(),
                bitsPerSecondAt48kHz = readIntArray(),
            ),
        steps = readEach { readFrameLength() },
        linkLimit = readFrameLength(),
        defaultAdaptiveRange = readFrameRange(),
        offloadFrameLengths =
            LdacOffloadFrameLengths(
                high = readFrameLength(),
                mid = readFrameLength(),
                low = readFrameLength(),
            ),
    )

private fun Parcel.readIntArray(): IntArray =
    createIntArray() ?: throw BadParcelableException("LDAC bitrate scale without bitrates")

/** Reads the count written ahead of the items, then each item, growing the list as items arrive. */
private inline fun <T> Parcel.readEach(readItem: Parcel.() -> T): List<T> = buildList {
    repeat(readInt()) { add(readItem()) }
}
