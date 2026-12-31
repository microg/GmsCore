/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.fido.core.transport.credentialmanager

import android.os.Build
import androidx.fragment.app.FragmentActivity
import org.microg.gms.fido.core.transport.Transport
import org.microg.gms.fido.core.transport.TransportHandler
import org.microg.gms.fido.core.transport.TransportHandlerCallback

internal object CredentialManagerTransportSupport {
    // Credential Manager transport is only offered for incoming hybrid QR requests on Android 14+.
    fun transportHandlers(
        activity: FragmentActivity,
        isHybridRequest: Boolean,
        callback: TransportHandlerCallback?
    ): Set<TransportHandler> =
        if (isHybridRequest && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            setOf(CredentialManagerTransportHandler(activity, callback))
        } else {
            emptySet()
        }

    fun implementedTransports(): Set<Transport> = mutableSetOf(
        Transport.USB,
        Transport.SCREEN_LOCK,
        Transport.NFC,
        Transport.HYBRID
    ).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) add(Transport.CREDENTIAL_MANAGER)
    }

    // Credential Manager passkeys belong to the user's provider; don't store them in microG's DB.
    fun shouldPersistKnownRegistration(transport: Transport): Boolean =
        transport != Transport.HYBRID && transport != Transport.CREDENTIAL_MANAGER
}
