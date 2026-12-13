/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.finsky.expressintegrityservice

import com.google.android.finsky.model.StandardIntegrityException
import okio.ByteString

internal fun requireIntegrityKey(token: ByteString?, keySetHandle: ByteString?): ByteString {
    if (token == null || token.size == 0) {
        throw StandardIntegrityException("DroidGuard token is empty.")
    }
    if (keySetHandle == null || keySetHandle.size == 0) {
        throw StandardIntegrityException("Device key set handle is empty.")
    }
    return keySetHandle
}
