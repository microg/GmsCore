/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast.framework.internal;

import android.os.Bundle;
import android.os.IBinder;

import com.google.android.gms.cast.ApplicationMetadata;
import com.google.android.gms.cast.CastStateTestHelper;
import com.google.android.gms.cast.LaunchOptions;
import com.google.android.gms.cast.framework.CastOptions;
import com.google.android.gms.cast.framework.CastState;
import com.google.android.gms.cast.framework.ICastConnectionController;
import com.google.android.gms.cast.framework.ICastSession;
import com.google.android.gms.cast.framework.ICastStateListener;
import com.google.android.gms.cast.framework.ISession;
import com.google.android.gms.cast.framework.ISessionManagerListener;
import com.google.android.gms.cast.framework.ISessionProxy;
import com.google.android.gms.dynamite.descriptors.com.google.android.gms.cast.framework.dynamite.ModuleDescriptor;
import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.dynamic.ObjectWrapper;

import org.junit.Test;
import org.microg.gms.common.Constants;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class CastDynamiteSessionLifecycleTest {

    /**
     * Simulates an object living in the client app's classloader (does NOT extend GmsCore's Session.class).
     */
    private static final class ForeignClassloaderClientSession {
        final String tag;

        ForeignClassloaderClientSession(String tag) {
            this.tag = tag;
        }
    }

    @Test
    public void testModuleDescriptorAndDynamiteVersion() {
        assertEquals("com.google.android.gms.cast.framework.dynamite", ModuleDescriptor.MODULE_ID);
        assertTrue(ModuleDescriptor.MODULE_VERSION >= 233700000);
        assertEquals(Constants.GMS_VERSION_CODE, ModuleDescriptor.MODULE_VERSION);

        CastDynamiteModuleImpl dynamite = new CastDynamiteModuleImpl();
        assertEquals(Constants.GMS_VERSION_CODE, dynamite.getVersion());
    }

    @Test
    public void testCrossClassloaderSessionLifecycleAndListenerRemoval() throws Exception {
        CastDynamiteModuleImpl dynamite = new CastDynamiteModuleImpl();
        CastOptions options = new CastOptions.Builder()
                .setReceiverApplicationId("233637DE")
                .setStopReceiverApplicationWhenEndingSession(true)
                .build();

        CastContextImpl castContext = new CastContextImpl(
                ObjectWrapper.wrap(null),
                options,
                null,
                Collections.emptyMap()
        );
        SessionManagerImpl sessionManager = (SessionManagerImpl) castContext.getSessionManagerImpl();
        assertEquals(CastState.NO_DEVICES_AVAILABLE, sessionManager.getCastState());

        // Track CastState transitions and verify cross-wrapper listener removal
        List<Integer> observedStates = new ArrayList<>();
        Object clientStateListenerIdentity = new Object();

        ICastStateListener stateStubAdd = CastStateTestHelper.newCastStateStub(clientStateListenerIdentity, observedStates::add);
        sessionManager.addCastStateListener(stateStubAdd);

        sessionManager.onDeviceAvailabilityUpdated(true);
        assertEquals(CastState.NOT_CONNECTED, sessionManager.getCastState());
        assertEquals(Collections.singletonList(CastState.NOT_CONNECTED), observedStates);

        ForeignClassloaderClientSession foreignClientSession = new ForeignClassloaderClientSession("youtube-session");
        AtomicBoolean proxyStarted = new AtomicBoolean(false);
        AtomicBoolean proxyEnded = new AtomicBoolean(false);
        AtomicReference<String> launchedAppId = new AtomicReference<>();
        AtomicReference<String> stoppedSessionId = new AtomicReference<>();

        final ICastSession[] castSessionHolder = new ICastSession[1];

        ISessionProxy proxy = new ISessionProxy.Stub() {
            @Override
            public IObjectWrapper getWrappedSession() {
                return ObjectWrapper.wrap(foreignClientSession);
            }

            @Override
            public void start(Bundle extras) throws android.os.RemoteException {
                proxyStarted.set(true);
                castSessionHolder[0].onConnected(extras);
            }

            @Override
            public void resume(Bundle extras) {}

            @Override
            public void end(boolean stopCasting) throws android.os.RemoteException {
                proxyEnded.set(true);
                castSessionHolder[0].disconnectFromDevice(stopCasting, 0);
            }

            @Override
            public long getSessionRemainingTimeMs() { return 0; }

            @Override
            public int getSupportedVersion() { return Constants.GMS_VERSION_CODE; }

            @Override
            public void onStarting(Bundle routeInfoExtra) {}

            @Override
            public void onResuming(Bundle routeInfoExtra) {}

            @Override
            public void onRouteChanged(Bundle routeInfoExtra) {}
        };

        ISession session = dynamite.newSessionImpl("com.google.android.gms.cast.CATEGORY_CAST/233637DE", null, proxy);
        assertNotNull(session);

        ICastConnectionController connController = new ICastConnectionController.Stub() {
            @Override
            public void joinApplication(String applicationId, String sessionId) {}

            @Override
            public void launchApplication(String applicationId, LaunchOptions launchOptions) throws android.os.RemoteException {
                launchedAppId.set(applicationId);
                ApplicationMetadata meta = new ApplicationMetadata();
                meta.applicationId = applicationId;
                meta.name = "YouTube";
                castSessionHolder[0].onApplicationConnectionSuccess(meta, "YouTube", "sess-9001", true);
            }

            @Override
            public void stopApplication(String sessionId) {
                stoppedSessionId.set(sessionId);
            }

            @Override
            public void onDisconnected(int statusCode) {}

            @Override
            public int getSupportedVersion() { return Constants.GMS_VERSION_CODE; }
        };

        ICastSession castSession = dynamite.newCastSessionImpl(options, session.getWrappedObject(), connController);
        castSessionHolder[0] = castSession;

        List<String> lifecycleEvents = new ArrayList<>();
        Object clientSessionListenerIdentity = new Object();
        ISessionManagerListener smListener = CastStateTestHelper.newSessionListenerStub(
                clientSessionListenerIdentity, foreignClientSession, lifecycleEvents);
        sessionManager.addSessionManagerListener(smListener);

        // Start session
        SessionImpl sessionImpl = (SessionImpl) ObjectWrapper.unwrap(session.getWrappedObject());
        sessionImpl.start(castContext, null, "route-roku-1", new Bundle());

        assertTrue(proxyStarted.get());
        assertEquals("233637DE", launchedAppId.get());
        assertTrue(session.isConnected());
        assertEquals("sess-9001", session.getSessionId());
        assertEquals(CastState.CONNECTED, sessionManager.getCastState());

        // Current wrapped session must unwrap back to exact ForeignClassloaderClientSession without ClassCastException
        Object unwrappedCurrent = ObjectWrapper.unwrap(sessionManager.getWrappedCurrentSession());
        assertSame(foreignClientSession, unwrappedCurrent);

        // End session with stopCasting=true
        sessionManager.endCurrentSession(true, true);
        assertTrue(proxyEnded.get());
        assertEquals("sess-9001", stoppedSessionId.get());
        assertFalse(session.isConnected());
        assertTrue(session.isDisconnected());
        assertNull(ObjectWrapper.unwrap(sessionManager.getWrappedCurrentSession()));
        assertEquals(CastState.NOT_CONNECTED, sessionManager.getCastState());

        assertEquals(
                java.util.Arrays.asList("starting", "started:sess-9001", "ending", "ended:0"),
                lifecycleEvents
        );

        // Verify removing listener using a brand-new stub wrapping the same client listener identity works
        ICastStateListener stateStubRemove = CastStateTestHelper.newCastStateStub(clientStateListenerIdentity, observedStates::add);
        sessionManager.removeCastStateListener(stateStubRemove);
        int countBefore = observedStates.size();
        sessionManager.onDeviceAvailabilityUpdated(false);
        assertEquals(countBefore, observedStates.size());
    }
}
