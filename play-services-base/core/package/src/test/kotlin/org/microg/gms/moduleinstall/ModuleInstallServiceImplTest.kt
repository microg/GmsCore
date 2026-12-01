/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.moduleinstall

import com.google.android.gms.common.Feature
import com.google.android.gms.common.moduleinstall.ModuleAvailabilityResponse
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusCodes
import com.google.android.gms.common.moduleinstall.internal.ApiFeatureRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModuleInstallServiceImplTest {
    @Test
    fun `reports an unsupported OCR module as unavailable`() {
        val response = moduleAvailability(requestFor("vision.ocr"))

        assertFalse(response.areModulesAvailable())
        assertEquals(ModuleAvailabilityResponse.AvailabilityStatus.STATUS_UNKNOWN_MODULE, response.availabilityStatus)
    }

    @Test
    fun `rejects installation of an unsupported OCR module`() {
        val result = moduleInstallResponse(requestFor("vision.ocr"))

        assertEquals(ModuleInstallStatusCodes.UNKNOWN_MODULE, result.status.statusCode)
        assertNull(result.response)
    }

    @Test
    fun `treats an empty request as already satisfied`() {
        val request = ApiFeatureRequest()

        val availability = moduleAvailability(request)
        val install = moduleInstallResponse(request)

        assertTrue(availability.areModulesAvailable())
        assertEquals(ModuleAvailabilityResponse.AvailabilityStatus.STATUS_ALREADY_AVAILABLE, availability.availabilityStatus)
        assertTrue(install.response!!.areModulesAlreadyInstalled())
    }

    private fun requestFor(featureName: String) = ApiFeatureRequest().apply {
        features = listOf(Feature(featureName))
    }
}
