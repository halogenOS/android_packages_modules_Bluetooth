/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.a2dp

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothCodecConfig
import android.bluetooth.BluetoothCodecConfig.CODEC_PRIORITY_DEFAULT
import android.bluetooth.BluetoothCodecConfig.CODEC_PRIORITY_HIGHEST
import android.bluetooth.BluetoothCodecType
import android.bluetooth.BluetoothDevice
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.bluetooth.TestUtils.getTestDevice
import com.android.bluetooth.a2dp.A2dpTestCodecs.AAC
import com.android.bluetooth.a2dp.A2dpTestCodecs.APTX
import com.android.bluetooth.a2dp.A2dpTestCodecs.LDAC
import com.android.bluetooth.a2dp.A2dpTestCodecs.SBC
import com.android.bluetooth.a2dp.A2dpTestCodecs.buildCodecConfig
import com.android.bluetooth.a2dp.A2dpTestCodecs.buildCodecStatus
import com.android.bluetooth.a2dp.A2dpTestCodecs.buildCodecStatusReport
import com.android.bluetooth.audioquality.aidl.AudioQualityLevel
import com.android.bluetooth.btservice.AdapterService
import com.android.bluetooth.storage.BluetoothStorageManager
import com.android.bluetooth.storage.stubStorageFiles
import com.android.tests.bluetooth.MockitoRule
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.mockito.Mock
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.whenever

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalCoroutinesApi::class)
class A2dpServiceCodecChoiceTest {
    @get:Rule val mockitoRule = MockitoRule()
    @get:Rule val tempFolder = TemporaryFolder()

    @Mock private lateinit var adapterService: AdapterService
    @Mock private lateinit var nativeInterface: A2dpNativeInterface

    private val device = getTestDevice(0x52)
    private val dispatcher = UnconfinedTestDispatcher()

    private lateinit var storage: BluetoothStorageManager
    private lateinit var driver: A2dpConnectionDriver

    private val a2dpService
        get() = driver.a2dpService

    @Before
    fun setUp() {
        adapterService.stubStorageFiles(tempFolder.root, device)
        storage = BluetoothStorageManager(adapterService, dispatcher).apply { initialize() }
        doReturn(listOf(LDAC, APTX, AAC, SBC)).whenever(nativeInterface).getSupportedCodecTypes()
        driver = A2dpConnectionDriver(adapterService, nativeInterface, storage)
    }

    @After
    fun tearDown() {
        driver.close()
        storage.cleanup()
    }

    @Test
    fun connection_offeringTheChosenCodec_putsItOnTop() =
        runTest(dispatcher) {
            storage.setA2dpCodecChoice(device, OPTIONAL_CODECS_ON, chosenCodec = AAC)

            driver.connect(device, reportOf(running = buildCodecConfig(LDAC)))

            assertThat(sentPriorities()).containsExactly(SentPriority(AAC, CODEC_PRIORITY_HIGHEST))
        }

    @Test
    fun connection_withoutTheChosenCodec_keepsTheDefaultPriorities() =
        runTest(dispatcher) {
            storage.setA2dpCodecChoice(device, OPTIONAL_CODECS_ON, chosenCodec = LDAC)

            driver.connect(
                device,
                reportOf(running = buildCodecConfig(AAC), selectable = listOf(SBC, AAC)),
            )

            assertThat(sentPriorities()).isEmpty()
        }

    @Test
    fun connection_withTheMandatoryCodecChosen_putsItOnTopThroughTheChosenCodecRequest() =
        runTest(dispatcher) {
            storage.setA2dpCodecChoice(device, OPTIONAL_CODECS_OFF, chosenCodec = null)

            driver.connect(device, reportOf(running = buildCodecConfig(LDAC)))

            assertThat(sentPriorities()).containsExactly(SentPriority(SBC, CODEC_PRIORITY_HIGHEST))
        }

    @Test
    fun connection_levelRequestOfTheOldCodec_waitsBehindTheChosenCodecAndIsDropped() =
        runTest(dispatcher) {
            storage.setA2dpCodecChoice(device, OPTIONAL_CODECS_ON, chosenCodec = AAC)
            storage.setA2dpChosenQualityMode(device, LDAC, LDAC_LEVEL.level.qualityMode)
            val ldacRunning =
                reportOf(running = buildCodecConfig(LDAC)).copy(qualityLevels = listOf(LDAC_LEVEL))

            driver.connect(device, ldacRunning)
            assertThat(sentPriorities()).containsExactly(SentPriority(AAC, CODEC_PRIORITY_HIGHEST))

            driver.reportCodecStatus(
                device,
                reportOf(running = buildCodecConfig(AAC, CODEC_PRIORITY_HIGHEST)),
            )
            assertThat(sentPriorities()).containsExactly(SentPriority(AAC, CODEC_PRIORITY_HIGHEST))
        }

    @Test
    fun setChosenCodec_whileConnected_storesTheChoiceNotifiesAndRequestsIt() =
        runTest(dispatcher) {
            driver.connect(device, reportOf(running = buildCodecConfig(LDAC)))
            val notified = mutableListOf<BluetoothDevice>()
            a2dpService.registerStoredCodecStatusListener { notified += it }

            assertThat(a2dpService.setChosenCodec(device, AAC)).isTrue()

            assertThat(a2dpService.getChosenCodec(device)).isEqualTo(AAC)
            assertThat(notified).containsExactly(device)
            assertThat(sentPriorities()).containsExactly(SentPriority(AAC, CODEC_PRIORITY_HIGHEST))
        }

    @Test
    fun choicesMadeWhileARequestIsInFlight_sendTheLatestStoredChoice() =
        runTest(dispatcher) {
            driver.connect(device, reportOf(running = buildCodecConfig(LDAC)))

            assertThat(a2dpService.setChosenCodec(device, SBC)).isTrue()
            assertThat(a2dpService.setChosenCodec(device, AAC)).isTrue()
            assertThat(a2dpService.setChosenCodec(device, SBC)).isTrue()
            driver.reportCodecStatus(
                device,
                reportOf(running = buildCodecConfig(SBC, CODEC_PRIORITY_HIGHEST)),
            )

            assertThat(a2dpService.getChosenCodec(device)).isEqualTo(SBC)
            assertThat(sentPriorities()).containsExactly(SentPriority(SBC, CODEC_PRIORITY_HIGHEST))
        }

    @Test
    fun automatic_whenTheSelectableCodecsChange_keepsTheCodecTheDeveloperOptionsPutOnTop() =
        runTest(dispatcher) {
            driver.connect(device, reportOf(running = buildCodecConfig(LDAC)))
            val developerOptionsCodec = buildCodecConfig(AAC, CODEC_PRIORITY_HIGHEST)
            a2dpService.setCodecConfigPreference(device, developerOptionsCodec)

            driver.reportCodecStatus(
                device,
                reportOf(running = developerOptionsCodec, selectable = listOf(SBC, AAC)),
            )

            assertThat(a2dpService.isCodecConfigSetByApp(device)).isTrue()
            assertThat(sentPriorities()).containsExactly(SentPriority(AAC, CODEC_PRIORITY_HIGHEST))
        }

    @Test
    fun automatic_chosenAfterAPickedOptionalCodec_restoresItsDefaultPriority() =
        runTest(dispatcher) {
            driver.connect(device, reportOf(running = buildCodecConfig(LDAC)))
            a2dpService.setChosenCodec(device, AAC)
            driver.reportCodecStatus(
                device,
                reportOf(running = buildCodecConfig(AAC, CODEC_PRIORITY_HIGHEST)),
            )

            assertThat(a2dpService.setChosenCodec(device, null)).isTrue()

            assertThat(sentPriorities())
                .containsExactly(
                    SentPriority(AAC, CODEC_PRIORITY_HIGHEST),
                    SentPriority(AAC, CODEC_PRIORITY_DEFAULT),
                )
                .inOrder()
        }

    @Test
    fun automatic_chosenAfterTheMandatoryCodec_restoresItsDefaultPriority() =
        runTest(dispatcher) {
            driver.connect(device, reportOf(running = buildCodecConfig(LDAC)))
            a2dpService.setChosenCodec(device, SBC)
            driver.reportCodecStatus(
                device,
                reportOf(running = buildCodecConfig(SBC, CODEC_PRIORITY_HIGHEST)),
            )

            assertThat(a2dpService.setChosenCodec(device, null)).isTrue()

            assertThat(a2dpService.getOptionalCodecsEnabled(device))
                .isEqualTo(BluetoothA2dp.OPTIONAL_CODECS_PREF_ENABLED)
            assertThat(sentPriorities())
                .containsExactly(
                    SentPriority(SBC, CODEC_PRIORITY_HIGHEST),
                    SentPriority(SBC, CODEC_PRIORITY_DEFAULT),
                )
                .inOrder()
        }

    @Test
    fun setChosenCodec_withTheCodecIdOfTheMandatoryCodec_choosesTheMandatoryCodec() =
        runTest(dispatcher) {
            storage.setA2dpSharedCodecs(device, setOf(SBC, AAC, LDAC))
            val mandatoryCodecIdOnAnotherNativeType =
                BluetoothCodecType(AAC.nativeCodecType, SBC.codecId, SBC.codecName)

            assertThat(a2dpService.setChosenCodec(device, mandatoryCodecIdOnAnotherNativeType))
                .isTrue()

            assertThat(storage.getA2dpOptionalCodecsEnabled(device)).isEqualTo(OPTIONAL_CODECS_OFF)
            assertThat(storage.getA2dpChosenCodecId(device)).isNull()
            assertThat(a2dpService.getChosenCodec(device)).isEqualTo(SBC)
        }

    @Test
    fun setChosenCodec_toACodecTheDeviceDoesNotShare_storesNothing() =
        runTest(dispatcher) {
            storage.setA2dpSharedCodecs(device, setOf(SBC, AAC))

            assertThat(a2dpService.setChosenCodec(device, LDAC)).isFalse()

            assertThat(a2dpService.getChosenCodec(device)).isNull()
            assertThat(storage.getA2dpOptionalCodecsEnabled(device))
                .isEqualTo(BluetoothA2dp.OPTIONAL_CODECS_PREF_UNKNOWN)
        }

    /** The codec and priority of each request sent to the native stack for [device], in order. */
    private fun sentPriorities(): List<SentPriority> =
        driver.findSentCodecConfigRequests(device).map { request ->
            val config = request.single()
            SentPriority(config.extendedCodecType, config.codecPriority)
        }

    private data class SentPriority(val codecType: BluetoothCodecType?, val priority: Int)

    private companion object {
        const val OPTIONAL_CODECS_ON = BluetoothA2dp.OPTIONAL_CODECS_PREF_ENABLED
        const val OPTIONAL_CODECS_OFF = BluetoothA2dp.OPTIONAL_CODECS_PREF_DISABLED

        val LDAC_LEVEL =
            CodecQualityLevel(
                level =
                    AudioQualityLevel(
                        qualityMode = 1000,
                        bitrate = AudioQualityLevel.Bitrate.Fixed(990_000),
                    ),
                codecSpecific1 = 1000,
            )

        /** A report of a connection that runs [running] and offers [selectable]. */
        fun reportOf(
            running: BluetoothCodecConfig,
            selectable: List<BluetoothCodecType> = listOf(SBC, AAC, LDAC),
        ) = buildCodecStatusReport(buildCodecStatus(running, selectable))
    }
}
