/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.location.network

import org.junit.Assert.assertEquals
import org.junit.Test
import org.microg.gms.location.network.cell.CellDetails
import org.microg.gms.location.network.cell.CellDetails.Companion.Type

class CellOnlineLookupSelectionTest {
    @Test
    fun selectCellsForOnlineLookup_includesLearnedOnlyCellsLackingOnlineCache() {
        val learnedOnlyCell = CellDetails(type = Type.LTE, mcc = 262, mnc = 1, tac = 100, cid = 1001L)
        val cachedOnlineCell = CellDetails(type = Type.LTE, mcc = 262, mnc = 1, tac = 100, cid = 1002L)
        val negativeCachedCell = CellDetails(type = Type.LTE, mcc = 262, mnc = 1, tac = 100, cid = 1003L)

        val onlineCache = mapOf(
            cachedOnlineCell to "cached_fix",
            negativeCachedCell to "negative_cache"
        )

        val selected = selectCellsForOnlineLookup(
            listOf(learnedOnlyCell, cachedOnlineCell, negativeCachedCell)
        ) { cell -> onlineCache[cell] }

        assertEquals(listOf(learnedOnlyCell), selected)
    }
}
