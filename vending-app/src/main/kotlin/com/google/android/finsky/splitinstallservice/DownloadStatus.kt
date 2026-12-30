/*
 * SPDX-FileCopyrightText: 2025 e foundation
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.finsky.splitinstallservice

internal const val NO_ERROR = 0
internal const val ERROR_ACTIVE_SESSIONS_LIMIT_EXCEEDED = -1
internal const val ERROR_MODULE_UNAVAILABLE = -2
internal const val ERROR_INVALID_REQUEST = -3
internal const val ERROR_SESSION_NOT_FOUND = -4
internal const val ERROR_API_NOT_AVAILABLE = -5
internal const val ERROR_NETWORK = -6
internal const val ERROR_ACCESS_DENIED = -7
internal const val ERROR_INCOMPATIBLE_WITH_EXISTING_SESSION = -8
internal const val ERROR_SERVICE_DIED = -9
internal const val ERROR_INSUFFICIENT_STORAGE = -10
internal const val ERROR_SPLITCOMPAT_VERIFICATION = -11
internal const val ERROR_SPLITCOMPAT_EMULATION = -12
internal const val ERROR_SPLITCOMPAT_COPY = -13
internal const val ERROR_PLAY_STORE_NOT_FOUND = -14
internal const val ERROR_APP_NOT_OWNED = -15
internal const val ERROR_INTERNAL = -100

internal class SplitInstallException(val errorCode: Int) : Exception()
