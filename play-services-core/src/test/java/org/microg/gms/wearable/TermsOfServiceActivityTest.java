/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.wearable;

import android.app.Activity;
import android.content.Intent;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE)
public class TermsOfServiceActivityTest {
    @Test public void freshCompanionSetupCompletesWithoutAnAdditionalAgreementPrompt() throws Exception {
        Class<? extends Activity> entryPoint = Class.forName(
                "com.google.android.gms.wearable.consent.TermsOfServiceActivity").asSubclass(Activity.class);
        Intent intent = new Intent().putExtra("terms_context", 0).putExtra("is_le_device", false);
        try (org.robolectric.android.controller.ActivityController<? extends Activity> controller =
                     Robolectric.buildActivity(entryPoint, intent)) {
            controller.create();
            Activity activity = controller.get();
            assertTrue("Companion must receive completion without another prompt", activity.isFinishing());
            assertEquals(Activity.RESULT_OK, Shadows.shadowOf(activity).getResultCode());
            assertNull("No optional consents or account authorization returned", Shadows.shadowOf(activity).getResultIntent());
        }
    }
}
