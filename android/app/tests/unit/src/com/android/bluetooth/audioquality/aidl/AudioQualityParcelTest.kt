/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality.aidl

import android.bluetooth.BluetoothCodecType
import android.os.Parcel
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.bluetooth.a2dp.A2dpTestCodecs.AAC
import com.android.bluetooth.a2dp.A2dpTestCodecs.LDAC
import com.android.bluetooth.a2dp.A2dpTestCodecs.SBC
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AudioQualityParcelTest {
    @Test
    fun qualityWithChosenCodec_readsBackFromAParcel() {
        val quality = buildQuality(codecs = listOf(AAC, SBC), chosenCodec = LDAC)

        assertThat(quality.parcelAndRead()).isEqualTo(quality)
    }

    @Test
    fun qualityOnAutomatic_readsBackFromAParcel() {
        val quality = buildQuality(codecs = listOf(LDAC, AAC, SBC), chosenCodec = null)

        assertThat(quality.parcelAndRead()).isEqualTo(quality)
    }

    @Test
    fun chosenCodec_isUnavailableOnlyWhileTheHeadsetDoesNotOfferIt() {
        assertThat(buildQuality(listOf(AAC, SBC), chosenCodec = LDAC).isChosenCodecUnavailable)
            .isTrue()
        assertThat(
                buildQuality(listOf(LDAC, AAC, SBC), chosenCodec = LDAC).isChosenCodecUnavailable
            )
            .isFalse()
        assertThat(buildQuality(listOf(AAC, SBC), chosenCodec = null).isChosenCodecUnavailable)
            .isFalse()
    }

    @Test
    fun chosenCodec_whileTheSharedCodecsAreUnknown_isNotUnavailable() {
        val quality = buildQuality(emptyList(), chosenCodec = LDAC, codecType = AAC)

        assertThat(quality.isChosenCodecUnavailable).isFalse()
    }

    private fun buildQuality(
        codecs: List<BluetoothCodecType>,
        chosenCodec: BluetoothCodecType?,
        codecType: BluetoothCodecType = codecs.first(),
    ) =
        AudioQuality(
            codecType = codecType,
            levels =
                listOf(
                    AudioQualityLevel(qualityMode = 1, bitrate = AudioQualityLevel.Bitrate.Variable)
                ),
            currentLevel = null,
            hardwareOffload = A2dpHardwareOffload.Unsupported,
            ldac = null,
            isConnected = true,
            codecs = codecs,
            chosenCodec = chosenCodec,
        )

    private fun AudioQuality.parcelAndRead(): AudioQuality {
        val parcel = Parcel.obtain()
        try {
            writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            return AudioQuality.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
    }
}
