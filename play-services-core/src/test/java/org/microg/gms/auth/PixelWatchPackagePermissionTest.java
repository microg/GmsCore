/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.auth;

import org.junit.Test;
import org.microg.gms.common.GooglePackagePermission;
import org.microg.gms.common.PackageAndCertHash;

import java.util.EnumSet;

import static org.junit.Assert.*;
import static org.microg.gms.common.KnownGooglePackagesKt.getGooglePackagePermissions;
import static org.microg.gms.common.KnownGooglePackagesKt.isGooglePackage;

public class PixelWatchPackagePermissionTest {
    private static final String PACKAGE = "com.google.android.apps.wear.companion";
    private static final String CERTIFICATE_SHA256 =
            "48ed0058d1b6638e39a6e4c2df1c4d5fdf593f696bf31b09a88f93141eaf600f";

    @Test
    public void officialCompanionCanDiscoverAndSignInToItsAccounts() {
        PackageAndCertHash identity = new PackageAndCertHash(PACKAGE, "SHA-256", CERTIFICATE_SHA256);
        assertTrue(isGooglePackage(identity));
        assertEquals(EnumSet.of(GooglePackagePermission.ACCOUNT, GooglePackagePermission.AUTH,
                GooglePackagePermission.OWNER), getGooglePackagePermissions(identity));
    }

    @Test
    public void packageNameAloneDoesNotGrantAccountAccess() {
        PackageAndCertHash identity = new PackageAndCertHash(PACKAGE, "SHA-256",
                "0000000000000000000000000000000000000000000000000000000000000000");
        assertFalse(isGooglePackage(identity));
        assertTrue(getGooglePackagePermissions(identity).isEmpty());
    }

    @Test
    public void companionCertificateDoesNotGrantOtherPackagesAccountAccess() {
        PackageAndCertHash identity = new PackageAndCertHash("org.example.unrelated", "SHA-256", CERTIFICATE_SHA256);
        assertFalse(isGooglePackage(identity));
        assertTrue(getGooglePackagePermissions(identity).isEmpty());
    }

    @Test
    public void certificateAlgorithmMustMatch() {
        PackageAndCertHash identity = new PackageAndCertHash(PACKAGE, "SHA1", CERTIFICATE_SHA256);
        assertFalse(isGooglePackage(identity));
        assertTrue(getGooglePackagePermissions(identity).isEmpty());
    }
}
