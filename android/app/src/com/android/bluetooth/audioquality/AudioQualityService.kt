/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.audioquality

import android.bluetooth.BluetoothCodecType
import android.bluetooth.BluetoothDevice
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.media.AudioFormat
import android.os.IBinder
import android.util.Log
import com.android.bluetooth.a2dp.A2dpService
import com.android.bluetooth.a2dp.CodecConfigRequestResult
import com.android.bluetooth.a2dp.CodecQualityLevel
import com.android.bluetooth.a2dp.CodecStatusListener
import com.android.bluetooth.a2dp.CodecStatusReport
import com.android.bluetooth.a2dp.ReportedLdacBitrateScale
import com.android.bluetooth.a2dp.SendQueueReadingListener
import com.android.bluetooth.audioquality.aidl.A2dpHardwareOffload
import com.android.bluetooth.audioquality.aidl.AudioQuality
import com.android.bluetooth.audioquality.aidl.AudioQualityLevel
import com.android.bluetooth.audioquality.aidl.AudioQualityLevel.Bitrate
import com.android.bluetooth.audioquality.aidl.EncoderBitrateReading
import com.android.bluetooth.audioquality.aidl.LdacBitrate
import com.android.bluetooth.audioquality.aidl.LdacQuality
import com.android.bluetooth.audioquality.aidl.OffloadableCodec
import com.android.bluetooth.audioquality.aidl.SendQueueReading
import com.android.bluetooth.btservice.AdapterService
import com.android.bluetooth.storage.BluetoothStorageManager
import kotlin.jvm.optionals.getOrNull

private const val TAG = "AudioQualityService"

/** Outcome of [AudioQualityService.setLevel]. */
sealed interface SetLevelResult {
    data object NoCodecStatus : SetLevelResult

    /** The codec used by the device does not have the level. */
    data object UnknownLevel : SetLevelResult

    /** The level was requested from the codec, with [outcome]. */
    data class Requested(val outcome: CodecConfigRequestResult) : SetLevelResult

    data object StoredForNextConnection : SetLevelResult
}

/** Outcome of [AudioQualityService.setCodec]. */
enum class SetCodecResult {
    /** The choice is stored, and requested while the headset is connected. */
    CHOSEN,

    /**
     * The headset has neither a connection nor a last connection with a codec status, so
     * [AudioQualityService.getQuality] returns null.
     */
    NO_CODEC_STATUS,

    /** The codec is not one of those the headset shares with the phone. */
    NOT_SHARED,
}

/** Outcome of [AudioQualityService.requestPcmFormat]. */
sealed interface PcmFormatRequestResult {
    /** The A2DP profile does not run. */
    data object A2dpNotRunning : PcmFormatRequestResult

    /** An app or the developer options set a codec config for the connection, which comes first. */
    data object CodecConfigSetByApp : PcmFormatRequestResult

    /** The format was requested from the codec, with [outcome]. */
    data class Requested(val outcome: CodecConfigRequestResult) : PcmFormatRequestResult
}

/** Outcome of [AudioQualityService.setLdacBitrate]. */
enum class SetLdacBitrateResult {
    /** The bitrate is stored for the headset, and the native stack runs the headset at it. */
    APPLIED,

    /**
     * The bitrate is stored for the headset, and the native stack does not have an LDAC codec for
     * the headset to apply it to.
     */
    STORED_NOT_APPLIED,

    STORED_FOR_NEXT_CONNECTION,

    /** The headset does not use LDAC, so the scale to check the bitrate against is unknown. */
    NOT_USING_LDAC,

    /** A frame length of the bitrate lies outside the frame lengths LDAC encodes. */
    OUTSIDE_SCALE,
}

/** Outcome of [AudioQualityService.setCodecOffloaded]. */
enum class SetCodecOffloadedResult {
    /**
     * The choice is stored and sent to the native stack, and the audio framework reads the codec of
     * the active device again.
     */
    APPLIED,

    /** The A2DP profile does not run. */
    A2DP_NOT_RUNNING,

    /** The phone cannot encode the codec in hardware offload. */
    NOT_OFFLOADABLE,
}

/**
 * Lists and sets the A2DP codec each headset uses, the quality levels of that codec, and the LDAC
 * bitrate for each headset. It stores the codec chosen for each headset through the A2DP profile,
 * the level set for a headset by its encoder mode, per codec, and the LDAC bitrate for the headset,
 * requests them again after every connection and codec change, and emits the quality for each
 * headset on every change, through the flow for that headset in [AudioQualityBinder]. It emits the
 * LDAC bitrate the phone encodes at on a separate flow, so a new reading does not send the quality
 * again. It also sets, for every headset, which codecs the phone encodes in hardware offload.
 */
class AudioQualityService(
    private val adapterService: AdapterService,
    private val storage: BluetoothStorageManager,
    /** Whether the process loaded the native library, whose calls the binder makes directly. */
    val nativeLibraryLoaded: Boolean,
) : CodecStatusListener, SendQueueReadingListener {
    private data class HeadsetCodecStatus(val report: CodecStatusReport, val isConnected: Boolean)

    /**
     * Held from each read of the codec status of a headset to the store and the emit that follow
     * it, so a level or bitrate set while the headset is not connected reaches its next connection.
     */
    private val codecStatusLock = Any()

    /** The binder of [AudioQualityBinderService] while this service is bound to it. */
    @Volatile private var binder: AudioQualityBinder? = null

    private val binderConnection =
        object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                // The service runs in this process, so the binder is the object it returned.
                binder =
                    (service as AudioQualityBinder).also { it.attach(this@AudioQualityService) }
            }

            override fun onServiceDisconnected(name: ComponentName) {
                binder = null
            }
        }

    /** Binds [AudioQualityBinderService] in this process, so its binder calls this service. */
    fun start() {
        val intent = Intent(adapterService, AudioQualityBinderService::class.java)
        if (!adapterService.bindService(intent, binderConnection, Context.BIND_AUTO_CREATE)) {
            Log.e(TAG, "Binding $intent failed")
        }
    }

    fun cleanup() {
        binder?.detach()
        binder = null
        adapterService.unbindService(binderConnection)
    }

    /**
     * Gets the quality for the codec that [device] uses. While [device] is not connected, the
     * quality comes from the last connection. Returns null when [device] has neither A2DP codec
     * status.
     */
    fun getQuality(device: BluetoothDevice): AudioQuality? {
        val a2dp = adapterService.a2dpService.getOrNull() ?: return null
        return readCodecStatus(a2dp, device)?.let { readAudioQuality(a2dp, device, it) }
    }

    /**
     * Stores [bitrate] as the LDAC bitrate for [device] and sets it in the native stack, while
     * [device] uses LDAC, and LDAC encodes every frame length of [bitrate]. While [device] is not
     * connected, the scale from the last connection limits the bitrate, and the native stack gets
     * the bitrate when [device] connects.
     */
    fun setLdacBitrate(device: BluetoothDevice, bitrate: LdacBitrate): SetLdacBitrateResult {
        return synchronized(codecStatusLock) {
            val a2dp =
                adapterService.a2dpService.getOrNull() ?: return SetLdacBitrateResult.NOT_USING_LDAC
            val status = readCodecStatus(a2dp, device) ?: return SetLdacBitrateResult.NOT_USING_LDAC
            val scale = status.report.ldacBitrateScale ?: return SetLdacBitrateResult.NOT_USING_LDAC
            if (!bitrate.isEncodedIn(scale)) {
                return SetLdacBitrateResult.OUTSIDE_SCALE
            }
            storage.setLdacBitrate(device, bitrate.toSettings())
            val result =
                when {
                    !status.isConnected -> SetLdacBitrateResult.STORED_FOR_NEXT_CONNECTION
                    applyStoredLdacBitrate(a2dp, device, scale) -> SetLdacBitrateResult.APPLIED
                    else -> SetLdacBitrateResult.STORED_NOT_APPLIED
                }
            binder?.qualityFlows?.publish(device) { readAudioQuality(a2dp, it, status) }
            result
        }
    }

    /**
     * Gets the LDAC bitrate the phone encodes at for [device], or null while the A2DP profile does
     * not run.
     */
    fun getEncoderBitrate(device: BluetoothDevice): EncoderBitrateReading? =
        adapterService.a2dpService.getOrNull()?.let { readEncoderBitrate(it, device) }

    override fun onSendQueueReading(device: BluetoothDevice, reading: SendQueueReading?) {
        binder?.sendQueueFlows?.get(device)?.publish(reading)
    }

    override fun onSendQueueReadingsEndedForEveryHeadset() {
        binder?.endSendQueueReadings()
    }

    /**
     * Chooses [codecType] for [device], one of the codecs it shares with the phone, or Automatic
     * for null, while [getQuality] returns a quality for [device]. The A2DP profile checks
     * [codecType] against the shared codecs, stores the choice, emits the quality with it through
     * the stored codec status listener, and requests it while [device] is connected. While [device]
     * is not connected, the shared codecs are those of the last connection.
     */
    fun setCodec(device: BluetoothDevice, codecType: BluetoothCodecType?): SetCodecResult {
        return synchronized(codecStatusLock) {
            val a2dp =
                adapterService.a2dpService.getOrNull() ?: return SetCodecResult.NO_CODEC_STATUS
            val status = readCodecStatus(a2dp, device) ?: return SetCodecResult.NO_CODEC_STATUS
            when {
                status.report.codecType == null -> SetCodecResult.NO_CODEC_STATUS
                a2dp.setChosenCodec(device, codecType) -> SetCodecResult.CHOSEN
                else -> SetCodecResult.NOT_SHARED
            }
        }
    }

    /**
     * Requests [level] on the codec used by [device]. The level is stored for [device] and the
     * codec unless the device cannot use it or the native stack returns an error for the request.
     * A request that waits for the codec report of an earlier request stores the level once it is
     * sent. While [device] is not connected, the Bluetooth app checks the level against the codec
     * used at the last connection, stores it, and requests it when [device] connects with that
     * codec.
     */
    fun setLevel(device: BluetoothDevice, level: AudioQualityLevel): SetLevelResult {
        return synchronized(codecStatusLock) {
            val a2dp = adapterService.a2dpService.getOrNull() ?: return SetLevelResult.NoCodecStatus
            val status = readCodecStatus(a2dp, device) ?: return SetLevelResult.NoCodecStatus
            val report = status.report
            val codecType = report.codecType ?: return SetLevelResult.NoCodecStatus
            // A level read before a codec change can share its mode with a level of the new codec.
            val codecLevel =
                report.qualityLevels.find { it.level == level }
                    ?: return SetLevelResult.UnknownLevel
            if (!status.isConnected) {
                storage.setA2dpChosenQualityMode(device, codecType, level.qualityMode)
                val stored = status.copy(report = report.withChosenLevel(device))
                binder?.qualityFlows?.publish(device) { readAudioQuality(a2dp, it, stored) }
                return SetLevelResult.StoredForNextConnection
            }
            fun storeIfApplicable(outcome: CodecConfigRequestResult) {
                if (outcome.keepsLevelApplicable) {
                    storage.setA2dpChosenQualityMode(device, codecType, level.qualityMode)
                }
            }
            val outcome = a2dp.requestQualityLevel(device, codecLevel, ::storeIfApplicable)
            storeIfApplicable(outcome)
            SetLevelResult.Requested(outcome)
        }
    }

    /**
     * Requests the PCM format that the codec used by [device] offers for [format], unless an app
     * or the developer options set a codec config for the connection. [onDone] runs once a request
     * with the outcome SENT or WAITING_FOR_REPORT is done.
     */
    fun requestPcmFormat(
        device: BluetoothDevice,
        format: AudioFormat,
        onDone: Runnable,
    ): PcmFormatRequestResult {
        val a2dp =
            adapterService.a2dpService.getOrNull() ?: return PcmFormatRequestResult.A2dpNotRunning
        if (a2dp.isCodecConfigSetByApp(device)) {
            return PcmFormatRequestResult.CodecConfigSetByApp
        }
        return PcmFormatRequestResult.Requested(a2dp.requestPcmFormat(device, format, onDone))
    }

    /**
     * Sets for every headset whether the phone encodes [codecType] in hardware offload, and emits
     * the new quality for every headset.
     */
    fun setCodecOffloaded(
        codecType: BluetoothCodecType,
        offloaded: Boolean,
    ): SetCodecOffloadedResult {
        val a2dp =
            adapterService.a2dpService.getOrNull()
                ?: return SetCodecOffloadedResult.A2DP_NOT_RUNNING
        if (!a2dp.setCodecOffloaded(codecType, offloaded)) {
            return SetCodecOffloadedResult.NOT_OFFLOADABLE
        }
        publishEachHeadset()
        return SetCodecOffloadedResult.APPLIED
    }

    override fun onCodecStatusReported(
        device: BluetoothDevice,
        previous: CodecStatusReport?,
        current: CodecStatusReport,
    ) {
        synchronized(codecStatusLock) {
            // The native stack clears the level when the connection closes, and drops a request
            // sent before the selectable codecs include the mandatory codec. So the stored level is
            // requested on connection, when the selectable codecs change, and for a newly
            // negotiated codec.
            val renegotiated = previous == null || current.isRenegotiatedSince(previous)
            if (renegotiated) {
                requestChosenLevel(device, current)
            }
            val a2dp = adapterService.a2dpService.getOrNull()
            val ldacBitrateScale = current.ldacBitrateScale
            if (
                a2dp != null &&
                    ldacBitrateScale != null &&
                    (renegotiated || previous?.ldacBitrateScale == null)
            ) {
                applyStoredLdacBitrate(a2dp, device, ldacBitrateScale)
            }
            publishQualityAndEncoderBitrate(device) { headset ->
                a2dp?.let {
                    readAudioQuality(it, headset, HeadsetCodecStatus(current, isConnected = true))
                }
            }
        }
    }

    override fun onDisconnected(device: BluetoothDevice) {
        publishQualityAndEncoderBitrate(device)
    }

    /**
     * Emits the quality returned by [readQuality] and the encoder reading for [device] to the flows
     * for [device].
     */
    @JvmOverloads
    fun publishQualityAndEncoderBitrate(
        device: BluetoothDevice,
        readQuality: (BluetoothDevice) -> AudioQuality? = ::getQuality,
    ) {
        synchronized(codecStatusLock) {
            binder?.qualityFlows?.publish(device, readQuality)
            publishEncoderBitrate(device)
        }
    }

    fun publishEachHeadset() {
        val binder = binder ?: return
        (binder.qualityFlows.headsets + binder.encoderBitrateFlows.headsets).forEach {
            publishQualityAndEncoderBitrate(it)
        }
    }

    /** Emits the encoder reading for [device] to the flow for [device]. */
    fun publishEncoderBitrate(device: BluetoothDevice) {
        binder?.encoderBitrateFlows?.publish(device, ::getEncoderBitrate)
    }

    private fun readCodecStatus(a2dp: A2dpService, device: BluetoothDevice): HeadsetCodecStatus? =
        readLiveCodecStatus(a2dp, device)
            ?: a2dp.getStoredCodecStatusReport(device)?.let {
                HeadsetCodecStatus(it.withChosenLevel(device), isConnected = false)
            }

    private fun readLiveCodecStatus(a2dp: A2dpService, device: BluetoothDevice) =
        a2dp.getCodecStatusReport(device)?.let { HeadsetCodecStatus(it, isConnected = true) }

    private fun CodecStatusReport.withChosenLevel(device: BluetoothDevice): CodecStatusReport =
        findChosenLevel(device)?.let { copy(currentQualityMode = it.level.qualityMode) } ?: this

    private fun CodecStatusReport.findChosenLevel(device: BluetoothDevice): CodecQualityLevel? =
        codecType?.let { storage.getA2dpChosenQualityMode(device, it) }?.let(this::findLevel)

    private fun requestChosenLevel(device: BluetoothDevice, report: CodecStatusReport) {
        val a2dp = adapterService.a2dpService.getOrNull() ?: return
        val codecType = report.codecType ?: return
        val level = report.findChosenLevel(device) ?: return
        // The level is stored already, so the outcome of a waiting request only goes to the log.
        val outcome = a2dp.requestQualityLevel(device, level, null)
        Log.i(
            TAG,
            "requestChosenLevel: mode ${level.level.qualityMode} of ${codecType.codecName}: $outcome",
        )
    }

    /**
     * Sets the LDAC bitrate stored for [device] in the native stack.
     *
     * @return false when the native stack does not have an LDAC codec for [device]
     */
    private fun applyStoredLdacBitrate(
        a2dp: A2dpService,
        device: BluetoothDevice,
        scale: ReportedLdacBitrateScale,
    ): Boolean =
        a2dp.sendLdacBitrate(device, readLdacBitrate(device, scale), scale).also { applied ->
            if (!applied) {
                Log.w(
                    TAG,
                    "applyStoredLdacBitrate: the native stack does not have an LDAC codec for " +
                        "$device",
                )
            }
        }

    private fun readLdacBitrate(
        device: BluetoothDevice,
        scale: ReportedLdacBitrateScale,
    ): LdacBitrate =
        storage.getLdacBitrate(device)?.toLdacBitrate(scale) ?: scale.defaultLdacBitrate

    /**
     * The audio quality for [device] shown from [status] through [a2dp], or null when the codec
     * type is missing.
     */
    private fun readAudioQuality(
        a2dp: A2dpService,
        device: BluetoothDevice,
        status: HeadsetCodecStatus,
    ): AudioQuality? {
        val report = status.report
        val codecType = report.codecType ?: return null
        val hardwareOffload = readHardwareOffload(a2dp)
        return AudioQuality(
            codecType,
            report.qualityLevels.map { it.level }.sortedWith(levelOrder),
            report.currentQualityMode?.let(report::findLevel)?.level,
            hardwareOffload,
            report.ldacBitrateScale?.let { reportedScale ->
                val encodedInHardware = hardwareOffload.encodesInHardware(codecType)
                reportedScale.toScale(encodedInHardware)?.let { scale ->
                    LdacQuality(
                        bitrate = readLdacBitrate(device, reportedScale),
                        scale = scale,
                        encodedInHardware = encodedInHardware,
                    )
                }
            },
            isConnected = status.isConnected,
            codecs = a2dp.findSharedCodecs(device),
            chosenCodec = a2dp.getChosenCodec(device),
        )
    }

    /**
     * The LDAC bitrate the phone encodes at for [device]: from hardware offload while the phone
     * encodes the codec of [device] there, otherwise from the software encoder.
     */
    private fun readEncoderBitrate(
        a2dp: A2dpService,
        device: BluetoothDevice,
    ): EncoderBitrateReading {
        val report = a2dp.getCodecStatusReport(device) ?: return EncoderBitrateReading.NotConnected
        return when (readHardwareOffload(a2dp).findStreamEncoder(report)) {
            StreamEncoder.UNSUPPORTED_CODEC -> EncoderBitrateReading.UnsupportedByCodec
            StreamEncoder.HARDWARE -> a2dp.getLdacOffloadBitrate(device)
            StreamEncoder.SOFTWARE -> a2dp.getLdacEncoderBitrate(device)
        }
    }

    private fun readHardwareOffload(a2dp: A2dpService): A2dpHardwareOffload {
        val choice = a2dp.codecOffloadChoice
        val offloaded = choice.offloadedCodecTypes
        val codecs =
            choice.offloadableCodecTypes.map {
                OffloadableCodec(codecType = it, isOffloaded = it in offloaded)
            }
        return when {
            codecs.isEmpty() -> A2dpHardwareOffload.Unsupported
            adapterService.isA2dpOffloadSupported && !adapterService.isA2dpOffloadEnabled ->
                A2dpHardwareOffload.DisabledByDeveloperOption(codecs)
            else -> A2dpHardwareOffload.Enabled(codecs)
        }
    }
}

private val CodecStatusReport.codecType: BluetoothCodecType?
    get() = codecStatus.codecConfig?.extendedCodecType

/** Whether the phone encodes [codecType] in hardware offload. */
private fun A2dpHardwareOffload.encodesInHardware(codecType: BluetoothCodecType): Boolean =
    this is A2dpHardwareOffload.Enabled &&
        codecs.any { it.codecType == codecType && it.isOffloaded }

/**
 * Which encoder of the phone encodes the stream of a [CodecStatusReport], or [UNSUPPORTED_CODEC]
 * for a codec without an LDAC bitrate scale.
 */
private enum class StreamEncoder {
    UNSUPPORTED_CODEC,
    HARDWARE,
    SOFTWARE,
}

private fun A2dpHardwareOffload.findStreamEncoder(report: CodecStatusReport): StreamEncoder {
    val codecType = report.codecType
    return when {
        codecType == null || report.ldacBitrateScale == null -> StreamEncoder.UNSUPPORTED_CODEC
        encodesInHardware(codecType) -> StreamEncoder.HARDWARE
        else -> StreamEncoder.SOFTWARE
    }
}

private fun CodecStatusReport.findLevel(qualityMode: Long): CodecQualityLevel? =
    qualityLevels.find { it.level.qualityMode == qualityMode }

/**
 * Lists levels from the highest fixed bitrate to the lowest, then the variable and then the
 * adaptive bitrate. Codecs number their modes in different directions, so the order comes from the
 * bitrate.
 */
private val levelOrder: Comparator<AudioQualityLevel> =
    compareBy<AudioQualityLevel, Int?>(nullsLast(reverseOrder())) {
            (it.bitrate as? Bitrate.Fixed)?.bitsPerSecond
        }
        .thenBy { it.bitrate is Bitrate.Adaptive }

/** Whether the codec or the selectable codecs of this report differ from those of [previous]. */
private fun CodecStatusReport.isRenegotiatedSince(previous: CodecStatusReport): Boolean =
    codecType != previous.codecType ||
        codecStatus.codecsSelectableCapabilities.toSet() !=
            previous.codecStatus.codecsSelectableCapabilities.toSet()

/** Whether a level requested with this outcome is one the codec runs at now or later. */
private val CodecConfigRequestResult.keepsLevelApplicable: Boolean
    get() =
        when (this) {
            CodecConfigRequestResult.SENT,
            CodecConfigRequestResult.UNCHANGED,
            CodecConfigRequestResult.NOT_READY -> true
            // The level is stored once the waiting request is sent.
            CodecConfigRequestResult.WAITING_FOR_REPORT,
            CodecConfigRequestResult.NOT_SELECTABLE,
            CodecConfigRequestResult.REJECTED_BY_STACK,
            CodecConfigRequestResult.NOT_CONNECTED -> false
        }
