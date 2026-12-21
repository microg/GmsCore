/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.google.android.gms.ads

import com.google.android.gms.ads.internal.client.AdSizeParcel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class LegacyAdManagerTest {

    private fun createAdSize(format: String = "320x50_mb", width: Int = 320, height: Int = 50): AdSizeParcel {
        return AdSizeParcel().apply {
            formatString = format
            this.width = width
            this.height = height
        }
    }

    @Test
    fun newAdManagerPreservesAdSize() {
        val creator = AdManagerCreatorImpl()
        val expected = createAdSize()

        val manager = creator.newAdManager(null, expected, "ca-app-pub-test/1", null, 4323000)

        assertSame(expected, manager.getAdSize())
        assertEquals("320x50_mb", manager.getAdSize()?.formatString)
        assertEquals(320, manager.getAdSize()?.width)
        assertEquals(50, manager.getAdSize()?.height)
    }

    @Test
    fun newAdManagerByTypePreservesAdSize() {
        val creator = AdManagerCreatorImpl()
        val expected = createAdSize(format = "300x250_as", width = 300, height = 250)

        val manager = creator.newAdManagerByType(null, expected, "ca-app-pub-test/2", null, 4323000, 1)

        assertSame(expected, manager.getAdSize())
        assertEquals("300x250_as", manager.getAdSize()?.formatString)
        assertEquals(300, manager.getAdSize()?.width)
        assertEquals(250, manager.getAdSize()?.height)
    }

    @Test
    fun chimeraAdManagerCreatorPreservesAdSize() {
        val creator = ChimeraAdManagerCreatorImpl()
        val expected = createAdSize()

        val manager = creator.newAdManager(null, expected, "ca-app-pub-test/3", null, 4323000)

        assertSame(expected, manager.getAdSize())
    }

    @Test
    fun setAdSizeUpdatesReturnedAdSize() {
        val initial = createAdSize(format = "320x50_mb", width = 320, height = 50)
        val updated = createAdSize(format = "728x90_as", width = 728, height = 90)
        val manager = LegacyAdManager(context = null, adSize = initial)

        assertSame(initial, manager.getAdSize())

        manager.setAdSize(updated)

        assertSame(updated, manager.getAdSize())
        assertEquals("728x90_as", manager.getAdSize()?.formatString)
    }

    @Test
    fun nullAdSizeIsHandledGracefully() {
        val creator = AdManagerCreatorImpl()

        val managerFromNew = creator.newAdManager(null, null, "ca-app-pub-test/4", null, 4323000)
        assertNull(managerFromNew.getAdSize())

        val managerFromByType = creator.newAdManagerByType(null, null, "ca-app-pub-test/5", null, 4323000, 2)
        assertNull(managerFromByType.getAdSize())

        val directManager = LegacyAdManager(context = null)
        assertNull(directManager.getAdSize())

        val updated = createAdSize()
        directManager.setAdSize(updated)
        assertSame(updated, directManager.getAdSize())

        directManager.setAdSize(null)
        assertNull(directManager.getAdSize())
    }
}
