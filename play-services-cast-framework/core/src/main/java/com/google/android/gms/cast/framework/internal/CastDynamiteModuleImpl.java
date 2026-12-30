/*
 * Copyright (C) 2013-2017 microG Project Team
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.android.gms.cast.framework.internal;

import android.os.RemoteException;

import androidx.annotation.Keep;

import com.google.android.gms.cast.framework.CastOptions;
import com.google.android.gms.cast.framework.ICastConnectionController;
import com.google.android.gms.cast.framework.ICastContext;
import com.google.android.gms.cast.framework.ICastSession;
import com.google.android.gms.cast.framework.IReconnectionService;
import com.google.android.gms.cast.framework.ISession;
import com.google.android.gms.cast.framework.ISessionProxy;
import com.google.android.gms.cast.framework.media.CastMediaOptions;
import com.google.android.gms.cast.framework.media.IMediaNotificationService;
import com.google.android.gms.cast.framework.media.internal.IFetchBitmapTask;
import com.google.android.gms.cast.framework.media.internal.IFetchBitmapTaskProgressPublisher;
import com.google.android.gms.dynamic.IObjectWrapper;

import org.microg.gms.common.Constants;

import java.util.Map;

@Keep
public class CastDynamiteModuleImpl extends ICastDynamiteModule.Stub {

    @Override
    @SuppressWarnings("unchecked")
    public ICastContext newCastContextImpl(
            IObjectWrapper context,
            CastOptions options,
            IMediaRouter router,
            Map sessionProviders) throws RemoteException {
        return new CastContextImpl(context, options, router, sessionProviders);
    }

    @Override
    public ISession newSessionImpl(String category, String sessionId, ISessionProxy proxy) {
        return new SessionImpl(category, sessionId, proxy);
    }

    @Override
    public ICastSession newCastSessionImpl(
            CastOptions options,
            IObjectWrapper session,
            ICastConnectionController controller) {
        return new CastSessionImpl(options, session, controller);
    }

    @Override
    public IMediaNotificationService newMediaNotificationServiceImpl(
            IObjectWrapper service,
            IObjectWrapper castContext,
            IObjectWrapper resources,
            CastMediaOptions options) {
        return new MediaNotificationServiceImpl(service, castContext, resources, options);
    }

    @Override
    public IReconnectionService newReconnectionServiceImpl(
            IObjectWrapper service,
            IObjectWrapper sessionManager,
            IObjectWrapper discoveryManager) {
        return new ReconnectionServiceImpl(service, sessionManager, discoveryManager);
    }

    @Override
    public IFetchBitmapTask newFetchBitmapTaskImpl(
            IObjectWrapper asyncTask,
            IFetchBitmapTaskProgressPublisher progressPublisher,
            int width,
            int height,
            boolean filter,
            long maxBytes,
            int i3,
            int i4,
            int i5) {
        return new FetchBitmapTaskImpl(null, asyncTask, progressPublisher, width, height, filter, maxBytes);
    }

    @Override
    public IFetchBitmapTask newFetchBitmapTaskImplV2(
            IObjectWrapper context,
            IObjectWrapper asyncTask,
            IFetchBitmapTaskProgressPublisher progressPublisher,
            int width,
            int height,
            boolean filter,
            long maxBytes,
            int i3,
            int i4,
            int i5) {
        return new FetchBitmapTaskImpl(context, asyncTask, progressPublisher, width, height, filter, maxBytes);
    }

    @Override
    public int getVersion() {
        return Constants.GMS_VERSION_CODE;
    }
}
