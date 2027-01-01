/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.vending.billing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.microg.vending.billing.core.PurchaseItem
import org.microg.vending.billing.core.ui.mergePurchaseItems

class SubscriptionPurchasePersistenceTest {
    @Test
    fun resolveSubscriptionTimestamp_updatesWhenPositiveAndPreservesWhenOmitted() {
        assertEquals(2_000_000L, resolveSubscriptionTimestamp(updated = 2_000_000L, existing = 1_000_000L))
        assertEquals(1_000_000L, resolveSubscriptionTimestamp(updated = 0L, existing = 1_000_000L))
        assertEquals(0L, resolveSubscriptionTimestamp(updated = 0L, existing = 0L))
    }

    @Test
    fun isSubscriptionExpired_onlyExpiresSubsWithPositivePastExpiry() {
        val now = 1_700_000_000_000L
        assertTrue(isSubscriptionExpired("subs", now - 1L, now))
        assertFalse(isSubscriptionExpired("subs", now + 60_000L, now))
        assertFalse(isSubscriptionExpired("subs", 0L, now))
        assertFalse(isSubscriptionExpired("inapp", now - 1L, now))
    }

    @Test
    fun mergePurchaseItems_preservesSubscriptionDatesAcrossPartialPurchaseResponse() {
        val ownedWithDates = PurchaseItem(
            type = "subs",
            sku = "plus_monthly",
            pkgName = "com.openai.chatgpt",
            purchaseToken = "tok-123",
            purchaseState = 0,
            jsonData = "{\"orderId\":\"GPA.1\"}",
            signature = "sig-1",
            startAt = 1_700_000_000_000L,
            expireAt = 1_702_592_000_000L
        )
        val partialUpdate = PurchaseItem(
            type = "subs",
            sku = "plus_monthly",
            pkgName = "com.openai.chatgpt",
            purchaseToken = "tok-123",
            purchaseState = 0,
            jsonData = "{\"orderId\":\"GPA.1-0\"}",
            signature = "sig-2"
        )

        val merged = mergePurchaseItems(listOf(ownedWithDates, partialUpdate))
        assertEquals(1, merged.size)
        assertEquals("{\"orderId\":\"GPA.1-0\"}", merged[0].jsonData)
        assertEquals("sig-2", merged[0].signature)
        assertEquals(1_700_000_000_000L, merged[0].startAt)
        assertEquals(1_702_592_000_000L, merged[0].expireAt)
    }
}
