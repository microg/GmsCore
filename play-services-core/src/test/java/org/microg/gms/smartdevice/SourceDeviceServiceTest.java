/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.smartdevice;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.DeadObjectException;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.Parcel;
import android.os.ResultReceiver;
import android.os.Handler;
import android.os.Looper;
import android.app.Activity;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.common.internal.ConnectionInfo;
import com.google.android.gms.common.internal.GetServiceRequest;
import com.google.android.gms.common.internal.IGmsCallbacks;
import com.google.android.gms.smartdevice.d2d.AccountTransferResult;
import com.google.android.gms.smartdevice.d2d.BootstrapAccount;
import com.google.android.gms.smartdevice.d2d.BootstrapConfigurations;
import com.google.android.gms.smartdevice.d2d.internal.IDirectTransferListener;
import com.google.android.gms.smartdevice.d2d.internal.ISourceDeviceCallbacks;
import com.google.android.gms.smartdevice.d2d.internal.ISourceDeviceService;
import com.google.android.gms.smartdevice.directtransfer.DirectTransferConfigurations;
import com.google.android.gms.smartdevice.directtransfer.internal.IDirectTransferCallback;
import com.google.android.gms.smartdevice.directtransfer.internal.ISourceDirectTransferService;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.microg.gms.common.GmsService;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowPendingIntent;

import java.io.FileDescriptor;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE)
public class SourceDeviceServiceTest {
    private static final Account ACCOUNT = new Account("first@example.invalid", "com.google");
    /** Gives the test caller Google account access, as {@code PackageUtils.callerHasGooglePackagePermission} accepts it. */
    private static final String EXTENDED_ACCESS = "org.microg.gms.EXTENDED_ACCESS";
    private ServiceController<SourceDeviceService> controller;
    private SourceDeviceService service;
    private boolean destroyed;

    @Before public void setUp() {
        controller = Robolectric.buildService(SourceDeviceService.class).create();
        service = controller.get();
        org.robolectric.Shadows.shadowOf(service.getApplication()).grantPermissions(EXTENDED_ACCESS);
        AccountManager.get(service).addAccountExplicitly(ACCOUNT, null, null);
    }

    @After public void tearDown() {
        if (!destroyed) controller.destroy();
    }

    @Test public void failedStartAcknowledgementReleasesTransferSlotAndPipes() throws Exception {
        ISourceDeviceService source = legacy();
        ParcelFileDescriptor[] pipes = pipes();
        FileDescriptor input = pipes[0].getFileDescriptor(), output = pipes[1].getFileDescriptor();
        try {
            source.startDirectTransfer(new DisconnectedCaller(), configuration(), pipes, new Listener());
        } catch (DeadObjectException ignored) {
        }
        assertFalse(input.valid());
        assertFalse(output.valid());
        StartResult retry = new StartResult();
        source.startDirectTransfer(retry, configuration(), pipes(), new Listener());
        assertEquals(0, retry.status.getStatusCode());
    }

    @Test public void failedModernStartAcknowledgementReleasesTransferSlot() throws Exception {
        ISourceDirectTransferService source = modern();
        DirectTransferConfigurations config = new DirectTransferConfigurations();
        config.bootstrapAccounts = Collections.singletonList(new BootstrapAccount(ACCOUNT.name, ACCOUNT.type));
        try {
            source.start(new IDirectTransferCallback.Stub() {
                @Override public void onResult(Status status) throws DeadObjectException { throw new DeadObjectException(); }
            }, config, pipes(), new Listener());
        } catch (DeadObjectException ignored) {
        }
        Status[] retry = {null};
        source.start(new IDirectTransferCallback.Stub() {
            @Override public void onResult(Status status) { retry[0] = status; }
        }, config, pipes(), new Listener());
        assertEquals(0, retry[0].getStatusCode());
    }

    @Test public void rejectedWorkerReleasesTransferPipes() throws Exception {
        ISourceDeviceService source = legacy();
        controller.destroy();
        destroyed = true;
        ParcelFileDescriptor[] pipes = pipes();
        FileDescriptor input = pipes[0].getFileDescriptor(), output = pipes[1].getFileDescriptor();
        try {
            source.startDirectTransfer(new StartResult(), configuration(), pipes, new Listener());
        } catch (RejectedExecutionException ignored) {
        }
        assertFalse(input.valid());
        assertFalse(output.valid());
    }

    /** The transfer worker needs API 24 ({@code CompletableFuture}) and API 23 ({@code isDeviceSecure}). */
    @Test @Config(sdk = 19) public void bothTransferServicesAreUnavailableBeforeApi24() throws Exception {
        for (GmsService type : new GmsService[]{GmsService.SMARTDEVICE_D2D_SOURCE_DEVICE, GmsService.SMARTDEVICE_SOURCE_DIRECT_TRANSFER}) {
            Bound bound = new Bound();
            service.handleServiceRequest(bound, new GetServiceRequest(type.SERVICE_ID), type);
            assertNotEquals(0, bound.status);
            assertNull(bound.binder);
        }
    }

    @Test public void callerWithoutAccountAccessCannotBindEitherTransferService() throws Exception {
        org.robolectric.Shadows.shadowOf(service.getApplication()).denyPermissions(EXTENDED_ACCESS);
        for (GmsService type : new GmsService[]{GmsService.SMARTDEVICE_D2D_SOURCE_DEVICE, GmsService.SMARTDEVICE_SOURCE_DIRECT_TRANSFER}) {
            Bound bound = new Bound();
            try {
                service.handleServiceRequest(bound, new GetServiceRequest(type.SERVICE_ID), type);
                fail(type + " must reject a caller without account access");
            } catch (SecurityException expected) {
                assertTrue(expected.getMessage(), expected.getMessage().endsWith("is not authorized"));
            }
            assertNull(bound.binder);
        }
    }

    @Test @Config(shadows = CancelBeforeUi.class)
    public void cancellationDuringUiRegistrationDoesNotPublishUi() throws Exception {
        Listener listener = new Listener();
        Class<?> type = Class.forName(SourceDeviceService.class.getName() + "$Transfer");
        Constructor<?> constructor = type.getDeclaredConstructor(SourceDeviceService.class, int.class, List.class,
                ParcelFileDescriptor[].class, IDirectTransferListener.class);
        constructor.setAccessible(true);
        Object transfer = constructor.newInstance(service, Process.myUid(), Collections.singletonList(ACCOUNT), pipes(), listener);
        Method close = type.getDeclaredMethod("close");
        Method show = type.getDeclaredMethod("show", String.class, boolean.class);
        close.setAccessible(true);
        show.setAccessible(true);
        CancelBeforeUi.hook = () -> {
            try {
                close.invoke(transfer);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        };
        try {
            show.invoke(transfer, null, true);
            fail("A canceled transfer must not wait for UI");
        } catch (InvocationTargetException expected) {
        } finally {
            CancelBeforeUi.hook = null;
        }
        assertTrue(listener.shown.isEmpty());
    }

    @Test @Config(shadows = ParcelResultReceiver.class)
    public void cancellationCallbackSurvivesCrossProcessBundleRoundTrip() throws Exception {
        final int[] canceled = {0};
        ResultReceiver cancellation = new ResultReceiver(new Handler(Looper.getMainLooper())) {
            @Override protected void onReceiveResult(int code, Bundle data) {
                if (code == Activity.RESULT_CANCELED) canceled[0]++;
            }
        };
        Class<?> type = Class.forName(SourceDeviceService.class.getName() + "$Transfer");
        Constructor<?> constructor = type.getDeclaredConstructor(SourceDeviceService.class, int.class, List.class,
                ParcelFileDescriptor[].class, IDirectTransferListener.class);
        constructor.setAccessible(true);
        IDirectTransferListener listener = new IDirectTransferListener.Stub() {
            @Override public void onShowUi(PendingIntent pending) {
                ResultReceiver receiver = org.robolectric.Shadows.shadowOf(pending).getSavedIntent().getParcelableExtra("receiver");
                Bundle registration = new Bundle();
                registration.putParcelable("cancellationReceiver", cancellation);
                Parcel parcel = Parcel.obtain();
                try {
                    parcel.writeBundle(registration);
                    parcel.setDataPosition(0);
                    Bundle received = parcel.readBundle(null);
                    // IPC ResultReceiver Bundles arrive without the application's class loader.
                    received.setClassLoader(new ClassLoader(null) {});
                    Method deliver = receiver.getClass().getDeclaredMethod("onReceiveResult", int.class, Bundle.class);
                    deliver.setAccessible(true);
                    deliver.invoke(receiver, 1000, received);
                    deliver.invoke(receiver, Activity.RESULT_OK, new Bundle());
                } catch (ReflectiveOperationException error) {
                    throw new AssertionError(error);
                } finally { parcel.recycle(); }
            }
            @Override public void onCompleted(AccountTransferResult[] results) {}
            @Override public void onError(int code, String description) {}
        };
        Object transfer = constructor.newInstance(service, Process.myUid(), Collections.singletonList(ACCOUNT), pipes(), listener);
        Method show = type.getDeclaredMethod("show", String.class, boolean.class);
        Method close = type.getDeclaredMethod("close");
        show.setAccessible(true);
        close.setAccessible(true);
        try {
            show.invoke(transfer, null, true);
            org.robolectric.Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals("Service must cancel the remote UI when its wait ends", 1, canceled[0]);
        } finally { close.invoke(transfer); }
    }

    private ISourceDeviceService legacy() throws Exception {
        Bound bound = new Bound();
        service.handleServiceRequest(bound, new GetServiceRequest(GmsService.SMARTDEVICE_D2D_SOURCE_DEVICE.SERVICE_ID), GmsService.SMARTDEVICE_D2D_SOURCE_DEVICE);
        return ISourceDeviceService.Stub.asInterface(bound.binder);
    }

    private ISourceDirectTransferService modern() throws Exception {
        Bound bound = new Bound();
        service.handleServiceRequest(bound, new GetServiceRequest(GmsService.SMARTDEVICE_SOURCE_DIRECT_TRANSFER.SERVICE_ID), GmsService.SMARTDEVICE_SOURCE_DIRECT_TRANSFER);
        return ISourceDirectTransferService.Stub.asInterface(bound.binder);
    }

    private static BootstrapConfigurations configuration() {
        BootstrapConfigurations config = new BootstrapConfigurations();
        config.bootstrapAccounts = Collections.singletonList(new BootstrapAccount(ACCOUNT.name, ACCOUNT.type));
        return config;
    }

    /** Service-side ends of two separate pipes, so a started worker fails at once on end of input. */
    private static ParcelFileDescriptor[] pipes() throws IOException {
        return new ParcelFileDescriptor[]{ParcelFileDescriptor.createPipe()[0], ParcelFileDescriptor.createPipe()[1]};
    }

    private static final class Bound extends IGmsCallbacks.Stub {
        int status = -1;
        IBinder binder;
        @Override public void onPostInitComplete(int statusCode, IBinder binder, Bundle params) { status = statusCode; this.binder = binder; }
        @Override public void onAccountValidationComplete(int statusCode, Bundle params) {}
        @Override public void onPostInitCompleteWithConnectionInfo(int statusCode, IBinder binder, ConnectionInfo info) { status = statusCode; this.binder = binder; }
    }

    private static final class StartResult extends SourceOperationCallbacks {
        Status status;
        @Override public void onStartDirectTransferResult(Status status) { this.status = status; }
    }

    /** A caller that died before the start acknowledgement reached it. */
    private static final class DisconnectedCaller extends ISourceDeviceCallbacks.Stub {
        @Override public void onBootstrappableAccountsResult(Status status, List<BootstrapAccount> accounts) {}
        @Override public void onStartDirectTransferResult(Status status) throws DeadObjectException { throw new DeadObjectException(); }
        @Override public void onAbortDirectTransferResult(Status status) {}
    }

    private static final class Listener extends IDirectTransferListener.Stub {
        final List<PendingIntent> shown = Collections.synchronizedList(new ArrayList<>());
        @Override public void onCompleted(AccountTransferResult[] results) {}
        @Override public void onShowUi(PendingIntent pendingIntent) { shown.add(pendingIntent); }
        @Override public void onError(int errorCode, String description) {}
    }

    /** Robolectric's default shadow bypasses Binder and drops delivery to unparceled receiver proxies. */
    @Implements(ResultReceiver.class)
    public static class ParcelResultReceiver {
        @org.robolectric.annotation.RealObject private ResultReceiver receiver;
        @Implementation protected void send(int code, Bundle data) {
            org.robolectric.shadow.api.Shadow.directlyOn(receiver, ResultReceiver.class, "send",
                    org.robolectric.util.ReflectionHelpers.ClassParameter.from(int.class, code),
                    org.robolectric.util.ReflectionHelpers.ClassParameter.from(Bundle.class, data));
        }
    }

    /** Runs a cancellation while the transfer is preparing its UI, before the UI is published. */
    @Implements(PendingIntent.class)
    public static class CancelBeforeUi extends ShadowPendingIntent {
        static volatile Runnable hook;
        @Implementation protected static PendingIntent getActivity(Context context, int requestCode, Intent intent, int flags) {
            Runnable pending = hook;
            hook = null;
            if (pending != null) pending.run();
            return ShadowPendingIntent.getActivity(context, requestCode, intent, flags);
        }
    }
}
