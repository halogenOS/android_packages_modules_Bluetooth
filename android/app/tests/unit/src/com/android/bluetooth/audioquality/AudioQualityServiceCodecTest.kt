/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothCodecStatus
import android.bluetooth.BluetoothCodecType
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.bluetooth.TestUtils.getTestDevice
import com.android.bluetooth.a2dp.A2dpConnectionDriver
import com.android.bluetooth.a2dp.A2dpNativeInterface
import com.android.bluetooth.a2dp.A2dpTestCodecs.AAC
import com.android.bluetooth.a2dp.A2dpTestCodecs.APTX
import com.android.bluetooth.a2dp.A2dpTestCodecs.LDAC
import com.android.bluetooth.a2dp.A2dpTestCodecs.SBC
import com.android.bluetooth.a2dp.A2dpTestCodecs.buildCodecConfig
import com.android.bluetooth.a2dp.A2dpTestCodecs.buildCodecStatus
import com.android.bluetooth.a2dp.A2dpTestCodecs.buildCodecStatusReport
import com.android.bluetooth.a2dp.CodecStatusReport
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
class AudioQualityServiceCodecTest {
    @get:Rule val mockitoRule = MockitoRule()
    @get:Rule val tempFolder = TemporaryFolder()

    @Mock private lateinit var adapterService: AdapterService
    @Mock private lateinit var nativeInterface: A2dpNativeInterface

    private val device = getTestDevice(0x42)
    private val dispatcher = UnconfinedTestDispatcher()

    private lateinit var storage: BluetoothStorageManager
    private lateinit var driver: A2dpConnectionDriver

    private val service
        get() = driver.audioQualityService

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
    fun setCodec_toACodecTheHeadsetShares_isChosen() =
        runTest(dispatcher) {
            driver.connect(device, reportOf(running = LDAC, selectable = listOf(SBC, AAC, LDAC)))

            assertThat(service.setCodec(device, AAC)).isEqualTo(SetCodecResult.CHOSEN)
            assertThat(checkNotNull(service.getQuality(device)).chosenCodec).isEqualTo(AAC)
        }

    @Test
    fun setCodec_toAutomatic_isChosen() =
        runTest(dispatcher) {
            driver.connect(device, reportOf(running = LDAC, selectable = listOf(SBC, AAC, LDAC)))
            service.setCodec(device, AAC)

            assertThat(service.setCodec(device, null)).isEqualTo(SetCodecResult.CHOSEN)
            assertThat(checkNotNull(service.getQuality(device)).chosenCodec).isNull()
        }

    @Test
    fun setCodec_toACodecTheHeadsetDoesNotShare_isRejected() =
        runTest(dispatcher) {
            driver.connect(device, reportOf(running = AAC, selectable = listOf(SBC, AAC)))

            assertThat(service.setCodec(device, LDAC)).isEqualTo(SetCodecResult.NOT_SHARED)
            assertThat(checkNotNull(service.getQuality(device)).chosenCodec).isNull()
        }

    @Test
    fun setCodec_whileNotConnected_checksTheCodecsOfTheLastConnection() =
        runTest(dispatcher) {
            connectAndDisconnect(running = LDAC, selectable = listOf(SBC, AAC, LDAC))

            assertThat(service.setCodec(device, APTX)).isEqualTo(SetCodecResult.NOT_SHARED)
            assertThat(service.setCodec(device, SBC)).isEqualTo(SetCodecResult.CHOSEN)
            assertThat(checkNotNull(service.getQuality(device)).chosenCodec).isEqualTo(SBC)
        }

    @Test
    fun setCodec_forAHeadsetWithoutAnyConnection_hasNoCodecStatus() =
        runTest(dispatcher) {
            assertThat(service.setCodec(device, null)).isEqualTo(SetCodecResult.NO_CODEC_STATUS)
            assertThat(storage.getA2dpOptionalCodecsEnabled(device))
                .isEqualTo(BluetoothA2dp.OPTIONAL_CODECS_PREF_UNKNOWN)
        }

    @Test
    fun setCodec_whileTheLastConnectionHasNoCodec_hasNoCodecStatusAsTheQualityIsNull() =
        runTest(dispatcher) {
            val withoutCodec = BluetoothCodecStatus(null, emptyList(), emptyList())
            doReturn(buildCodecStatusReport(withoutCodec))
                .whenever(nativeInterface)
                .getStoredCodecStatusReport(device)

            assertThat(service.getQuality(device)).isNull()
            assertThat(service.setCodec(device, null)).isEqualTo(SetCodecResult.NO_CODEC_STATUS)
            assertThat(storage.getA2dpOptionalCodecsEnabled(device))
                .isEqualTo(BluetoothA2dp.OPTIONAL_CODECS_PREF_UNKNOWN)
        }

    @Test
    fun quality_whileTheHeadsetDoesNotOfferTheChosenCodec_reportsTheBestSharedCodec() =
        runTest(dispatcher) {
            connectAndDisconnect(running = LDAC, selectable = listOf(SBC, AAC, LDAC))
            service.setCodec(device, LDAC)
            driver.connect(device, reportOf(running = AAC, selectable = listOf(SBC, AAC)))

            val quality = checkNotNull(service.getQuality(device))

            assertThat(quality.codecType).isEqualTo(AAC)
            assertThat(quality.codecs).containsExactly(AAC, SBC).inOrder()
            assertThat(quality.chosenCodec).isEqualTo(LDAC)
            assertThat(quality.isChosenCodecUnavailable).isTrue()
        }

    @Test
    fun quality_withOptionalCodecsOffAfterAnOptionalCodec_isThatOfTheLastConnection() =
        runTest(dispatcher) {
            connectAndDisconnect(running = LDAC, selectable = listOf(SBC, AAC, LDAC))
            driver.a2dpService.setOptionalCodecsEnabled(
                device,
                BluetoothA2dp.OPTIONAL_CODECS_PREF_DISABLED,
            )

            val quality = checkNotNull(service.getQuality(device))

            assertThat(quality.isConnected).isFalse()
            assertThat(quality.codecType).isEqualTo(LDAC)
            assertThat(quality.codecs).containsExactly(LDAC, AAC, SBC).inOrder()
            assertThat(quality.chosenCodec).isEqualTo(SBC)
            assertThat(quality.isChosenCodecUnavailable).isFalse()
        }

    @Test
    fun quality_ofAHeadsetLastConnectedBeforeSharedCodecsWereStored_offersItsCodecAndSbc() =
        runTest(dispatcher) {
            doReturn(reportOf(running = LDAC, selectable = listOf(LDAC)))
                .whenever(nativeInterface)
                .getStoredCodecStatusReport(device)

            assertThat(checkNotNull(service.getQuality(device)).codecs)
                .containsExactly(LDAC, SBC)
                .inOrder()
            assertThat(service.setCodec(device, AAC)).isEqualTo(SetCodecResult.NOT_SHARED)
            assertThat(service.setCodec(device, SBC)).isEqualTo(SetCodecResult.CHOSEN)
            assertThat(checkNotNull(service.getQuality(device)).chosenCodec).isEqualTo(SBC)
        }

    /**
     * Connects [device] on a connection that runs [running] on the [selectable] codecs, then
     * disconnects it, and the native stack stores the codec of that connection.
     */
    private fun connectAndDisconnect(
        running: BluetoothCodecType,
        selectable: List<BluetoothCodecType>,
    ) {
        driver.connect(device, reportOf(running, selectable))
        driver.disconnect(device, stored = reportOf(running, selectable = listOf(running)))
    }

    private fun reportOf(
        running: BluetoothCodecType,
        selectable: List<BluetoothCodecType>,
    ): CodecStatusReport =
        buildCodecStatusReport(buildCodecStatus(buildCodecConfig(running), selectable))
}
