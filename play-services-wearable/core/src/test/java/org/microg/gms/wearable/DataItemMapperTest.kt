/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DataItemMapperTest {

    @Test
    fun validPaths() {
        assertTrue(DataItemMapper.isValidPath("/"))
        assertTrue(DataItemMapper.isValidPath("/config"))
        assertTrue(DataItemMapper.isValidPath("/a/b/c"))
        assertFalse(DataItemMapper.isValidPath(""))
        assertFalse(DataItemMapper.isValidPath("config"))
        assertFalse(DataItemMapper.isValidPath("/a//b"))
        assertFalse(DataItemMapper.isValidPath("/a/"))
        assertFalse(DataItemMapper.isValidPath("/a b"))
    }

    @Test
    fun normalise() {
        assertEquals("/a/b", DataItemMapper.normalisePath("a//b/"))
        assertEquals("/", DataItemMapper.normalisePath("/"))
        assertEquals("/x", DataItemMapper.normalisePath(" /x "))
    }

    @Test
    fun parentAndPrefix() {
        assertNull(DataItemMapper.parentPath("/"))
        assertEquals("/", DataItemMapper.parentPath("/a"))
        assertEquals("/a", DataItemMapper.parentPath("/a/b"))
        assertTrue(DataItemMapper.isUnderPrefix("/a/b", "/a"))
        assertTrue(DataItemMapper.isUnderPrefix("/a", "/a"))
        assertFalse(DataItemMapper.isUnderPrefix("/ab", "/a"))
    }

    @Test
    fun mappedItem() {
        val item = MappedDataItem.create("cfg//theme/", byteArrayOf(1, 2), mapOf("img" to AssetRef("d1", 42)))!!
        assertEquals("/cfg/theme", item.path)
        assertEquals(42L, item.assets["img"]!!.sizeBytes)
        assertNull(MappedDataItem.create("/a b", null, emptyMap()))
    }

    @Test(expected = IllegalArgumentException::class)
    fun assetRefRejectsBlankDigest() {
        AssetRef(" ", 1)
    }
}
