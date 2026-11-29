/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.a2dp

import com.android.bluetooth.audioquality.aidl.LdacFrameLength
import com.android.bluetooth.audioquality.aidl.LdacOffloadLevel
import com.android.bluetooth.audioquality.aidl.LdacPerRateFamily

/**
 * LDAC at [frameLength] for each rate family in the software encoder, and at [offloadLevel] in
 * hardware offload, as the native stack receives it while Adaptive is off.
 */
data class LdacFixedBitrate(
    val frameLength: LdacPerRateFamily<LdacFrameLength>,
    val offloadLevel: LdacOffloadLevel,
)
