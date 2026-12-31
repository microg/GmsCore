/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

object ConstellationPhenotypes {
    const val DEFAULT_PROJECT_NUMBER = "496232013492"
    const val READ_ONLY_PROJECT_NUMBER = "745476177629"

    const val A2P_SMS_SIGNAL_GRANULARITY_HRS = 1L
    const val A2P_HISTORY_WINDOW_HOURS = 168L

    val FPNV_ALLOWED_CARRIER_IDS: Set<Int> = emptySet()

    val POLICY_IDS_ALLOWED_FOR_LOCAL_READ = setOf("emergency_location")
    val READ_ONLY_POLICY_IDS = setOf(
        "business_voice",
        "verifiedsmsconsent",
        "hint",
        "nearbysharing"
    )

    const val ENABLE_CLIENT_SIGNATURE = true
    const val ENABLE_READ_FLOW = true
}
