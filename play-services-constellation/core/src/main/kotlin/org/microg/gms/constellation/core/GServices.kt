/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import android.content.ContentResolver
import androidx.core.net.toUri

object GServices {
    private val CONTENT_URI = "content://com.google.android.gsf.gservices".toUri()

    fun getString(resolver: ContentResolver, key: String, defaultValue: String?): String? {
        return try {
            resolver.query(CONTENT_URI, null, null, arrayOf(key), null)?.use { cursor ->
                if (cursor.moveToNext() && cursor.columnCount > 1) cursor.getString(1) else defaultValue
            } ?: defaultValue
        } catch (_: Exception) {
            defaultValue
        }
    }

    fun getLong(resolver: ContentResolver, key: String, defaultValue: Long): Long {
        return getString(resolver, key, null)?.toLongOrNull() ?: defaultValue
    }
}
