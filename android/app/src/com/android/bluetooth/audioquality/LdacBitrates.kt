/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality

import android.bluetooth.BluetoothDevice
import com.android.bluetooth.a2dp.A2dpService
import com.android.bluetooth.a2dp.LdacFixedBitrate
import com.android.bluetooth.a2dp.ReportedLdacBitrateScale
import com.android.bluetooth.audioquality.aidl.LdacBitrate
import com.android.bluetooth.audioquality.aidl.LdacBitrateScale
import com.android.bluetooth.audioquality.aidl.LdacFrameLength
import com.android.bluetooth.audioquality.aidl.LdacFrameRange
import com.android.bluetooth.audioquality.aidl.LdacOffloadLevel
import com.android.bluetooth.audioquality.aidl.LdacPerRateFamily
import com.android.bluetooth.audioquality.aidl.LdacRateFamily
import com.android.bluetooth.storage.LdacBitrateSettings

/** The hardware offload level for a headset without a stored one: the highest, as stock LDAC. */
private val defaultOffloadLevel = LdacOffloadLevel.HIGH

/**
 * The bitrate for a headset without a stored one: Adaptive, as stock LDAC, and once Adaptive is off
 * the frame length of [defaultOffloadLevel].
 */
internal val ReportedLdacBitrateScale.defaultLdacBitrate
    get() =
        LdacBitrate(
            adaptive = true,
            adaptiveRange = perRateFamily { null },
            fixedFrameLength = perRateFamily { offloadFrameLengths[defaultOffloadLevel] },
            offloadLevel = defaultOffloadLevel,
            granularSelection = false,
            syncedRateFamilies = true,
        )

/**
 * Which values a headset accepts, with the steps of the encoder in use, or null while the link
 * limit is unknown.
 */
internal fun ReportedLdacBitrateScale.toScale(encodedInHardware: Boolean): LdacBitrateScale? =
    linkLimit?.let { linkLimit ->
        LdacBitrateScale(
            values = values,
            steps =
                if (encodedInHardware) {
                    LdacOffloadLevel.entries.map(offloadFrameLengths::get).sorted()
                } else {
                    steps
                },
            linkLimit = linkLimit,
            defaultAdaptiveRange = defaultAdaptiveRange,
            offloadFrameLengths = offloadFrameLengths,
        )
    }

/**
 * Sets the LDAC bitrate for [device] to [bitrate] in the native stack, an unset range of Adaptive
 * to the default range in [scale].
 *
 * @return false when the native stack does not have an LDAC codec for [device]
 */
internal fun A2dpService.sendLdacBitrate(
    device: BluetoothDevice,
    bitrate: LdacBitrate,
    scale: ReportedLdacBitrateScale,
): Boolean =
    if (bitrate.adaptive) {
        setLdacAdaptiveBitrate(
            device,
            bitrate.adaptiveRange.map { it ?: scale.defaultAdaptiveRange },
        )
    } else {
        setLdacFixedBitrate(
            device,
            LdacFixedBitrate(
                frameLength = bitrate.fixedFrameLength,
                offloadLevel = bitrate.offloadLevel,
            ),
        )
    }

internal fun LdacBitrate.toSettings(): LdacBitrateSettings =
    LdacBitrateSettings.newBuilder()
        .setAdaptive(adaptive)
        .setRate44100Hz(rateFamilySettings(LdacRateFamily.KHZ_44_1))
        .setRate48000Hz(rateFamilySettings(LdacRateFamily.KHZ_48))
        .setOffloadLevel(offloadLevel.toSettings())
        .setGranularSelection(granularSelection)
        .setSyncedRateFamilies(syncedRateFamilies)
        .build()

private fun LdacBitrate.rateFamilySettings(family: LdacRateFamily): LdacBitrateSettings.RateFamily {
    val range = adaptiveRange[family]
    return LdacBitrateSettings.RateFamily.newBuilder()
        .setFixedFrameBytes(fixedFrameLength[family].bytes)
        .apply { range?.let { setAdaptiveRange(it.toSettings()) } }
        .build()
}

private fun LdacFrameRange.toSettings() =
    LdacBitrateSettings.FrameRange.newBuilder()
        .setMinFrameBytes(min.bytes)
        .setMaxFrameBytes(max.bytes)
        .build()

private fun LdacOffloadLevel.toSettings() =
    when (this) {
        LdacOffloadLevel.HIGH -> LdacBitrateSettings.OffloadLevel.OFFLOAD_LEVEL_HIGH
        LdacOffloadLevel.MID -> LdacBitrateSettings.OffloadLevel.OFFLOAD_LEVEL_MID
        LdacOffloadLevel.LOW -> LdacBitrateSettings.OffloadLevel.OFFLOAD_LEVEL_LOW
    }

/** Whether LDAC encodes every frame length of this bitrate, by [scale]. */
internal fun LdacBitrate.isEncodedIn(scale: ReportedLdacBitrateScale): Boolean =
    LdacRateFamily.entries.all { family ->
        fixedFrameLength[family] in scale.values.frameLengths &&
            adaptiveRange[family].let { it == null || it.isEncodedIn(scale) }
    }

private fun LdacFrameRange.isEncodedIn(scale: ReportedLdacBitrateScale) =
    min in scale.values.frameLengths && max in scale.values.frameLengths

/**
 * Reads the stored bitrate. A missing field, one that reads as empty, and a frame length LDAC does
 * not encode by [scale] use the default of [scale].
 */
internal fun LdacBitrateSettings.toLdacBitrate(scale: ReportedLdacBitrateScale): LdacBitrate {
    val default = scale.defaultLdacBitrate
    return LdacBitrate(
        adaptive = adaptive,
        adaptiveRange =
            perRateFamily { family ->
                rateFamily(family).readAdaptiveRange()?.takeIf { it.isEncodedIn(scale) }
            },
        fixedFrameLength =
            perRateFamily { family ->
                rateFamily(family).readFixedFrameLength()?.takeIf {
                    it in scale.values.frameLengths
                } ?: default.fixedFrameLength[family]
            },
        offloadLevel = offloadLevel.toLdacOffloadLevel() ?: default.offloadLevel,
        granularSelection = granularSelection,
        syncedRateFamilies = syncedRateFamilies,
    )
}

private inline fun <T> perRateFamily(valueOf: (LdacRateFamily) -> T) =
    LdacPerRateFamily(
        at44_1kHz = valueOf(LdacRateFamily.KHZ_44_1),
        at48kHz = valueOf(LdacRateFamily.KHZ_48),
    )

private fun LdacBitrateSettings.rateFamily(family: LdacRateFamily) =
    when (family) {
        LdacRateFamily.KHZ_44_1 -> rate44100Hz
        LdacRateFamily.KHZ_48 -> rate48000Hz
    }

private fun LdacBitrateSettings.RateFamily.readAdaptiveRange(): LdacFrameRange? =
    adaptiveRange
        .takeIf { hasAdaptiveRange() && it.minFrameBytes <= it.maxFrameBytes }
        ?.let {
            LdacFrameRange(
                min = LdacFrameLength(it.minFrameBytes),
                max = LdacFrameLength(it.maxFrameBytes),
            )
        }

private fun LdacBitrateSettings.RateFamily.readFixedFrameLength(): LdacFrameLength? =
    fixedFrameBytes.takeIf { hasFixedFrameBytes() }?.let(::LdacFrameLength)

private fun LdacBitrateSettings.OffloadLevel.toLdacOffloadLevel(): LdacOffloadLevel? =
    when (this) {
        LdacBitrateSettings.OffloadLevel.OFFLOAD_LEVEL_HIGH -> LdacOffloadLevel.HIGH
        LdacBitrateSettings.OffloadLevel.OFFLOAD_LEVEL_MID -> LdacOffloadLevel.MID
        LdacBitrateSettings.OffloadLevel.OFFLOAD_LEVEL_LOW -> LdacOffloadLevel.LOW
        LdacBitrateSettings.OffloadLevel.OFFLOAD_LEVEL_UNSPECIFIED,
        LdacBitrateSettings.OffloadLevel.UNRECOGNIZED -> null
    }
