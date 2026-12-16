/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.google.android.gms.ads

import android.content.Context
import android.os.Parcel
import android.util.Log
import androidx.annotation.Keep
import com.google.android.gms.ads.internal.mediation.client.IAdapterCreator
import com.google.android.gms.ads.internal.signals.ISignalGenerator
import com.google.android.gms.ads.internal.signals.ISignalGeneratorCreator
import com.google.android.gms.dynamic.IObjectWrapper
import com.google.android.gms.dynamic.ObjectWrapper
import org.microg.gms.ads.signals.SignalGeneratorImpl
import org.microg.gms.utils.warnOnTransactionIssues

private const val TAG = "AdsSignalCreator"

@Keep
class DynamiteSignalGeneratorCreatorImpl : ISignalGeneratorCreator.Stub() {
    override fun newSignalGenerator(contextWrapper: IObjectWrapper?, adapterCreator: IAdapterCreator?, clientVersion: Int): ISignalGenerator {
        val context = ObjectWrapper.unwrap(contextWrapper) as Context?
        Log.d(TAG, "create: context=${context != null} adapterCreator=${adapterCreator != null} clientVersion=$clientVersion")
        return SignalGeneratorImpl()
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
        warnOnTransactionIssues(code, reply, flags, TAG) { super.onTransact(code, data, reply, flags) }
}
