/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby;

import android.content.Context;
import android.os.IBinder;

import com.google.android.gms.common.api.internal.ConnectionCallbacks;
import com.google.android.gms.common.api.internal.OnConnectionFailedListener;
import com.google.android.gms.nearby.sharing.internal.INearbySharingService;

import org.microg.gms.common.GmsClient;
import org.microg.gms.common.GmsService;

public class SharingApiClient extends GmsClient<INearbySharingService> {
    public SharingApiClient(
            Context context,
            ConnectionCallbacks callbacks,
            OnConnectionFailedListener connectionFailedListener
    ) {
        super(context, callbacks, connectionFailedListener, GmsService.NEARBY.ACTION);
        serviceId = GmsService.NEARBY.SERVICE_ID;
        requireMicrog = true;
    }

    @Override
    protected INearbySharingService interfaceFromBinder(IBinder binder) {
        return INearbySharingService.Stub.asInterface(binder);
    }

    public INearbySharingService service() {
        return getServiceInterface();
    }
}
