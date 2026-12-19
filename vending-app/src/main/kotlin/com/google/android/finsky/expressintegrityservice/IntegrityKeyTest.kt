/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.finsky.expressintegrityservice

import com.google.android.finsky.model.IntegrityErrorCode
import com.google.android.finsky.model.StandardIntegrityException
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class IntegrityKeyTest {
    private val token = "token".encodeUtf8()
    private val key = "key".encodeUtf8()

    @Test
    fun rejectsIncompleteCredentials() {
        for (missing in listOf(null, ByteString.EMPTY)) {
            assertRejected(missing, key)
            assertRejected(token, missing)
            assertRejected(missing, missing)
        }
    }

    private fun assertRejected(token: ByteString?, key: ByteString?) {
        val error = assertThrows(StandardIntegrityException::class.java) {
            requireIntegrityKey(token, key)
        }
        assertEquals(IntegrityErrorCode.INTERNAL_ERROR, error.code)
    }

    @Test
    fun returnsOriginalKeyForCompleteCredentials() {
        assertSame(key, requireIntegrityKey(token, key))
    }
}
