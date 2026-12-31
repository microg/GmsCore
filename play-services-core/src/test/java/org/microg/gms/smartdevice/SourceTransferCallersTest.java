/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.smartdevice;

import org.junit.Test;
import org.microg.gms.common.GmsService;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.*;

public class SourceTransferCallersTest {
    private static final String MOBVOI = "com.mobvoi.companion.at";
    private static final String MOBVOI_CERTIFICATE = "639250f44a41120e225636905835bc2c142524ded45c40136258167b74665669";
    private static final String OTHER_CERTIFICATE = "0000000000000000000000000000000000000000000000000000000000000000";
    private static final GmsService DIRECT_TRANSFER = GmsService.SMARTDEVICE_SOURCE_DIRECT_TRANSFER;
    private static final GmsService LEGACY = GmsService.SMARTDEVICE_D2D_SOURCE_DEVICE;

    @Test public void listedCompanionMayUseDirectTransfer() {
        assertTrue(SourceTransferCallers.isAllowed(DIRECT_TRANSFER, false, MOBVOI, one(MOBVOI_CERTIFICATE)));
        assertTrue(SourceTransferCallers.isAllowed(DIRECT_TRANSFER, false, MOBVOI, one(MOBVOI_CERTIFICATE.toUpperCase(Locale.ROOT))));
    }

    @Test public void listedCompanionCannotUseTheAccountListingService() {
        assertFalse(SourceTransferCallers.isAllowed(LEGACY, false, MOBVOI, one(MOBVOI_CERTIFICATE)));
    }

    @Test public void companionPackageNeedsItsOwnCertificate() {
        assertFalse(SourceTransferCallers.isAllowed(DIRECT_TRANSFER, false, MOBVOI, one(OTHER_CERTIFICATE)));
        assertFalse(SourceTransferCallers.isAllowed(DIRECT_TRANSFER, false, MOBVOI, Collections.<String>emptyList()));
    }

    @Test public void companionCertificateDoesNotAdmitOtherPackages() {
        assertFalse(SourceTransferCallers.isAllowed(DIRECT_TRANSFER, false, "org.example.other", one(MOBVOI_CERTIFICATE)));
        assertFalse(SourceTransferCallers.isAllowed(DIRECT_TRANSFER, false, null, one(MOBVOI_CERTIFICATE)));
    }

    @Test public void companionWithSeveralSignersIsRejected() {
        assertFalse(SourceTransferCallers.isAllowed(DIRECT_TRANSFER, false, MOBVOI, Arrays.asList(MOBVOI_CERTIFICATE, OTHER_CERTIFICATE)));
    }

    @Test public void accountAccessAdmitsBothServices() {
        assertTrue(SourceTransferCallers.isAllowed(DIRECT_TRANSFER, true, "org.example.other", Collections.<String>emptyList()));
        assertTrue(SourceTransferCallers.isAllowed(LEGACY, true, "org.example.other", Collections.<String>emptyList()));
    }

    private static List<String> one(String certificate) {
        return Collections.singletonList(certificate);
    }
}
