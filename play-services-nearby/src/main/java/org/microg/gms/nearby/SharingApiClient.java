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
import com.google.android.gms.nearby.sharing.SharingOptions;
import com.google.android.gms.nearby.sharing.internal.INearbySharingService;

import org.microg.gms.common.GmsClient;
import org.microg.gms.common.GmsService;

public class SharingApiClient extends GmsClient<INearbySharingService> {
    public static final Api<SharingOptions> API = new Api<>((options, context, looper, clientSettings, callbacks, connectionFailedListener) ->
            new SharingApiClient(context, callbacks, connectionFailedListener));

    public SharingApiClient(Context context, ConnectionCallbacks callbacks, OnConnectionFailedListener connectionFailedListener) {
        super(context, callbacks, connectionFailedListener, GmsService.NEARBY_SHARING.ACTION);
        serviceId = GmsService.NEARBY_SHARING.SERVICE_ID;
    }

    @Override
    protected INearbySharingService interfaceFromBinder(IBinder binder) {
        return INearbySharingService.Stub.asInterface(binder);
    }

    public INearbySharingService getService() {
        return getServiceInterface();
    }
}
