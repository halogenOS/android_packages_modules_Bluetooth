/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.a2dp

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothCodecType
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.bluetooth.TestUtils.getTestDevice
import com.android.bluetooth.a2dp.A2dpTestCodecs.AAC
import com.android.bluetooth.a2dp.A2dpTestCodecs.APTX
import com.android.bluetooth.a2dp.A2dpTestCodecs.LDAC
import com.android.bluetooth.a2dp.A2dpTestCodecs.SBC
import com.android.bluetooth.a2dp.A2dpTestCodecs.buildCodecConfig
import com.android.bluetooth.a2dp.A2dpTestCodecs.buildCodecStatus
import com.android.bluetooth.a2dp.A2dpTestCodecs.buildCodecStatusReport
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
class CodecChoiceTest {
    @get:Rule val mockitoRule = MockitoRule()
    @get:Rule val tempFolder = TemporaryFolder()

    @Mock private lateinit var adapterService: AdapterService
    @Mock private lateinit var nativeInterface: A2dpNativeInterface

    private val device = getTestDevice(0x27)
    private val dispatcher = UnconfinedTestDispatcher()

    private lateinit var storage: BluetoothStorageManager
    private lateinit var codecChoice: CodecChoice

    @Before
    fun setUp() {
        adapterService.stubStorageFiles(tempFolder.root, device)
        storage = BluetoothStorageManager(adapterService, dispatcher).apply { initialize() }
        doReturn(listOf(LDAC, APTX, AAC, SBC)).whenever(nativeInterface).getSupportedCodecTypes()
        codecChoice = CodecChoice(storage, nativeInterface)
    }

    @After
    fun tearDown() {
        storage.cleanup()
    }

    @Test
    fun withoutStoredChoice_isAutomatic() =
        runTest(dispatcher) { assertThat(codecChoice.getChosenCodec(device)).isNull() }

    @Test
    fun optionalCodecsTurnedOffBefore_readAsMandatoryCodec() =
        runTest(dispatcher) {
            storage.setA2dpOptionalCodecsEnabled(
                device,
                BluetoothA2dp.OPTIONAL_CODECS_PREF_DISABLED,
            )

            assertThat(codecChoice.getChosenCodec(device)).isEqualTo(SBC)
        }

    @Test
    fun choosingOptionalCodec_storesItWithOptionalCodecsOn() =
        runTest(dispatcher) {
            assertThat(choose(AAC)).isTrue()

            assertThat(codecChoice.getChosenCodec(device)).isEqualTo(AAC)
            assertThat(storage.getA2dpChosenCodecId(device)).isEqualTo(AAC.codecId)
            assertThat(storage.getA2dpOptionalCodecsEnabled(device))
                .isEqualTo(BluetoothA2dp.OPTIONAL_CODECS_PREF_ENABLED)
        }

    @Test
    fun choosingMandatoryCodec_turnsOptionalCodecsOffWithoutChosenCodec() =
        runTest(dispatcher) {
            choose(LDAC)

            assertThat(choose(SBC)).isTrue()

            assertThat(codecChoice.getChosenCodec(device)).isEqualTo(SBC)
            assertThat(storage.getA2dpChosenCodecId(device)).isNull()
            assertThat(storage.getA2dpOptionalCodecsEnabled(device))
                .isEqualTo(BluetoothA2dp.OPTIONAL_CODECS_PREF_DISABLED)
        }

    @Test
    fun choosingAutomatic_turnsOptionalCodecsOnWithoutChosenCodec() =
        runTest(dispatcher) {
            choose(SBC)

            assertThat(choose(null)).isTrue()

            assertThat(codecChoice.getChosenCodec(device)).isNull()
            assertThat(storage.getA2dpChosenCodecId(device)).isNull()
            assertThat(storage.getA2dpOptionalCodecsEnabled(device))
                .isEqualTo(BluetoothA2dp.OPTIONAL_CODECS_PREF_ENABLED)
        }

    @Test
    fun choosingACodecTheDeviceDoesNotShare_storesNothing() =
        runTest(dispatcher) {
            choose(AAC)
            val aacOnly = buildCodecStatus(buildCodecConfig(SBC), listOf(SBC, AAC))

            assertThat(codecChoice.setChosenCodec(device, LDAC, aacOnly)).isFalse()

            assertThat(codecChoice.getChosenCodec(device)).isEqualTo(AAC)
        }

    @Test
    fun turningOptionalCodecsOff_clearsChosenCodec() =
        runTest(dispatcher) {
            choose(AAC)

            codecChoice.setOptionalCodecsEnabled(
                device,
                BluetoothA2dp.OPTIONAL_CODECS_PREF_DISABLED,
            )
            assertThat(codecChoice.getChosenCodec(device)).isEqualTo(SBC)
            assertThat(storage.getA2dpChosenCodecId(device)).isNull()

            codecChoice.setOptionalCodecsEnabled(device, BluetoothA2dp.OPTIONAL_CODECS_PREF_ENABLED)
            assertThat(codecChoice.getChosenCodec(device)).isNull()
        }

    @Test
    fun storedCodecUnknownToThePhone_readsAsAutomatic() =
        runTest(dispatcher) {
            val unknownCodec = BluetoothCodecType(7, 0x00FF_FF01L, "Unknown")
            storage.setA2dpCodecChoice(
                device,
                BluetoothA2dp.OPTIONAL_CODECS_PREF_ENABLED,
                chosenCodec = unknownCodec,
            )

            assertThat(codecChoice.getChosenCodec(device)).isNull()
        }

    @Test
    fun sharedCodecs_followTheDefaultPrioritiesOfTheNativeStack() =
        runTest(dispatcher) {
            val liveStatus = buildCodecStatus(buildCodecConfig(SBC), listOf(SBC, AAC, LDAC))

            assertThat(codecChoice.findSharedCodecs(device, liveStatus))
                .containsExactly(LDAC, AAC, SBC)
                .inOrder()
        }

    @Test
    fun sharedCodecs_whileNotConnected_comeFromTheLastNegotiatedConnection() =
        runTest(dispatcher) {
            reportCodecStatus(running = AAC, selectable = listOf(SBC, AAC))

            assertThat(codecChoice.findSharedCodecs(device, liveStatus = null))
                .containsExactly(AAC, SBC)
                .inOrder()
        }

    @Test
    fun sharedCodecs_duringCodecNegotiation_comeFromTheLastNegotiatedConnection() =
        runTest(dispatcher) {
            reportCodecStatus(running = LDAC, selectable = listOf(SBC, AAC, LDAC))
            val negotiating = reportCodecStatus(running = LDAC, selectable = listOf(LDAC))

            assertThat(codecChoice.findSharedCodecs(device, negotiating))
                .containsExactly(LDAC, AAC, SBC)
                .inOrder()
        }

    @Test
    fun sharedCodecs_neverStored_areTheCodecOfTheLastConnectionAndTheMandatoryCodec() =
        runTest(dispatcher) {
            storeLastConnection(running = LDAC)

            assertThat(codecChoice.findSharedCodecs(device, liveStatus = null))
                .containsExactly(LDAC, SBC)
                .inOrder()
            assertThat(codecChoice.setChosenCodec(device, SBC, liveStatus = null)).isTrue()
            assertThat(codecChoice.getChosenCodec(device)).isEqualTo(SBC)
        }

    @Test
    fun sharedCodecs_neverStored_afterAConnectionOnTheMandatoryCodec_areTheMandatoryCodec() =
        runTest(dispatcher) {
            storeLastConnection(running = SBC)

            assertThat(codecChoice.findSharedCodecs(device, liveStatus = null)).containsExactly(SBC)
        }

    @Test
    fun sharedCodecs_withoutAnyConnection_areNone() =
        runTest(dispatcher) {
            assertThat(codecChoice.findSharedCodecs(device, liveStatus = null)).isEmpty()
        }

    @Test
    fun chosenCodecMissingAtALaterConnection_staysChosenAndReturns() =
        runTest(dispatcher) {
            choose(LDAC)

            reportCodecStatus(running = AAC, selectable = listOf(SBC, AAC))
            assertThat(codecChoice.getChosenCodec(device)).isEqualTo(LDAC)
            assertThat(codecChoice.findSharedCodecs(device, liveStatus = null))
                .containsExactly(AAC, SBC)
                .inOrder()

            reportCodecStatus(running = LDAC, selectable = listOf(SBC, AAC, LDAC))
            assertThat(codecChoice.getChosenCodec(device)).isEqualTo(LDAC)
            assertThat(codecChoice.findSharedCodecs(device, liveStatus = null)).contains(LDAC)
        }

    /** Chooses [codecType] while the device is connected and offers every codec of the phone. */
    private fun choose(codecType: BluetoothCodecType?): Boolean =
        codecChoice.setChosenCodec(
            device,
            codecType,
            buildCodecStatus(buildCodecConfig(SBC), listOf(SBC, AAC, APTX, LDAC)),
        )

    private fun reportCodecStatus(
        running: BluetoothCodecType,
        selectable: List<BluetoothCodecType>,
    ) =
        buildCodecStatus(buildCodecConfig(running), selectable).also {
            codecChoice.onCodecStatusReported(device, null, buildCodecStatusReport(it))
        }

    /**
     * Stores [running] as the codec of the last connection in the native stack, without any shared
     * codecs stored, as for a device last connected before the Bluetooth stack stored them.
     */
    private fun storeLastConnection(running: BluetoothCodecType) {
        val lastConnection = buildCodecStatus(buildCodecConfig(running), listOf(running))
        doReturn(buildCodecStatusReport(lastConnection))
            .whenever(nativeInterface)
            .getStoredCodecStatusReport(device)
    }
}
