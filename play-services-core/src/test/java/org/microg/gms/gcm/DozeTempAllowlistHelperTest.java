/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.gcm;

import android.content.pm.PackageManager;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DozeTempAllowlistHelperTest {

    private final List<String> loggedMessages = new ArrayList<>();
    private final DozeTempAllowlistHelper.WarningLogger testLogger = (tag, message) ->
            loggedMessages.add(tag + ": " + message);

    @Before
    public void setUp() {
        DozeTempAllowlistHelper.resetWarningStateForTests();
        loggedMessages.clear();
    }

    @Test
    public void preMarshmallowDoesNotRequireTempAllowlist() {
        assertFalse(DozeTempAllowlistHelper.isTempAllowlistRequired(22));
        assertTrue(DozeTempAllowlistHelper.hasTempAllowlistPermission(22, PackageManager.PERMISSION_DENIED));
        assertFalse(DozeTempAllowlistHelper.warnOnceOnInitIfMissing(
                22, PackageManager.PERMISSION_DENIED, "GmsGcmMcsSvc", testLogger));
        assertFalse(DozeTempAllowlistHelper.warnOnceOnDeliveryIfUnavailable(
                22, false, "org.example.chat", "GmsGcmMcsSvc", testLogger));
        assertTrue(loggedMessages.isEmpty());
    }

    @Test
    public void grantedPermissionDoesNotLogWarnings() {
        assertTrue(DozeTempAllowlistHelper.isTempAllowlistRequired(23));
        assertTrue(DozeTempAllowlistHelper.hasTempAllowlistPermission(35, PackageManager.PERMISSION_GRANTED));
        assertFalse(DozeTempAllowlistHelper.warnOnceOnInitIfMissing(
                35, PackageManager.PERMISSION_GRANTED, "GmsGcmMcsSvc", testLogger));
        assertFalse(DozeTempAllowlistHelper.warnOnceOnDeliveryIfUnavailable(
                35, true, "org.example.chat", "GmsGcmMcsSvc", testLogger));
        assertTrue(loggedMessages.isEmpty());
    }

    @Test
    public void missingPermissionOnInitLogsWarningExactlyOnce() {
        assertFalse(DozeTempAllowlistHelper.hasTempAllowlistPermission(35, PackageManager.PERMISSION_DENIED));

        assertTrue(DozeTempAllowlistHelper.warnOnceOnInitIfMissing(
                35, PackageManager.PERMISSION_DENIED, "GmsGcmMcsSvc", testLogger));
        assertFalse(DozeTempAllowlistHelper.warnOnceOnInitIfMissing(
                35, PackageManager.PERMISSION_DENIED, "GmsGcmMcsSvc", testLogger));

        assertEquals(1, loggedMessages.size());
        assertTrue(loggedMessages.get(0).contains(DozeTempAllowlistHelper.PERMISSION_CHANGE_DEVICE_IDLE_TEMP_WHITELIST));
        assertTrue(loggedMessages.get(0).contains("Doze"));
    }

    @Test
    public void unavailableAllowlistOnDeliveryLogsWarningOnceWithoutSpam() {
        assertTrue(DozeTempAllowlistHelper.warnOnceOnDeliveryIfUnavailable(
                35, false, "org.example.messenger", "GmsGcmMcsSvc", testLogger));
        assertFalse(DozeTempAllowlistHelper.warnOnceOnDeliveryIfUnavailable(
                35, false, "org.example.voip", "GmsGcmMcsSvc", testLogger));
        assertFalse(DozeTempAllowlistHelper.warnOnceOnDeliveryIfUnavailable(
                29, false, "org.example.mail", "GmsGcmMcsSvc", testLogger));

        assertEquals(1, loggedMessages.size());
        assertTrue(loggedMessages.get(0).contains("org.example.messenger"));
        assertTrue(loggedMessages.get(0).contains(DozeTempAllowlistHelper.PERMISSION_CHANGE_DEVICE_IDLE_TEMP_WHITELIST));
    }

    @Test
    public void initAndDeliveryWarningsEachEmitOncePerLifecycle() {
        assertTrue(DozeTempAllowlistHelper.warnOnceOnInitIfMissing(
                31, PackageManager.PERMISSION_DENIED, "GmsGcmMcsSvc", testLogger));
        assertTrue(DozeTempAllowlistHelper.warnOnceOnDeliveryIfUnavailable(
                31, false, "org.example.app", "GmsGcmMcsSvc", testLogger));
        assertFalse(DozeTempAllowlistHelper.warnOnceOnInitIfMissing(
                31, PackageManager.PERMISSION_DENIED, "GmsGcmMcsSvc", testLogger));
        assertFalse(DozeTempAllowlistHelper.warnOnceOnDeliveryIfUnavailable(
                31, false, "org.example.app2", "GmsGcmMcsSvc", testLogger));

        assertEquals(2, loggedMessages.size());
    }
}
