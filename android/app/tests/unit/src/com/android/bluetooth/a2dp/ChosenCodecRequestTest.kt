/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.a2dp

import android.bluetooth.BluetoothCodecConfig
import android.bluetooth.BluetoothCodecConfig.CODEC_PRIORITY_DEFAULT
import android.bluetooth.BluetoothCodecConfig.CODEC_PRIORITY_HIGHEST
import android.bluetooth.BluetoothCodecStatus
import android.content.Context
import android.content.res.Resources
import android.media.AudioManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.bluetooth.TestUtils.getTestDevice
import com.android.bluetooth.a2dp.A2dpTestCodecs.AAC
import com.android.bluetooth.a2dp.A2dpTestCodecs.LDAC
import com.android.bluetooth.a2dp.A2dpTestCodecs.SBC
import com.android.bluetooth.a2dp.A2dpTestCodecs.buildCodecConfig
import com.android.bluetooth.a2dp.A2dpTestCodecs.buildCodecStatus
import com.android.bluetooth.a2dp.A2dpTestCodecs.buildCodecStatusReport
import com.android.bluetooth.audioquality.aidl.AudioQualityLevel
import com.android.tests.bluetooth.MockitoRule
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@RunWith(AndroidJUnit4::class)
class ChosenCodecRequestTest {
    @get:Rule val mockitoRule = MockitoRule()

    @Mock private lateinit var context: Context
    @Mock private lateinit var resources: Resources
    @Mock private lateinit var nativeInterface: A2dpNativeInterface
    @Mock private lateinit var audioManager: AudioManager

    private val device = getTestDevice(0x31)

    private lateinit var codecConfig: A2dpCodecConfig

    @Before
    fun setUp() {
        doReturn(resources).whenever(context).resources
        doReturn(true).whenever(nativeInterface).setCodecConfigPreference(any(), any())
        codecConfig = A2dpCodecConfig(context, nativeInterface, audioManager)
    }

    @Test
    fun offeredChosenCodec_whileAnotherCodecRuns_isPutOnTop() {
        val status = buildCodecStatus(buildCodecConfig(LDAC), listOf(SBC, AAC, LDAC))

        assertThat(codecConfig.requestChosenCodec(device, status) { AAC })
            .isEqualTo(CodecConfigRequestResult.SENT)

        val sent = captureSentConfig()
        assertThat(sent.extendedCodecType).isEqualTo(AAC)
        assertThat(sent.codecPriority).isEqualTo(CODEC_PRIORITY_HIGHEST)
    }

    @Test
    fun chosenCodecRunningOnTop_isUnchanged() {
        val status =
            buildCodecStatus(buildCodecConfig(AAC, CODEC_PRIORITY_HIGHEST), listOf(SBC, AAC, LDAC))

        assertThat(codecConfig.requestChosenCodec(device, status) { AAC })
            .isEqualTo(CodecConfigRequestResult.UNCHANGED)
        verify(nativeInterface, never()).setCodecConfigPreference(any(), any())
    }

    @Test
    fun chosenCodecRunningAtDefaultPriority_isRaisedWithItsRunningConfig() {
        val running = buildCodecConfig(AAC, codecSpecific1 = 0x8000)
        val status = buildCodecStatus(running, listOf(SBC, AAC))

        assertThat(codecConfig.requestChosenCodec(device, status) { AAC })
            .isEqualTo(CodecConfigRequestResult.SENT)

        val sent = captureSentConfig()
        assertThat(sent.extendedCodecType).isEqualTo(AAC)
        assertThat(sent.codecPriority).isEqualTo(CODEC_PRIORITY_HIGHEST)
        assertThat(sent.codecSpecific1).isEqualTo(running.codecSpecific1)
        assertThat(sent.sampleRate).isEqualTo(running.sampleRate)
    }

    @Test
    fun chosenCodecNotOffered_keepsTheDefaultPriorities() {
        val status = buildCodecStatus(buildCodecConfig(AAC), listOf(SBC, AAC))

        assertThat(codecConfig.requestChosenCodec(device, status) { LDAC })
            .isEqualTo(CodecConfigRequestResult.UNCHANGED)
        verify(nativeInterface, never()).setCodecConfigPreference(any(), any())
    }

    @Test
    fun chosenCodecNotOffered_whileAnotherCodecRunsOnTop_restoresItsDefaultPriority() {
        val status =
            buildCodecStatus(buildCodecConfig(SBC, CODEC_PRIORITY_HIGHEST), listOf(SBC, AAC))

        assertThat(codecConfig.requestChosenCodec(device, status) { LDAC })
            .isEqualTo(CodecConfigRequestResult.SENT)

        val sent = captureSentConfig()
        assertThat(sent.extendedCodecType).isEqualTo(SBC)
        assertThat(sent.codecPriority).isEqualTo(CODEC_PRIORITY_DEFAULT)
    }

    @Test
    fun automatic_whileThePickedCodecRunsOnTop_restoresItsDefaultPriority() {
        val running = buildCodecConfig(AAC, CODEC_PRIORITY_HIGHEST, codecSpecific1 = 0x8000)
        val status = buildCodecStatus(running, listOf(SBC, AAC, LDAC))

        assertThat(codecConfig.requestChosenCodec(device, status) { null })
            .isEqualTo(CodecConfigRequestResult.SENT)

        val sent = captureSentConfig()
        assertThat(sent.extendedCodecType).isEqualTo(AAC)
        assertThat(sent.codecPriority).isEqualTo(CODEC_PRIORITY_DEFAULT)
        assertThat(sent.codecSpecific1).isEqualTo(running.codecSpecific1)
    }

    @Test
    fun automatic_atDefaultPriorities_isUnchanged() {
        val status = buildCodecStatus(buildCodecConfig(LDAC), listOf(SBC, AAC, LDAC))

        assertThat(codecConfig.requestChosenCodec(device, status) { null })
            .isEqualTo(CodecConfigRequestResult.UNCHANGED)
        verify(nativeInterface, never()).setCodecConfigPreference(any(), any())
    }

    @Test
    fun beforeTheSelectableCodecsIncludeTheMandatoryCodec_isNotReady() {
        val status = buildCodecStatus(buildCodecConfig(LDAC), listOf(LDAC))

        assertThat(codecConfig.requestChosenCodec(device, status) { AAC })
            .isEqualTo(CodecConfigRequestResult.NOT_READY)
        verify(nativeInterface, never()).setCodecConfigPreference(any(), any())
    }

    @Test
    fun withoutARunningCodec_isNotReady() {
        val selectable = listOf(SBC, AAC).map { buildCodecConfig(it) }
        val status = BluetoothCodecStatus(null, selectable, selectable)

        assertThat(codecConfig.requestChosenCodec(device, status) { AAC })
            .isEqualTo(CodecConfigRequestResult.NOT_READY)
        verify(nativeInterface, never()).setCodecConfigPreference(any(), any())
    }

    @Test
    fun qualityLevelWaitingForAReport_isDroppedWhenTheConnectionSwitchedCodec() {
        val ldacStatus = buildCodecStatus(buildCodecConfig(LDAC), listOf(SBC, AAC, LDAC))
        val deferredOutcomes = mutableListOf<CodecConfigRequestResult>()
        codecConfig.requestChosenCodec(device, ldacStatus) { AAC }
        assertThat(
                codecConfig.requestQualityLevel(device, ldacStatus, buildLdacLevel(1000)) {
                    deferredOutcomes += it
                }
            )
            .isEqualTo(CodecConfigRequestResult.WAITING_FOR_REPORT)

        val aacStatus =
            buildCodecStatus(buildCodecConfig(AAC, CODEC_PRIORITY_HIGHEST), listOf(SBC, AAC, LDAC))
        codecConfig.onCodecStatusReported(device, null, buildCodecStatusReport(aacStatus))

        assertThat(deferredOutcomes).containsExactly(CodecConfigRequestResult.NOT_SELECTABLE)
        verify(nativeInterface, times(1)).setCodecConfigPreference(eq(device), any())
    }

    @Test
    fun requestMadeAgainWhileItsKindWaits_waitsBehindTheRequestsMadeSince() {
        val ldacStatus = buildCodecStatus(buildCodecConfig(LDAC), listOf(SBC, AAC, LDAC))
        val ldacReport = buildCodecStatusReport(ldacStatus)
        val appCodecConfig = buildCodecConfig(AAC, CODEC_PRIORITY_HIGHEST)
        codecConfig.setCodecConfigPreference(device, ldacStatus, appCodecConfig)
        codecConfig.requestQualityLevel(device, ldacStatus, buildLdacLevel(1000)) {}
        codecConfig.requestChosenCodec(device, ldacStatus) { SBC }
        codecConfig.requestQualityLevel(device, ldacStatus, buildLdacLevel(2000)) {}

        codecConfig.onCodecStatusReported(device, null, ldacReport)
        codecConfig.onCodecStatusReported(device, ldacReport, ldacReport)

        val sent = captureSentConfigs()
        assertThat(sent).hasSize(3)
        assertThat(sent[0]).isEqualTo(appCodecConfig)
        assertThat(sent[1].extendedCodecType).isEqualTo(SBC)
        assertThat(sent[1].codecPriority).isEqualTo(CODEC_PRIORITY_HIGHEST)
        assertThat(sent[2].extendedCodecType).isEqualTo(LDAC)
        assertThat(sent[2].codecSpecific1).isEqualTo(2000L)
    }

    private fun captureSentConfig(): BluetoothCodecConfig = captureSentConfigs().single()

    private fun captureSentConfigs(): List<BluetoothCodecConfig> {
        val captor = argumentCaptor<Array<BluetoothCodecConfig>>()
        verify(nativeInterface, atLeastOnce())
            .setCodecConfigPreference(eq(device), captor.capture())
        return captor.allValues.map { it.single() }
    }

    private fun buildLdacLevel(qualityMode: Long) =
        CodecQualityLevel(
            level =
                AudioQualityLevel(
                    qualityMode = qualityMode,
                    bitrate = AudioQualityLevel.Bitrate.Fixed(990_000),
                ),
            codecSpecific1 = qualityMode,
        )
}
