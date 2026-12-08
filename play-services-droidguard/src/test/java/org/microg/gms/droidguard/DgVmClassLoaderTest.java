/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.droidguard;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DgVmClassLoaderTest {

    @Test
    public void delegatesPlatformAndHostAbiPackagesParentFirst() {
        assertTrue(DgVmClassLoader.shouldDelegateParentFirst("java.lang.String"));
        assertTrue(DgVmClassLoader.shouldDelegateParentFirst("javax.crypto.Mac"));
        assertTrue(DgVmClassLoader.shouldDelegateParentFirst("dalvik.system.DexClassLoader"));
        assertTrue(DgVmClassLoader.shouldDelegateParentFirst("android.os.Bundle"));
        assertTrue(DgVmClassLoader.shouldDelegateParentFirst("androidx.core.content.ContextCompat"));
        assertTrue(DgVmClassLoader.shouldDelegateParentFirst("org.microg.gms.droidguard.GuardCallback"));
        assertTrue(DgVmClassLoader.shouldDelegateParentFirst("com.google.android.gms.droidguard.internal.DroidGuardInitReply"));
    }

    @Test
    public void loadsVmInternalClassesChildFirst() {
        assertFalse(DgVmClassLoader.shouldDelegateParentFirst("com.google.ccc.abuse.droidguard.DroidGuard"));
        assertFalse(DgVmClassLoader.shouldDelegateParentFirst("com.google.ccc.abuse.droidguard.a"));
        assertFalse(DgVmClassLoader.shouldDelegateParentFirst("o.abc"));
    }

    @Test
    public void usesGmsCacheFolderName() {
        assertEquals("dg_cache", HandleProxyFactory.CACHE_FOLDER_NAME);
    }
}
