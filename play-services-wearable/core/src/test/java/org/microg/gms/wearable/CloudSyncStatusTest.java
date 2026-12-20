/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.wearable;

import android.content.Context;
import android.os.Parcel;
import com.google.android.gms.common.api.CommonStatusCodes;
import com.google.android.gms.wearable.internal.GetCloudSyncOptInStatusResponse;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class CloudSyncStatusTest {
    @Test public void unavailableCloudSyncCompletesQueryWithoutClaimingConsent() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        WearableServiceImpl service = new WearableServiceImpl(context, null, context.getPackageName());
        GetCloudSyncOptInStatusResponse[] result = {null};
        service.getCloudSyncOptInStatus(new BaseWearableCallbacks() {
            @Override public void onGetCloudSyncOptInStatusResponse(GetCloudSyncOptInStatusResponse response) {
                result[0] = response;
            }
        });
        assertNotNull("Query must finish instead of hanging setup", result[0]);
        Parcel parcel = Parcel.obtain();
        try {
            result[0].writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            GetCloudSyncOptInStatusResponse decoded = GetCloudSyncOptInStatusResponse.CREATOR.createFromParcel(parcel);
            assertEquals(CommonStatusCodes.API_NOT_CONNECTED, decoded.statusCode);
            assertFalse(decoded.optInOrOutDone);
            assertFalse(decoded.optedIn);
        } finally { parcel.recycle(); }
    }
    @Test public void localSetupNeedsNoExtraAgreementAndKeepsOptionalOptInsOff() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        context.deleteDatabase("wear-consent.db");
        WearableServiceImpl service = new WearableServiceImpl(context, null, context.getPackageName());
        com.google.android.gms.wearable.internal.ConsentResponse[] result = {null};
        BaseWearableCallbacks callback = new BaseWearableCallbacks() {
            @Override public void onConsentResponse(com.google.android.gms.wearable.internal.ConsentResponse response) { result[0] = response; }
        };
        service.getConsentStatus(callback);
        assertEquals(0, result[0].statusCode);
        assertTrue(result[0].hasTosConsent);
        assertFalse(result[0].hasLoggingConsent);
        assertFalse(result[0].hasCloudSyncConsent);
        assertFalse(result[0].hasLocationConsent);
        context.deleteDatabase("wear-consent.db");
    }
    @Test public void unsupportedCloudMutationsAndWifiSyncAlwaysComplete() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        WearableServiceImpl service = new WearableServiceImpl(context, null, context.getPackageName());
        final int[] calls = {0};
        BaseWearableCallbacks callback = new BaseWearableCallbacks() {
            @Override public void onStatus(com.google.android.gms.common.api.Status status) {
                assertEquals(CommonStatusCodes.API_NOT_CONNECTED, status.getStatusCode());
                calls[0]++;
            }
        };
        service.optInCloudSync(callback, true);
        service.optInCloudSync(callback, false);
        service.setCloudSyncSetting(callback, true);
        service.setCloudSyncSetting(callback, false);
        service.syncWifiCredentials(callback);
        assertEquals(5, calls[0]);
    }

    @Test public void unsupportedLegacyCloudQueryCompletesWithError() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        WearableServiceImpl service = new WearableServiceImpl(context, null, context.getPackageName());
        final boolean[] called = {false};
        service.getCloudSyncOptInDone(new BaseWearableCallbacks() {
            @Override public void onGetCloudSyncOptInOutDoneResponse(com.google.android.gms.wearable.internal.GetCloudSyncOptInOutDoneResponse response) {
                assertEquals(CommonStatusCodes.API_NOT_CONNECTED, response.statusCode);
                assertFalse(response.optInOrOutDone);
                called[0] = true;
            }
        });
        assertTrue(called[0]);
    }
}
