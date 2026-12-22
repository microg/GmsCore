/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.auth.aang;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.RemoteException;

import com.google.android.gms.auth.aang.internal.IGoogleAuthAangCallbacks;
import com.google.android.gms.auth.aang.internal.IGoogleAuthAangService;
import com.google.android.gms.common.api.CommonStatusCodes;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.common.api.internal.IStatusCallback;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.FileDescriptor;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GoogleAuthAangBinderContractTest {

    private static final String SERVICE_DESCRIPTOR =
            "com.google.android.gms.auth.aang.internal.IGoogleAuthAangService";
    private static final String CALLBACKS_DESCRIPTOR =
            "com.google.android.gms.auth.aang.internal.IGoogleAuthAangCallbacks";

    private static IBinder forceProxyBinder(IBinder target) {
        return new IBinder() {
            @Override
            public String getInterfaceDescriptor() throws RemoteException {
                return target.getInterfaceDescriptor();
            }

            @Override
            public boolean pingBinder() {
                return target.pingBinder();
            }

            @Override
            public boolean isBinderAlive() {
                return target.isBinderAlive();
            }

            @Override
            public IInterface queryLocalInterface(String descriptor) {
                return null;
            }

            @Override
            public void dump(FileDescriptor fd, String[] args) throws RemoteException {
                target.dump(fd, args);
            }

            @Override
            public void dumpAsync(FileDescriptor fd, String[] args) throws RemoteException {
                target.dumpAsync(fd, args);
            }

            @Override
            public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
                return target.transact(code, data, reply, flags);
            }

            @Override
            public void linkToDeath(DeathRecipient recipient, int flags) throws RemoteException {
                target.linkToDeath(recipient, flags);
            }

            @Override
            public boolean unlinkToDeath(DeathRecipient recipient, int flags) {
                return target.unlinkToDeath(recipient, flags);
            }
        };
    }

    private static <T extends Parcelable> void writeTypedObject(Parcel parcel, T value) {
        if (value != null) {
            parcel.writeInt(1);
            value.writeToParcel(parcel, 0);
        } else {
            parcel.writeInt(0);
        }
    }

    private static void transactService(
            IBinder binder,
            int offset,
            IBinder callbackBinder,
            Parcelable request,
            String stringArg,
            boolean isClearToken
    ) throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SERVICE_DESCRIPTOR);
            data.writeStrongBinder(callbackBinder);
            if (isClearToken) {
                data.writeString(stringArg);
            } else {
                writeTypedObject(data, request);
            }
            assertTrue("Transaction offset " + offset + " should be handled",
                    binder.transact(IBinder.FIRST_CALL_TRANSACTION + offset, data, reply, 0));
            reply.readException();
            assertEquals("Unread bytes on service transaction offset " + offset, 0, data.dataAvail());
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static void transactCallback(
            IBinder binder,
            int offset,
            Status status,
            Parcelable arg1,
            Integer intArg1,
            Parcelable arg2
    ) throws RemoteException {
        Parcel data = Parcel.obtain();
        try {
            data.writeInterfaceToken(CALLBACKS_DESCRIPTOR);
            writeTypedObject(data, status);
            if (intArg1 != null) {
                data.writeInt(intArg1);
            } else {
                writeTypedObject(data, arg1);
            }
            if (offset == 6) {
                writeTypedObject(data, arg2);
            }
            assertTrue("Callback transaction offset " + offset + " should be handled",
                    binder.transact(IBinder.FIRST_CALL_TRANSACTION + offset, data, null, IBinder.FLAG_ONEWAY));
            assertEquals("Unread bytes on callback transaction offset " + offset, 0, data.dataAvail());
        } finally {
            data.recycle();
        }
    }

    @Test
    public void serviceRawTransactionsAndProxyDispatchAllFiveMethods() throws RemoteException {
        RecordingServiceStub serviceStub = new RecordingServiceStub();
        assertEquals(SERVICE_DESCRIPTOR, serviceStub.getInterfaceDescriptor());

        IBinder callbackBinder = new Binder();
        IBinder statusCallbackBinder = new Binder();

        GoogleAccount account = new GoogleAccount("gaia-42", "com.google", "alice@example.com");
        GetAccountsRequest getAccountsReq = new GetAccountsRequest(
                "com.google", Collections.singletonList("cap1"), Collections.singletonList("feat1"), true, true);
        GetTokenRequest getTokenReq = new GetTokenRequest(
                account, "gaia-42", Arrays.asList("openid", "email"), null, null, null,
                1, "delegatee", true, "opts".getBytes(StandardCharsets.UTF_8),
                "com.example.client", false, null, true, 3);
        HasCapabilitiesRequest hasCapReq = new HasCapabilitiesRequest(account, Arrays.asList("capA", "capB"));
        FetchAppRestrictionRequest fetchRestrictionReq = new FetchAppRestrictionRequest(account, "en-GB");

        transactService(serviceStub, 0, callbackBinder, getAccountsReq, null, false);
        transactService(serviceStub, 1, callbackBinder, getTokenReq, null, false);
        transactService(serviceStub, 2, statusCallbackBinder, null, "token-to-clear", true);
        transactService(serviceStub, 3, callbackBinder, hasCapReq, null, false);
        transactService(serviceStub, 4, callbackBinder, fetchRestrictionReq, null, false);

        assertEquals(Arrays.asList(
                "getAccounts", "getToken", "clearToken", "hasCapabilities", "fetchAppRestriction"
        ), serviceStub.calls);

        assertEquals("com.google", serviceStub.lastGetAccountsRequest.accountType);
        assertTrue(serviceStub.lastGetAccountsRequest.includeTransientAccounts);
        assertEquals(account, serviceStub.lastGetTokenRequest.account);
        assertArrayEquals("opts".getBytes(StandardCharsets.UTF_8), serviceStub.lastGetTokenRequest.tokenRequestOptions);
        assertEquals(3, serviceStub.lastGetTokenRequest.clientVersion);
        assertEquals("token-to-clear", serviceStub.lastClearedToken);
        assertNotNull(serviceStub.lastStatusCallback);
        assertEquals(Arrays.asList("capA", "capB"), serviceStub.lastHasCapabilitiesRequest.capabilities);
        assertEquals("en-GB", serviceStub.lastFetchRestrictionRequest.languageTag);

        Parcel unknownData = Parcel.obtain();
        Parcel unknownReply = Parcel.obtain();
        try {
            unknownData.writeInterfaceToken(SERVICE_DESCRIPTOR);
            assertFalse(serviceStub.transact(IBinder.FIRST_CALL_TRANSACTION + 5, unknownData, unknownReply, 0));
        } finally {
            unknownReply.recycle();
            unknownData.recycle();
        }

        // Also verify Proxy -> Stub round-trip via Stub.asInterface on a non-local IBinder.
        serviceStub.calls.clear();
        IGoogleAuthAangService proxy = IGoogleAuthAangService.Stub.asInterface(forceProxyBinder(serviceStub));
        IGoogleAuthAangCallbacks dummyCallbacks = new IGoogleAuthAangCallbacks.Default() {
            @Override
            public IBinder asBinder() {
                return callbackBinder;
            }
        };
        IStatusCallback dummyStatusCallback = new IStatusCallback.Stub() {
            @Override
            public void onResult(Status status) {
            }
        };
        proxy.getAccounts(dummyCallbacks, getAccountsReq);
        proxy.getToken(dummyCallbacks, getTokenReq);
        proxy.clearToken(dummyStatusCallback, "proxy-token");
        proxy.hasCapabilities(dummyCallbacks, hasCapReq);
        proxy.fetchAppRestriction(dummyCallbacks, fetchRestrictionReq);

        assertEquals(Arrays.asList(
                "getAccounts", "getToken", "clearToken", "hasCapabilities", "fetchAppRestriction"
        ), serviceStub.calls);
        assertEquals("proxy-token", serviceStub.lastClearedToken);
    }

    @Test
    public void callbacksRawTransactionsAndProxyDispatchIncludingThreeArgErrorDetails() throws RemoteException {
        RecordingCallbacksStub callbacksStub = new RecordingCallbacksStub();
        assertEquals(CALLBACKS_DESCRIPTOR, callbacksStub.getInterfaceDescriptor());

        GoogleAccount account = new GoogleAccount("gaia-99", "com.google", "carol@example.com");
        GetAccountsResponse accountsResp = new GetAccountsResponse(
                Collections.singletonList(account),
                Collections.singletonList(new AccountWithAppRestrictionState(
                        account, new AppRestrictionState(false, false)))
        );
        GetTokenResponse tokenResp = new GetTokenResponse(
                "ya29.token",
                new Oauth2TokenMetadata(1735000000L, Collections.singletonList("email"))
        );
        AppRestriction restriction = new AppRestriction(
                new AppRestrictionState(true, false),
                new AppRestrictionInfo("Blocked", "Close", "Appeal", "https://example.com", null)
        );
        ErrorDetails errorDetails = new ErrorDetails(true, true);
        Status signInRequired = new Status(CommonStatusCodes.SIGN_IN_REQUIRED, "NeedPermission");

        transactCallback(callbacksStub, 0, Status.SUCCESS, accountsResp, null, null);
        transactCallback(callbacksStub, 1, Status.SUCCESS, tokenResp, null, null);
        transactCallback(callbacksStub, 2, Status.SUCCESS, null, 2, null);
        transactCallback(callbacksStub, 3, Status.SUCCESS, restriction, null, null);
        transactCallback(callbacksStub, 6, signInRequired, null, null, errorDetails);
        transactCallback(callbacksStub, 6, Status.SUCCESS, tokenResp, null, errorDetails);

        assertEquals(Arrays.asList(
                "onGetAccounts",
                "onGetToken",
                "onHasCapabilities",
                "onFetchAppRestriction",
                "onGetTokenWithErrorDetails",
                "onGetTokenWithErrorDetails"
        ), callbacksStub.calls);

        assertEquals(Collections.singletonList(account), callbacksStub.lastAccountsResponse.visibleAccounts);
        assertEquals("ya29.token", callbacksStub.lastTokenResponse.token);
        assertEquals(2, callbacksStub.lastCapabilitiesResult);
        assertTrue(callbacksStub.lastAppRestriction.state.isAccountRestricted);

        assertEquals(CommonStatusCodes.SIGN_IN_REQUIRED, callbacksStub.errorDetailsStatuses.get(0).getStatusCode());
        assertEquals("NeedPermission", callbacksStub.errorDetailsStatuses.get(0).getStatusMessage());
        assertNull(callbacksStub.errorDetailsResponses.get(0));
        assertTrue(callbacksStub.errorDetailsArgs.get(0).suppressNotifications);
        assertTrue(callbacksStub.errorDetailsArgs.get(0).isNotificationPosted);

        assertTrue(callbacksStub.errorDetailsStatuses.get(1).isSuccess());
        assertEquals("ya29.token", callbacksStub.errorDetailsResponses.get(1).token);
        assertNotNull(callbacksStub.errorDetailsArgs.get(1));

        for (int unimplemented : new int[]{4, 5, 7}) {
            Parcel data = Parcel.obtain();
            try {
                data.writeInterfaceToken(CALLBACKS_DESCRIPTOR);
                assertFalse("Transaction offset " + unimplemented + " must not be claimed",
                        callbacksStub.transact(IBinder.FIRST_CALL_TRANSACTION + unimplemented,
                                data, null, IBinder.FLAG_ONEWAY));
            } finally {
                data.recycle();
            }
        }

        // Verify Stub.asInterface Proxy -> Stub for all 5 callback methods, including 3-arg + 6.
        callbacksStub.calls.clear();
        callbacksStub.errorDetailsStatuses.clear();
        callbacksStub.errorDetailsResponses.clear();
        callbacksStub.errorDetailsArgs.clear();

        IGoogleAuthAangCallbacks proxy = IGoogleAuthAangCallbacks.Stub.asInterface(forceProxyBinder(callbacksStub));
        proxy.onGetAccounts(Status.SUCCESS, accountsResp);
        proxy.onGetToken(Status.SUCCESS, tokenResp);
        proxy.onHasCapabilities(Status.SUCCESS, 1);
        proxy.onFetchAppRestriction(Status.SUCCESS, restriction);
        proxy.onGetTokenWithErrorDetails(signInRequired, tokenResp, new ErrorDetails(false, true));

        assertEquals(Arrays.asList(
                "onGetAccounts",
                "onGetToken",
                "onHasCapabilities",
                "onFetchAppRestriction",
                "onGetTokenWithErrorDetails"
        ), callbacksStub.calls);
        assertEquals(1, callbacksStub.lastCapabilitiesResult);
        assertEquals(CommonStatusCodes.SIGN_IN_REQUIRED, callbacksStub.errorDetailsStatuses.get(0).getStatusCode());
        assertEquals("ya29.token", callbacksStub.errorDetailsResponses.get(0).token);
        assertFalse(callbacksStub.errorDetailsArgs.get(0).suppressNotifications);
        assertTrue(callbacksStub.errorDetailsArgs.get(0).isNotificationPosted);
    }

    private static final class RecordingServiceStub extends IGoogleAuthAangService.Stub {
        final List<String> calls = new ArrayList<>();
        GetAccountsRequest lastGetAccountsRequest;
        GetTokenRequest lastGetTokenRequest;
        IStatusCallback lastStatusCallback;
        String lastClearedToken;
        HasCapabilitiesRequest lastHasCapabilitiesRequest;
        FetchAppRestrictionRequest lastFetchRestrictionRequest;

        @Override
        public void getAccounts(IGoogleAuthAangCallbacks callbacks, GetAccountsRequest request) {
            calls.add("getAccounts");
            lastGetAccountsRequest = request;
        }

        @Override
        public void getToken(IGoogleAuthAangCallbacks callbacks, GetTokenRequest request) {
            calls.add("getToken");
            lastGetTokenRequest = request;
        }

        @Override
        public void clearToken(IStatusCallback callback, String token) {
            calls.add("clearToken");
            lastStatusCallback = callback;
            lastClearedToken = token;
        }

        @Override
        public void hasCapabilities(IGoogleAuthAangCallbacks callbacks, HasCapabilitiesRequest request) {
            calls.add("hasCapabilities");
            lastHasCapabilitiesRequest = request;
        }

        @Override
        public void fetchAppRestriction(IGoogleAuthAangCallbacks callbacks, FetchAppRestrictionRequest request) {
            calls.add("fetchAppRestriction");
            lastFetchRestrictionRequest = request;
        }
    }

    private static final class RecordingCallbacksStub extends IGoogleAuthAangCallbacks.Stub {
        final List<String> calls = new ArrayList<>();
        final List<Status> errorDetailsStatuses = new ArrayList<>();
        final List<GetTokenResponse> errorDetailsResponses = new ArrayList<>();
        final List<ErrorDetails> errorDetailsArgs = new ArrayList<>();
        GetAccountsResponse lastAccountsResponse;
        GetTokenResponse lastTokenResponse;
        int lastCapabilitiesResult;
        AppRestriction lastAppRestriction;

        @Override
        public void onGetAccounts(Status status, GetAccountsResponse response) {
            calls.add("onGetAccounts");
            lastAccountsResponse = response;
        }

        @Override
        public void onGetToken(Status status, GetTokenResponse response) {
            calls.add("onGetToken");
            lastTokenResponse = response;
        }

        @Override
        public void onHasCapabilities(Status status, int result) {
            calls.add("onHasCapabilities");
            lastCapabilitiesResult = result;
        }

        @Override
        public void onFetchAppRestriction(Status status, AppRestriction restriction) {
            calls.add("onFetchAppRestriction");
            lastAppRestriction = restriction;
        }

        @Override
        public void onGetTokenWithErrorDetails(Status status, GetTokenResponse response, ErrorDetails errorDetails) {
            calls.add("onGetTokenWithErrorDetails");
            errorDetailsStatuses.add(status);
            errorDetailsResponses.add(response);
            errorDetailsArgs.add(errorDetails);
        }
    }
}
