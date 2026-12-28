/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.fido.core.transport.screenlock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.security.cert.Certificate
import java.security.cert.CertificateExpiredException
import java.security.cert.X509Certificate

class ScreenLockAttestationTest {
    private val leaf = mock(X509Certificate::class.java)
    private val chain = arrayOf<Certificate>(leaf)
    private val oid = "1.3.6.1.4.1.11129.2.1.17"

    @Test
    fun timeValidCertificateWithoutAttestationIsNotEligible() {
        assertFalse(chain.hasKeyAttestationExtension())
    }

    @Test
    fun extensionOnIssuerAloneIsNotEnough() {
        val issuer = mock(X509Certificate::class.java)
        `when`(issuer.getExtensionValue(oid)).thenReturn(byteArrayOf(1))
        assertFalse(arrayOf<Certificate>(leaf, issuer).hasKeyAttestationExtension())
    }

    @Test
    fun acceptsTimeValidLeafWithExtension() {
        `when`(leaf.getExtensionValue(oid)).thenReturn(byteArrayOf(1))
        assertTrue(chain.hasKeyAttestationExtension())
    }

    @Test
    fun rejectsExpiredLeafEvenWithExtension() {
        `when`(leaf.getExtensionValue(oid)).thenReturn(byteArrayOf(1))
        doThrow(CertificateExpiredException()).`when`(leaf).checkValidity()
        assertFalse(chain.hasKeyAttestationExtension())
    }

    @Test
    fun rejectsEmptyExtension() {
        `when`(leaf.getExtensionValue(oid)).thenReturn(byteArrayOf())
        assertFalse(chain.hasKeyAttestationExtension())
    }

    @Test
    fun rejectsEmptyChain() {
        assertFalse(emptyArray<Certificate>().hasKeyAttestationExtension())
    }
}
