/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.fido.core.transport

class CtapStatusException(
    val status: CtapStatus,
    message: String? = null,
    cause: Throwable? = null
) : Exception(message, cause)
