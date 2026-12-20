/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.wearable;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import com.google.android.gms.wearable.ConnectionConfiguration;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.Implementation;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowBluetoothDevice;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, shadows = {BluetoothConnectionManagerTest.Device.class, BluetoothConnectionManagerTest.Socket.class})
public class BluetoothConnectionManagerTest {
    private WearableImpl wearable;
    private ConfigurationDatabaseHelper configs;
    private BluetoothConnectionManager manager;

    @Before public void setUp() {
        Socket.connected = new CountDownLatch(1);
        Socket.closed = new CountDownLatch(1);
        Device.denied = null;
        Device.deniedClients.clear();
        Context context = RuntimeEnvironment.getApplication();
        configs = new ConfigurationDatabaseHelper(context);
        Shadows.shadowOf(BluetoothAdapter.getDefaultAdapter()).setState(BluetoothAdapter.STATE_ON);
        wearable = new WearableImpl(context, new NodeDatabaseHelper(context), configs);
        manager = new BluetoothConnectionManager(context, wearable, new Handler(Looper.getMainLooper()));
    }

    @After public void tearDown() { manager.close(); wearable.stop(); }

    @Test public void disablingConfigCancelsPendingConnect() throws Exception {
        wearable.createConnection(new ConnectionConfiguration("watch", "00:11:22:33:44:55", 1, 1, true));
        manager.refresh();
        assertTrue(Socket.connected.await(1, TimeUnit.SECONDS));
        assertEquals(UUID.fromString("5e8945b0-9525-11e3-a5e2-0800200c9a66"), Device.service);
        configs.setEnabledState("watch", false);
        // Configuration refresh through the public API invalidates its cached list.
        wearable.disableConnection("watch");
        manager.refresh();
        assertTrue(Socket.closed.await(1, TimeUnit.SECONDS));
    }

    @Test public void shutdownCancelsPendingConnect() throws Exception {
        wearable.createConnection(new ConnectionConfiguration("watch", "00:11:22:33:44:55", 1, 1, true));
        manager.refresh();
        assertTrue(Socket.connected.await(1, TimeUnit.SECONDS));
        manager.close();
        assertTrue(Socket.closed.await(1, TimeUnit.SECONDS));
    }

    @Test public void dualBluetoothConfigStartsAndCancelsClient() throws Exception {
        wearable.createConnection(new ConnectionConfiguration("watch", "00:11:22:33:44:55", 5, 1, true));
        manager.refresh();
        assertTrue(Socket.connected.await(1, TimeUnit.SECONDS));
        assertEquals(UUID.fromString("5e8945b0-9525-11e3-a5e2-0800200c9a66"), Device.service);
        wearable.disableConnection("watch");
        manager.refresh();
        assertTrue(Socket.closed.await(1, TimeUnit.SECONDS));
    }

    @Test public void clientStoppedByMissingPermissionIsReplacedOnRefresh() throws Exception {
        // Both this manager and the one owned by WearableImpl start a client for the configuration.
        Device.denied = new CountDownLatch(2);
        wearable.createConnection(new ConnectionConfiguration("watch", "00:11:22:33:44:55", 1, 1, true));
        manager.refresh();
        assertTrue(Device.denied.await(2, TimeUnit.SECONDS));
        for (Thread client : Device.deniedClients) {
            client.join(2000);
            assertFalse(client.isAlive());
        }
        Device.denied = null;
        manager.refresh();
        assertTrue(Socket.connected.await(1, TimeUnit.SECONDS));
    }

    @Test public void nonClientAndNonBluetoothConfigurationsDoNotStartSockets() throws Exception {
        wearable.createConnection(new ConnectionConfiguration("network", "00:11:22:33:44:55", 2, 1, true));
        wearable.createConnection(new ConnectionConfiguration("server", "00:11:22:33:44:55", 5, 2, true));
        wearable.createConnection(new ConnectionConfiguration("disabled", "00:11:22:33:44:55", 5, 1, false));
        assertFalse(configs.getConfiguration("disabled").enabled);
        manager.refresh();
        assertFalse(Socket.connected.await(100, TimeUnit.MILLISECONDS));
    }
    @Implements(BluetoothDevice.class)
    public static class Device extends ShadowBluetoothDevice {
        static volatile UUID service;
        static volatile CountDownLatch denied;
        static final List<Thread> deniedClients = new CopyOnWriteArrayList<>();
        @Implementation protected BluetoothSocket createRfcommSocketToServiceRecord(UUID uuid) {
            CountDownLatch denied = Device.denied;
            if (denied != null) {
                deniedClients.add(Thread.currentThread());
                denied.countDown();
                throw new SecurityException("Missing BLUETOOTH_CONNECT");
            }
            service = uuid;
            return Shadow.newInstanceOf(BluetoothSocket.class);
        }
    }

    @Implements(BluetoothSocket.class)
    public static class Socket {
        static volatile CountDownLatch connected, closed;
        @Implementation protected void connect() throws IOException {
            connected.countDown();
            try { closed.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            throw new IOException("socket closed");
        }
        @Implementation protected void close() { closed.countDown(); }
    }
}
