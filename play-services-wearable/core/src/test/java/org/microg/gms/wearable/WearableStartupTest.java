/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.wearable;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.IntentFilter;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import java.util.concurrent.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class WearableStartupTest {
    @Test public void bluetoothInitializationFailureReachesCallerWithoutHanging() throws Exception {
        Context base = RuntimeEnvironment.getApplication();
        SecurityException expected = new SecurityException("Bluetooth startup denied");
        Context failing = new ContextWrapper(base) {
            @Override public Intent registerReceiver(BroadcastReceiver receiver, IntentFilter filter) {
                Thread.currentThread().setUncaughtExceptionHandler((thread, error) -> {});
                throw expected;
            }
        };
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<WearableImpl> startup = executor.submit(() -> new WearableImpl(failing,
                new NodeDatabaseHelper(base), new ConfigurationDatabaseHelper(base)));
        try {
            try {
                WearableImpl unexpected = startup.get(2, TimeUnit.SECONDS);
                unexpected.stop();
                fail("Startup must report the Bluetooth failure");
            } catch (ExecutionException failure) {
                assertTrue(failure.getCause() instanceof IllegalStateException);
                assertSame(expected, failure.getCause().getCause());
            }
        } finally {
            startup.cancel(true);
            executor.shutdownNow();
        }
    }
}
