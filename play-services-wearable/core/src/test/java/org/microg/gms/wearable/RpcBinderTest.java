/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.wearable;

import android.content.Context;
import android.os.BadParcelableException;
import android.os.Binder;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class RpcBinderTest {
    private static final String SERVICE = "com.google.android.gms.wearable.internal.IWearableService";
    private static final String CALLBACKS = "com.google.android.gms.wearable.internal.IWearableCallbacks";
    private RecordingWearable wearable;
    private WearableServiceImpl service;
    private RpcCallbackBinder callbacks;
    private String owner;

    @Before public void setUp() {
        Context context = RuntimeEnvironment.getApplication();
        owner = context.getPackageName();
        wearable = new RecordingWearable(context);
        service = new WearableServiceImpl(context, wearable, owner);
        callbacks = new RpcCallbackBinder();
    }

    @After public void tearDown() { wearable.stop(); }

    @Test public void legacyRequestWaitsForRemoteResponseAndUsesStockCallbackLayout() throws Exception {
        transact(58, false, 0, false);
        assertRequest(0);
        assertEquals(0, callbacks.calls);

        wearable.callback.complete(0, 16338, new byte[]{4, 8, 15});
        awaitCalls(1);
        assertEquals(0, callbacks.status);
        assertEquals(16338, callbacks.requestId);
        assertArrayEquals(new byte[]{4, 8, 15}, callbacks.payload);
    }

    @Test public void optionsRequestPreservesDeliveryModeAndAcceptsUnknownSafeparcelFields() throws Exception {
        transact(60, true, 1, false);
        assertRequest(1);
        wearable.callback.complete(15, -1, new byte[0]);
        awaitCalls(1);
        assertEquals(15, callbacks.status);
        assertEquals(-1, callbacks.requestId);
        assertArrayEquals(new byte[0], callbacks.payload);
    }

    @Test public void optionsRequestPreservesDefaultDeliveryMode() throws Exception {
        transact(60, true, 0, false);
        assertRequest(0);
    }

    @Test public void nullOptionsCompleteWithStockInternalErrorWithoutSending() throws Exception {
        transact(60, false, 0, false);
        awaitCalls(1);
        assertNull(wearable.callback);
        assertEquals(8, callbacks.status);
        assertEquals(-1, callbacks.requestId);
        assertArrayEquals(new byte[0], callbacks.payload);
    }

    @Test public void slowClientCallbackDoesNotRunOnMainLooper() throws Exception {
        callbacks.release = new CountDownLatch(1);
        transact(58, false, 0, false);
        wearable.callback.complete(0, 16338, new byte[]{1});
        // The main looper is never idled here: delivery must not depend on it.
        assertTrue(callbacks.entered.await(2, TimeUnit.SECONDS));
        Thread dispatcher = callbacks.threads.get(0);
        assertNotSame(Looper.getMainLooper().getThread(), dispatcher);
        assertNotSame(wearable.networkHandler.getLooper().getThread(), dispatcher);
        callbacks.release.countDown();
        awaitCalls(1);
        assertEquals(16338, callbacks.requestId);
    }

    @Test public void clientExceptionReplyIsContainedAtCallbackBoundary() throws Exception {
        callbacks.failure = new IllegalStateException("Client rejected RpcResponse");
        transact(58, false, 0, false);
        wearable.callback.complete(0, 16338, new byte[]{1});
        awaitCalls(1);
        callbacks.failure = null;
        wearable.callback.complete(0, 16339, new byte[]{2});
        awaitCalls(2);
        assertEquals(16339, callbacks.requestId);
        // An escaped exception would have killed the dispatching thread (a process crash on Android).
        assertSame(callbacks.threads.get(0), callbacks.threads.get(1));
    }

    @Test public void missingCallbackIsRejectedBeforeSending() throws Exception {
        for (int code : new int[]{58, 60}) {
            try {
                transact(null, code, false, 0, false);
                fail("Missing callback must be rejected");
            } catch (IllegalArgumentException expected) {
                assertNull(wearable.callback);
            }
        }
    }

    @Test public void nullTargetNodeCompletesWithNotConnectedInsteadOfCrashing() throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SERVICE);
            data.writeStrongBinder(callbacks);
            data.writeString(null);
            data.writeString("/device_info/android_id");
            data.writeByteArray(new byte[]{1, 2, 3});
            data.setDataPosition(0);
            assertTrue(service.onTransact(58, data, reply, 0));
            reply.setDataPosition(0);
            reply.readException();
            awaitCalls(1);
            assertNull(wearable.callback);
            assertEquals(4000, callbacks.status);
            assertEquals(-1, callbacks.requestId);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    @Test public void trailingArgumentsAreRejectedBeforeSending() throws Exception {
        try {
            transact(60, true, 1, true);
            fail("Trailing binder arguments must be rejected");
        } catch (BadParcelableException expected) {
            assertNull(wearable.callback);
        }
    }

    @Test public void wrongInterfaceIsRejectedBeforeSending() throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(CALLBACKS);
            data.setDataPosition(0);
            try {
                service.onTransact(58, data, reply, 0);
                fail("Wrong descriptor must be rejected");
            } catch (SecurityException expected) {
                assertNull(wearable.callback);
            }
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private void assertRequest(int option) {
        assertEquals(owner, wearable.owner);
        assertEquals("watch-node", wearable.node);
        assertEquals("/device_info/android_id", wearable.path);
        assertArrayEquals(new byte[]{1, 2, 3}, wearable.payload);
        assertEquals(option, wearable.option);
        assertNotNull(wearable.callback);
    }

    private void awaitCalls(int calls) throws Exception {
        assertTrue(callbacks.delivered.tryAcquire(calls - callbacks.awaited, 2, TimeUnit.SECONDS));
        callbacks.awaited = calls;
        assertEquals(calls, callbacks.calls);
    }

    private void transact(int code, boolean optionsPresent, int option, boolean trailing) throws Exception {
        transact(callbacks, code, optionsPresent, option, trailing);
    }

    private void transact(IBinder binder, int code, boolean optionsPresent, int option, boolean trailing) throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SERVICE);
            data.writeStrongBinder(binder);
            data.writeString("watch-node");
            data.writeString("/device_info/android_id");
            data.writeByteArray(new byte[]{1, 2, 3});
            if (code == 60) {
                data.writeInt(optionsPresent ? 1 : 0);
                if (optionsPresent) {
                    // Stock MessageOptions: safeparcel field 2, no version field.
                    data.writeInt(0xffff4f45);
                    data.writeInt(16);
                    data.writeInt(0x40002);
                    data.writeInt(option);
                    data.writeInt(0x40063);
                    data.writeInt(123);
                }
            }
            if (trailing) data.writeInt(99);
            data.setDataPosition(0);
            assertTrue(service.onTransact(code, data, reply, 0));
            reply.setDataPosition(0);
            reply.readException();
            assertEquals(0, reply.dataAvail());
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static class RecordingWearable extends WearableImpl {
        String owner, node, path;
        byte[] payload;
        int option;
        RpcCallback callback;

        RecordingWearable(Context context) {
            super(context, new NodeDatabaseHelper(context), new ConfigurationDatabaseHelper(context));
        }

        @Override public void sendRequest(String packageName, String nodeId, String path, byte[] data,
                                          int messageOption, RpcCallback callback) {
            owner = packageName;
            node = nodeId;
            this.path = path;
            payload = data;
            option = messageOption;
            this.callback = callback;
        }
    }

    private static class RpcCallbackBinder extends Binder {
        final Semaphore delivered = new Semaphore(0);
        final CountDownLatch entered = new CountDownLatch(1);
        final List<Thread> threads = new CopyOnWriteArrayList<>();
        volatile CountDownLatch release;
        volatile RuntimeException failure;
        int awaited, calls, status, requestId;
        byte[] payload;

        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            assertEquals(34, code);
            assertEquals(0, flags & IBinder.FLAG_ONEWAY);
            data.enforceInterface(CALLBACKS);
            assertEquals(1, data.readInt());
            int header = data.readInt();
            assertEquals(20293, header & 0xffff);
            int size = (header >>> 16) == 0xffff ? data.readInt() : header >>> 16;
            int end = data.dataPosition() + size;
            boolean sawStatus = false, sawRequestId = false, sawPayload = false;
            while (data.dataPosition() < end) {
                int fieldHeader = data.readInt();
                int fieldSize = (fieldHeader >>> 16) == 0xffff ? data.readInt() : fieldHeader >>> 16;
                int fieldEnd = data.dataPosition() + fieldSize;
                switch (fieldHeader & 0xffff) {
                    case 1: status = data.readInt(); sawStatus = true; break;
                    case 2: requestId = data.readInt(); sawRequestId = true; break;
                    case 3: payload = data.createByteArray(); sawPayload = true; break;
                    default: fail("Unexpected RpcResponse field: " + (fieldHeader & 0xffff));
                }
                assertEquals(fieldEnd, data.dataPosition());
            }
            assertTrue(sawStatus);
            assertTrue(sawRequestId);
            assertTrue(sawPayload);
            assertEquals(end, data.dataPosition());
            assertEquals(0, data.dataAvail());
            threads.add(Thread.currentThread());
            calls++;
            entered.countDown();
            try {
                if (release != null) assertTrue(release.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            if (failure != null) reply.writeException(failure);
            else reply.writeNoException();
            delivered.release();
            return true;
        }
    }
}
