/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.smartdevice;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ResultReceiver;
import android.webkit.WebView;
import androidx.webkit.WebViewFeature;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowWebView;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE,
        shadows = {SourceTransferWebViewTest.NoIsolationSupport.class, SourceTransferWebViewTest.NoSharedWebView.class})
public class SourceTransferWebViewTest {
    @Test public void unsupportedIsolationCancelsWithoutOpeningSharedLoginProfile() {
        final int[] terminalResult = {123};
        ResultReceiver receiver = new ResultReceiver(new Handler(Looper.getMainLooper())) {
            @Override protected void onReceiveResult(int code, Bundle data) {
                if (code != 1000) terminalResult[0] = code;
            }
        };
        Intent intent = new Intent().putExtra("receiver", receiver).putExtra("modern", true)
                .putExtra("url", "https://accounts.google.com/v3/signin/continue?flowName=SecondDeviceFallbackAndroid");
        try (org.robolectric.android.controller.ActivityController<SourceTransferActivity> controller =
                     Robolectric.buildActivity(SourceTransferActivity.class, intent)) {
            controller.create();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertTrue(controller.get().isFinishing());
            assertEquals(Activity.RESULT_CANCELED, terminalResult[0]);
        }
    }

    @Implements(value = WebViewFeature.class, isInAndroidSdk = false)
    public static class NoIsolationSupport {
        @Implementation public static boolean isStartupFeatureSupported(Context context, String feature) { return false; }
    }

    @Implements(WebView.class)
    public static class NoSharedWebView extends ShadowWebView {
        @Implementation protected void __constructor__(Context context) {
            throw new AssertionError("Must not open shared login profile when isolation is unavailable");
        }
    }
}
