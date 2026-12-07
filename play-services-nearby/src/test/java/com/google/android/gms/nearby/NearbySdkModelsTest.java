/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby;

import android.net.Uri;

import com.google.android.gms.nearby.connection.AdvertisingOptions;
import com.google.android.gms.nearby.connection.ConnectionInfo;
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes;
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo;
import com.google.android.gms.nearby.connection.DiscoveryOptions;
import com.google.android.gms.nearby.connection.Payload;
import com.google.android.gms.nearby.connection.PayloadTransferUpdate;
import com.google.android.gms.nearby.connection.Strategy;
import com.google.android.gms.nearby.sharing.DeviceType;
import com.google.android.gms.nearby.sharing.FileAttachment;
import com.google.android.gms.nearby.sharing.ShareTarget;
import com.google.android.gms.nearby.sharing.SharingStatusCodes;
import com.google.android.gms.nearby.sharing.TextAttachment;
import com.google.android.gms.nearby.sharing.TransferMetadata;
import com.google.android.gms.nearby.sharing.Visibility;
import com.google.android.gms.nearby.sharing.WifiCredentialsAttachment;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.*;

public class NearbySdkModelsTest {

    @Test
    public void sharingModelsBuildAndExposeFields() {
        ShareTarget target = new ShareTarget.Builder(42L)
                .setDeviceName("Pixel 9")
                .setDeviceType(DeviceType.PHONE)
                .setIsIncoming(false)
                .setIsKnown(true)
                .setVendorId(1)
                .build();

        assertEquals(42L, target.getId());
        assertEquals("Pixel 9", target.getDeviceName());
        assertEquals(DeviceType.PHONE, target.getDeviceType());
        assertTrue(target.isKnown());

        FileAttachment file = new FileAttachment.Builder(Uri.EMPTY)
                .setFileName("photo.png")
                .setMimeType("image/png")
                .setSize(4096L)
                .setType(FileAttachment.Type.IMAGE)
                .build();
        assertEquals("photo.png", file.getFileName());
        assertEquals("image/png", file.getMimeType());
        assertEquals(4096L, file.getSize());

        TextAttachment text = new TextAttachment.Builder("https://microg.org")
                .setType(TextAttachment.Type.URL)
                .setTextTitle("microG")
                .build();
        assertEquals("https://microg.org", text.getTextBody());
        assertEquals(TextAttachment.Type.URL, text.getType());

        WifiCredentialsAttachment wifi = new WifiCredentialsAttachment.Builder("Cafe", WifiCredentialsAttachment.SecurityType.WPA_PSK)
                .setPassword("secret")
                .setIsHidden(true)
                .build();
        assertEquals("Cafe", wifi.getSsid());
        assertEquals("secret", wifi.getPassword());
        assertTrue(wifi.isHidden());

        TransferMetadata doneMeta = new TransferMetadata.Builder(TransferMetadata.Status.COMPLETE)
                .setProgress(100f)
                .setToken("4821")
                .build();
        assertTrue(doneMeta.isFinalStatus());
        assertEquals("4821", doneMeta.getToken());
        assertFalse(TransferMetadata.isFinalStatus(TransferMetadata.Status.IN_PROGRESS));

        assertEquals("STATUS_NETWORK_ERROR", SharingStatusCodes.getStatusCodeString(SharingStatusCodes.STATUS_NETWORK_ERROR));
        assertNotEquals(Visibility.VISIBILITY_EVERYONE, Visibility.VISIBILITY_NO_ONE);
    }

    @Test
    public void connectionsModelsAndPayloadBytesWork() {
        byte[] data = "nearby-payload".getBytes(StandardCharsets.UTF_8);
        Payload payload = Payload.fromBytes(data);
        assertEquals(Payload.Type.BYTES, payload.getType());
        assertArrayEquals(data, payload.asBytes());
        assertNotEquals(0L, payload.getId());

        AdvertisingOptions adv = new AdvertisingOptions.Builder(Strategy.P2P_STAR)
                .setAutoUpgradeBandwidth(true)
                .setLowPower(false)
                .build();
        assertEquals(Strategy.P2P_STAR, adv.getStrategy());
        assertTrue(adv.getAutoUpgradeBandwidth());

        DiscoveryOptions disc = new DiscoveryOptions.Builder(Strategy.P2P_POINT_TO_POINT).build();
        assertEquals(Strategy.P2P_POINT_TO_POINT, disc.getStrategy());

        DiscoveredEndpointInfo endpointInfo = new DiscoveredEndpointInfo("com.example.app", "Peer A");
        assertEquals("Peer A", endpointInfo.getEndpointName());

        ConnectionInfo connInfo = new ConnectionInfo("Peer A", "1234", true);
        assertEquals("1234", connInfo.getAuthenticationDigits());
        assertTrue(connInfo.isIncomingConnection());

        PayloadTransferUpdate update = new PayloadTransferUpdate.Builder()
                .setPayloadId(payload.getId())
                .setStatus(PayloadTransferUpdate.Status.SUCCESS)
                .setTotalBytes(data.length)
                .setBytesTransferred(data.length)
                .build();
        assertEquals(PayloadTransferUpdate.Status.SUCCESS, update.getStatus());
        assertEquals("STATUS_CONNECTION_REJECTED", ConnectionsStatusCodes.getStatusCodeString(ConnectionsStatusCodes.STATUS_CONNECTION_REJECTED));
    }
}
