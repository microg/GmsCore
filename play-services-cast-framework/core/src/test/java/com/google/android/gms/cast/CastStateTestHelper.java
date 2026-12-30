/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast;

import android.os.IBinder;

import com.google.android.gms.cast.framework.ICastStateListener;
import com.google.android.gms.cast.framework.ISessionManagerListener;
import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.dynamic.ObjectWrapper;

import org.microg.gms.common.Constants;

import java.util.List;
import java.util.function.Consumer;

import static org.junit.Assert.assertSame;

public final class CastStateTestHelper {
    private CastStateTestHelper() {}

    public static ICastStateListener newCastStateStub(Object clientIdentity, Consumer<Integer> stateConsumer) {
        return new ICastStateListener() {
            @Override
            public IObjectWrapper getWrappedThis() {
                return ObjectWrapper.wrap(clientIdentity);
            }

            @Override
            public void onCastStateChanged(int newState) {
                stateConsumer.accept(newState);
            }

            @Override
            public int getSupportedVersion() {
                return Constants.GMS_VERSION_CODE;
            }

            @Override
            public IBinder asBinder() {
                return null;
            }
        };
    }

    public static ISessionManagerListener newSessionListenerStub(
            Object clientIdentity,
            Object expectedForeignSession,
            List<String> log) {
        return new ISessionManagerListener() {
            @Override
            public IObjectWrapper getWrappedThis() {
                return ObjectWrapper.wrap(clientIdentity);
            }

            @Override
            public void onSessionStarting(IObjectWrapper session) {
                assertSame(expectedForeignSession, ObjectWrapper.unwrap(session));
                log.add("starting");
            }

            @Override
            public void onSessionStarted(IObjectWrapper session, String sessionId) {
                assertSame(expectedForeignSession, ObjectWrapper.unwrap(session));
                log.add("started:" + sessionId);
            }

            @Override
            public void onSessionStartFailed(IObjectWrapper session, int error) {
                log.add("startFailed:" + error);
            }

            @Override
            public void onSessionEnding(IObjectWrapper session) {
                assertSame(expectedForeignSession, ObjectWrapper.unwrap(session));
                log.add("ending");
            }

            @Override
            public void onSessionEnded(IObjectWrapper session, int error) {
                assertSame(expectedForeignSession, ObjectWrapper.unwrap(session));
                log.add("ended:" + error);
            }

            @Override
            public void onSessionResuming(IObjectWrapper session, String sessionId) {
                log.add("resuming:" + sessionId);
            }

            @Override
            public void onSessionResumed(IObjectWrapper session, boolean wasSuspended) {
                log.add("resumed:" + wasSuspended);
            }

            @Override
            public void onSessionResumeFailed(IObjectWrapper session, int error) {
                log.add("resumeFailed:" + error);
            }

            @Override
            public void onSessionSuspended(IObjectWrapper session, int reason) {
                log.add("suspended:" + reason);
            }

            @Override
            public int getSupportedVersion() {
                return Constants.GMS_VERSION_CODE;
            }

            @Override
            public IBinder asBinder() {
                return null;
            }
        };
    }
}
