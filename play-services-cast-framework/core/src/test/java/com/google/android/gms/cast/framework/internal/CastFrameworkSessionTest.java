/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast.framework.internal;

import android.os.Bundle;
import android.os.IBinder;
import android.os.RemoteException;

import androidx.mediarouter.media.MediaRouter;

import com.google.android.gms.cast.ApplicationMetadata;
import com.google.android.gms.cast.CastMediaControlIntent;
import com.google.android.gms.cast.CastStatusCodes;
import com.google.android.gms.cast.LaunchOptions;
import com.google.android.gms.cast.framework.CastOptions;
import com.google.android.gms.cast.framework.CastState;
import com.google.android.gms.cast.framework.IAppVisibilityListener;
import com.google.android.gms.cast.framework.ICastConnectionController;
import com.google.android.gms.cast.framework.ICastStateListener;
import com.google.android.gms.cast.framework.IDiscoveryManagerListener;
import com.google.android.gms.cast.framework.ISessionManagerListener;
import com.google.android.gms.cast.framework.ISessionProvider;
import com.google.android.gms.cast.framework.ISessionProxy;
import com.google.android.gms.common.ConnectionResult;
import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.dynamic.ObjectWrapper;

import org.junit.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class CastFrameworkSessionTest {

    private static final String TEST_APP_ID = "CC1AD845";
    private static final String TEST_CATEGORY = CastMediaControlIntent.categoryForCast(TEST_APP_ID);

    private static CastOptions createCastOptions(String receiverAppId, boolean stopWhenEnding) throws Exception {
        CastOptions options = new CastOptions();
        setField(options, "receiverApplicationId", receiverAppId);
        setField(options, "stopReceiverApplicationWhenEndingSession", stopWhenEnding);
        setField(options, "launchOptions", new LaunchOptions());
        return options;
    }

    private static void setField(Object target, String fieldName, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static final class FakeMediaRouter extends IMediaRouter.Stub {
        IMediaRouterCallback registeredCallback;
        final List<Integer> addCallbackFlags = new ArrayList<Integer>();
        int removeCallbackCount;
        int clearCallbacksCount;
        int selectDefaultRouteCount;
        String selectedRouteId = "default-route";
        boolean initialRouteAvailable = false;

        @Override
        public void registerMediaRouterCallbackImpl(Bundle selector, IMediaRouterCallback callback) {
            this.registeredCallback = callback;
        }

        @Override
        public void addCallback(Bundle selector, int flags) {
            this.addCallbackFlags.add(flags);
        }

        @Override
        public void removeCallback(Bundle selector) {
            this.removeCallbackCount++;
        }

        @Override
        public boolean isRouteAvailable(Bundle selector, int flags) {
            return this.initialRouteAvailable;
        }

        @Override
        public void selectRouteById(String routeId) {
            this.selectedRouteId = routeId;
        }

        @Override
        public void selectDefaultRoute() {
            this.selectDefaultRouteCount++;
            this.selectedRouteId = "default-route";
        }

        @Override
        public boolean isDefaultRouteSelected() {
            return "default-route".equals(this.selectedRouteId);
        }

        @Override
        public Bundle getRouteInfoExtrasById(String routeId) {
            return new Bundle();
        }

        @Override
        public String getSelectedRouteId() {
            return this.selectedRouteId;
        }

        @Override
        public int getSupportedVersion() {
            return 12451000;
        }

        @Override
        public void clearCallbacks() {
            this.clearCallbacksCount++;
        }

        @Override
        public boolean isBluetoothRouteSelected() {
            return false;
        }

        @Override
        public void unselect(int reason) {
            selectDefaultRoute();
        }
    }

    private static final class FakeConnectionController extends ICastConnectionController.Stub {
        String launchedAppId;
        String joinedAppId;
        String joinedSessionId;
        String stoppedSessionId;
        int closeConnectionCalls;
        int lastCloseReason = -1;

        @Override
        public void joinApplication(String applicationId, String sessionId) {
            this.joinedAppId = applicationId;
            this.joinedSessionId = sessionId;
        }

        @Override
        public void launchApplication(String applicationId, LaunchOptions launchOptions) {
            this.launchedAppId = applicationId;
        }

        @Override
        public void stopApplication(String sessionId) {
            this.stoppedSessionId = sessionId;
        }

        @Override
        public void closeConnection(int reason) {
            this.closeConnectionCalls++;
            this.lastCloseReason = reason;
        }

        @Override
        public int getSupportedVersion() {
            return 12451000;
        }
    }

    private static final class RecordingSessionManagerListener extends ISessionManagerListener.Stub {
        final List<String> events = new ArrayList<String>();

        @Override
        public IObjectWrapper getWrappedThis() {
            return ObjectWrapper.wrap(this);
        }

        @Override
        public void onSessionStarting(IObjectWrapper session) {
            events.add("starting");
        }

        @Override
        public void onSessionStarted(IObjectWrapper session, String sessionId) {
            events.add("started:" + sessionId);
        }

        @Override
        public void onSessionStartFailed(IObjectWrapper session, int error) {
            events.add("startFailed:" + error);
        }

        @Override
        public void onSessionEnding(IObjectWrapper session) {
            events.add("ending");
        }

        @Override
        public void onSessionEnded(IObjectWrapper session, int error) {
            events.add("ended:" + error);
        }

        @Override
        public void onSessionResuming(IObjectWrapper session, String sessionId) {
            events.add("resuming:" + sessionId);
        }

        @Override
        public void onSessionResumed(IObjectWrapper session, boolean wasSuspended) {
            events.add("resumed:" + wasSuspended);
        }

        @Override
        public void onSessionResumeFailed(IObjectWrapper session, int error) {
            events.add("resumeFailed:" + error);
        }

        @Override
        public void onSessionSuspended(IObjectWrapper session, int reason) {
            events.add("suspended:" + reason);
        }

        @Override
        public int getSupportedVersion() {
            return 12451000;
        }
    }

    private static final class SessionHarness {
        final Object appSessionToken = new Object();
        final FakeConnectionController controller = new FakeConnectionController();
        SessionImpl sessionImpl;
        CastSessionImpl castSessionImpl;
        int onStartingCalls;
        int startCalls;
        int endCalls;
        boolean lastStopCasting;

        ISessionProvider createProvider(final CastDynamiteModuleImpl module, final CastOptions options) {
            return new ISessionProvider.Stub() {
                @Override
                public IObjectWrapper getSession(String sessionId) throws RemoteException {
                    ISessionProxy proxy = new ISessionProxy.Stub() {
                        @Override
                        public IObjectWrapper getWrappedSession() {
                            return ObjectWrapper.wrap(appSessionToken);
                        }

                        @Override
                        public void start(Bundle extras) {
                            startCalls++;
                        }

                        @Override
                        public void resume(Bundle extras) {
                        }

                        @Override
                        public void end(boolean stopCasting) {
                            endCalls++;
                            lastStopCasting = stopCasting;
                            castSessionImpl.disconnectFromDevice(stopCasting, 0);
                            sessionImpl.notifySessionEnded(CastStatusCodes.SUCCESS);
                        }

                        @Override
                        public long getSessionRemainingTimeMs() {
                            return 0;
                        }

                        @Override
                        public int getSupportedVersion() {
                            return 12451000;
                        }

                        @Override
                        public void onStarting(Bundle routeInfoExtra) {
                            onStartingCalls++;
                        }

                        @Override
                        public void onResuming(Bundle routeInfoExtra) {
                        }
                    };
                    sessionImpl = (SessionImpl) module.newSessionImpl(TEST_CATEGORY, sessionId, proxy);
                    castSessionImpl = (CastSessionImpl) module.newCastSessionImpl(options, sessionImpl.getWrappedObject(), controller);
                    return sessionImpl.getWrappedObject();
                }

                @Override
                public boolean isSessionRecoverable() {
                    return false;
                }

                @Override
                public String getCategory() {
                    return TEST_CATEGORY;
                }

                @Override
                public int getSupportedVersion() {
                    return 12451000;
                }
            };
        }
    }

    @Test
    public void fullCastSessionLifecycleAndStateMachineTransitions() throws Exception {
        CastDynamiteModuleImpl module = new CastDynamiteModuleImpl();
        assertEquals(CastDynamiteModuleImpl.MODULE_VERSION, module.getVersion());
        assertNull(module.newFetchBitmapTaskImplV2(null, null, null, 0, 0, false, 0L, 0, 0, 0));

        CastOptions options = createCastOptions(TEST_APP_ID, true);
        FakeMediaRouter router = new FakeMediaRouter();
        SessionHarness harness = new SessionHarness();

        Map<String, IBinder> providers = new HashMap<String, IBinder>();
        providers.put(TEST_CATEGORY, harness.createProvider(module, options).asBinder());

        CastContextImpl castContext = (CastContextImpl) module.newCastContextImpl(
                ObjectWrapper.wrap(null), options, router, providers);

        assertNotNull(router.registeredCallback);
        assertEquals(CastDynamiteModuleImpl.MODULE_VERSION, router.registeredCallback.getVersion());
        assertEquals(Collections.singletonList(MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY), router.addCallbackFlags);
        assertTrue(castContext.getMergedSelector().getControlCategories().contains(TEST_CATEGORY));

        SessionManagerImpl sessionManager = castContext.getSessionManagerImpl();
        DiscoveryManagerImpl discoveryManager = (DiscoveryManagerImpl) castContext.getDiscoveryManagerImpl();

        final List<Integer> castStates = new ArrayList<Integer>();
        sessionManager.addCastStateListener(new ICastStateListener.Stub() {
            @Override
            public IObjectWrapper getWrappedThis() {
                return ObjectWrapper.wrap(this);
            }

            @Override
            public void onCastStateChanged(int newState) {
                castStates.add(newState);
            }

            @Override
            public int getSupportedVersion() {
                return 12451000;
            }
        });

        final List<Boolean> availabilityUpdates = new ArrayList<Boolean>();
        discoveryManager.addDiscoveryManagerListener(new IDiscoveryManagerListener.Stub() {
            @Override
            public IObjectWrapper getWrappedThis() {
                return ObjectWrapper.wrap(this);
            }

            @Override
            public void onDeviceAvailabilityChanged(boolean deviceAvailable) {
                availabilityUpdates.add(deviceAvailable);
            }
        });

        RecordingSessionManagerListener sessionListener = new RecordingSessionManagerListener();
        sessionManager.addSessionManagerListener(sessionListener);

        assertEquals(CastState.NO_DEVICES_AVAILABLE, sessionManager.getCastState());
        assertEquals(Collections.singletonList(Boolean.FALSE), availabilityUpdates);

        // Route discovered -> NOT_CONNECTED and device available
        router.registeredCallback.onRouteAdded("route-living-room", new Bundle());
        assertEquals(CastState.NOT_CONNECTED, sessionManager.getCastState());
        assertEquals(Boolean.TRUE, availabilityUpdates.get(availabilityUpdates.size() - 1));

        // User selects route -> CONNECTING, proxy.onStarting + proxy.start called
        router.registeredCallback.onRouteSelectedWithId("route-living-room", "route-living-room", new Bundle());
        assertEquals(CastState.CONNECTING, sessionManager.getCastState());
        assertEquals(1, harness.onStartingCalls);
        assertEquals(1, harness.startCalls);
        assertTrue(harness.sessionImpl.isConnecting());
        assertFalse(harness.sessionImpl.isConnected());
        assertEquals("route-living-room", harness.sessionImpl.getRouteId());
        assertEquals(CastDynamiteModuleImpl.MODULE_VERSION, harness.sessionImpl.getSupportedVersion());

        // Connectionless client connects -> CastSessionImpl launches receiver app
        harness.castSessionImpl.onConnected(null);
        assertEquals(TEST_APP_ID, harness.controller.launchedAppId);

        // Receiver app launches -> CONNECTED with sessionId
        ApplicationMetadata metadata = new ApplicationMetadata();
        metadata.applicationId = TEST_APP_ID;
        metadata.name = "Default Media Receiver";
        harness.castSessionImpl.onApplicationConnectionSuccess(metadata, "Ready To Cast", "sess-42", true);

        assertEquals(CastState.CONNECTED, sessionManager.getCastState());
        assertTrue(harness.sessionImpl.isConnected());
        assertFalse(harness.sessionImpl.isConnecting());
        assertEquals("sess-42", harness.sessionImpl.getSessionId());
        assertEquals(harness.appSessionToken, ObjectWrapper.unwrap(sessionManager.getWrappedCurrentSession()));

        // Connection suspended -> suspended state
        harness.castSessionImpl.onConnectionSuspended(1);
        assertTrue(harness.sessionImpl.isSuspended());
        assertEquals(CastState.NOT_CONNECTED, sessionManager.getCastState());

        // End current session with stopCasting=true -> stops app, closes connection, notifies ended once
        sessionManager.endCurrentSession(true, true);
        assertEquals(1, harness.endCalls);
        assertTrue(harness.lastStopCasting);
        assertEquals("sess-42", harness.controller.stoppedSessionId);
        assertEquals(1, harness.controller.closeConnectionCalls);
        assertTrue(harness.sessionImpl.isDisconnected());
        assertNull(ObjectWrapper.unwrap(sessionManager.getWrappedCurrentSession()));
        assertEquals(CastState.NOT_CONNECTED, sessionManager.getCastState());
        assertEquals(1, router.selectDefaultRouteCount);

        // Route lost -> NO_DEVICES_AVAILABLE
        router.registeredCallback.onRouteRemoved("route-living-room", new Bundle());
        assertEquals(CastState.NO_DEVICES_AVAILABLE, sessionManager.getCastState());
        assertEquals(Boolean.FALSE, availabilityUpdates.get(availabilityUpdates.size() - 1));

        assertEquals(
                java.util.Arrays.asList("starting", "started:sess-42", "suspended:1", "ending", "ended:0"),
                sessionListener.events
        );
    }

    @Test
    public void connectionFailureNotifiesStartFailedAndResetsRoute() throws Exception {
        CastDynamiteModuleImpl module = new CastDynamiteModuleImpl();
        CastOptions options = createCastOptions(TEST_APP_ID, false);
        FakeMediaRouter router = new FakeMediaRouter();
        SessionHarness harness = new SessionHarness();

        Map<String, IBinder> providers = new HashMap<String, IBinder>();
        providers.put(TEST_CATEGORY, harness.createProvider(module, options).asBinder());

        CastContextImpl castContext = (CastContextImpl) module.newCastContextImpl(
                ObjectWrapper.wrap(null), options, router, providers);
        SessionManagerImpl sessionManager = castContext.getSessionManagerImpl();
        RecordingSessionManagerListener listener = new RecordingSessionManagerListener();
        sessionManager.addSessionManagerListener(listener);

        router.registeredCallback.onRouteAdded("route-1", new Bundle());
        router.registeredCallback.onRouteSelected("route-1", new Bundle());
        assertEquals(CastState.CONNECTING, sessionManager.getCastState());

        harness.castSessionImpl.onConnectionFailed(new ConnectionResult(ConnectionResult.NETWORK_ERROR));

        assertTrue(harness.sessionImpl.isDisconnected());
        assertEquals(CastState.NOT_CONNECTED, sessionManager.getCastState());
        assertEquals(1, router.selectDefaultRouteCount);
        assertEquals(java.util.Arrays.asList("starting", "startFailed:" + ConnectionResult.NETWORK_ERROR), listener.events);
    }

    @Test
    public void discoveryVisibilityAndReceiverAppIdUpdatesWorkCleanly() throws Exception {
        CastDynamiteModuleImpl module = new CastDynamiteModuleImpl();
        CastOptions options = createCastOptions(TEST_APP_ID, false);
        FakeMediaRouter router = new FakeMediaRouter();

        CastContextImpl castContext = (CastContextImpl) module.newCastContextImpl(
                ObjectWrapper.wrap(null), options, router, new HashMap<String, IBinder>());

        DiscoveryManagerImpl discoveryManager = (DiscoveryManagerImpl) castContext.getDiscoveryManagerImpl();
        discoveryManager.startDiscovery();
        assertEquals(Integer.valueOf(MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN),
                router.addCallbackFlags.get(router.addCallbackFlags.size() - 1));
        discoveryManager.stopDiscovery();
        assertEquals(Integer.valueOf(MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY),
                router.addCallbackFlags.get(router.addCallbackFlags.size() - 1));

        final List<String> visibilityEvents = new ArrayList<String>();
        castContext.addVisibilityChangeListener(new IAppVisibilityListener.Stub() {
            @Override
            public IObjectWrapper getThisObject() {
                return ObjectWrapper.wrap(this);
            }

            @Override
            public void onAppEnteredForeground() {
                visibilityEvents.add("fg");
            }

            @Override
            public void onAppEnteredBackground() {
                visibilityEvents.add("bg");
            }

            @Override
            public int getSupportedVersion() {
                return 12451000;
            }
        });

        assertTrue(castContext.isApplicationVisible());
        castContext.onActivityPaused(ObjectWrapper.wrap(null));
        assertFalse(castContext.isApplicationVisible());
        castContext.onActivityResumed(ObjectWrapper.wrap(null));
        assertTrue(castContext.isApplicationVisible());
        assertEquals(java.util.Arrays.asList("bg", "fg"), visibilityEvents);

        castContext.setReceiverApplicationId("NEWAPP01", new HashMap<String, IBinder>());
        assertEquals("NEWAPP01", castContext.getCurrentReceiverApplicationId());
        assertEquals(1, router.removeCallbackCount);
        assertTrue(castContext.getMergedSelector().getControlCategories()
                .contains(CastMediaControlIntent.categoryForCast("NEWAPP01")));

        castContext.destroy();
        assertEquals(1, router.clearCallbacksCount);
    }
}
