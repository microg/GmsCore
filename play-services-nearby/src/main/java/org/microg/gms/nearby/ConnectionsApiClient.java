/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby;

import android.content.Context;
import android.os.IBinder;

import com.google.android.gms.common.api.Api;
import com.google.android.gms.common.api.internal.ConnectionCallbacks;
import com.google.android.gms.common.api.internal.OnConnectionFailedListener;
import com.google.android.gms.nearby.connection.ConnectionsOptions;
import com.google.android.gms.nearby.connection.internal.INearbyConnectionsService;

import org.microg.gms.common.GmsClient;
import org.microg.gms.common.GmsService;

public class ConnectionsApiClient extends GmsClient<INearbyConnectionsService> {
    public static final Api<ConnectionsOptions> API = new Api<>((options, context, looper, clientSettings, callbacks, connectionFailedListener) ->
            new ConnectionsApiClient(context, callbacks, connectionFailedListener));

    public ConnectionsApiClient(Context context, ConnectionCallbacks callbacks, OnConnectionFailedListener connectionFailedListener) {
        super(context, callbacks, connectionFailedListener, GmsService.NEARBY_CONNECTIONS.ACTION);
        serviceId = GmsService.NEARBY_CONNECTIONS.SERVICE_ID;
    }

    @Override
    protected INearbyConnectionsService interfaceFromBinder(IBinder binder) {
        return INearbyConnectionsService.Stub.asInterface(binder);
    }

    public INearbyConnectionsService getService() {
        return getServiceInterface();
    }
}
