/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.bluetooth.a2dp

/** Outcome of a codec config request for an A2DP connection. */
enum class CodecConfigRequestResult {
    /** The native stack accepted the request. */
    SENT,

    /** The request leaves the running codec config as it is. */
    UNCHANGED,

    /**
     * The selectable codecs do not include the mandatory codec yet, so the codec negotiation is
     * still going on.
     */
    NOT_READY,

    /** The device cannot use the requested codec config. */
    NOT_SELECTABLE,

    /** The native stack did not accept the request. */
    REJECTED_BY_STACK,

    /** The device does not have an A2DP connection with a codec status. */
    NOT_CONNECTED,
}
