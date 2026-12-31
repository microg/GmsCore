/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.wearable;

import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.content.ContentProvider;
import android.content.ContentValues;
import com.google.android.gms.wearable.ConnectionConfiguration;
import org.junit.*;
import org.junit.runner.RunWith;
import org.microg.gms.settings.SettingsContract;
import org.microg.wearable.proto.MessagePiece;
import org.microg.wearable.proto.RootMessage;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import java.io.DataInputStream;
import java.net.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class EmulatorConnectionTest {
    private Context context;
    private ConfigurationDatabaseHelper database;
    private WearableImpl wearable;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        Shadows.shadowOf(context.getContentResolver()).registerProviderInternal(
                SettingsContract.INSTANCE.getAuthority(context), new ContentProvider() {
                    @Override public boolean onCreate() { return true; }
                    @Override public String getType(Uri uri) { return null; }
                    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
                    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new UnsupportedOperationException(); }
                    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
                    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                                  String[] args, String order) {
                        MatrixCursor result = new MatrixCursor(projection);
                        result.addRow(new Object[]{0L});
                        return result;
                    }
                });
        database = new ConfigurationDatabaseHelper(context);
    }

    @After public void tearDown() throws Exception {
        if (wearable != null) {
            wearable.stop();
            wearable.networkHandler.getLooper().getThread().join(2000);
        }
        database.close();
    }

    @Test public void enabledEmulatorConfigStartsListenerWithoutSeparateEnableCall() throws Exception {
        wearable = new WearableImpl(context, new NodeDatabaseHelper(context), database);
        wearable.createConnection(emulator(null, true));
        assertHandshake();
        // Replacing the enabled configuration must not start another competing listener.
        wearable.createConnection(emulator(null, true));
        assertHandshake();
    }

    @Test public void storedNamedEmulatorConfigStartsAfterServiceRestart() throws Exception {
        database.putConfiguration(emulator("Wear emulator", true));
        wearable = new WearableImpl(context, new NodeDatabaseHelper(context), database);
        assertHandshake();
    }

    @Test public void disabledAndDeletedConfigsCloseListenerWithoutChangingBluetoothConfig() throws Exception {
        database.putConfiguration(new ConnectionConfiguration("physical", "00:11:22:33:44:55", 5, 1, false));
        wearable = new WearableImpl(context, new NodeDatabaseHelper(context), database);
        wearable.createConnection(emulator(null, false));
        assertNotListening();
        wearable.enableConnection("server");
        assertHandshake();
        wearable.disableConnection("server");
        assertNotListening();
        wearable.enableConnection("server");
        assertHandshake();
        wearable.deleteConnection("server");
        assertNotListening();
        assertNotNull(database.getConfiguration("physical"));
        assertFalse(database.getConfiguration("physical").enabled);
    }

    private static ConnectionConfiguration emulator(String name, boolean enabled) {
        return new ConnectionConfiguration(name, null, 2, 2, enabled);
    }

    private void drain() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        wearable.networkHandler.post(done::countDown);
        assertTrue(done.await(2, TimeUnit.SECONDS));
    }

    private void assertHandshake() throws Exception {
        drain();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        Socket socket;
        while (true) {
            try {
                socket = new Socket(InetAddress.getLoopbackAddress(), 5601);
                break;
            } catch (ConnectException e) {
                if (System.nanoTime() >= deadline) throw e;
                Thread.sleep(10);
            }
        }
        try (Socket connected = socket) {
            connected.setSoTimeout(2000);
            DataInputStream input = new DataInputStream(connected.getInputStream());
            int length = input.readInt();
            assertTrue(length > 0 && length < 4096);
            byte[] piece = new byte[length];
            input.readFully(piece);
            RootMessage message = RootMessage.ADAPTER.decode(MessagePiece.ADAPTER.decode(piece).data);
            assertNotNull(message.connect);
            assertEquals(wearable.getLocalNodeId(), message.connect.id);
        }
    }

    private void assertNotListening() throws Exception {
        drain();
        try (Socket ignored = new Socket(InetAddress.getLoopbackAddress(), 5601)) {
            fail("Disabled emulator transport still accepts connections");
        } catch (ConnectException expected) {
            // The persisted configuration controls the real listening socket.
        }
    }
}
