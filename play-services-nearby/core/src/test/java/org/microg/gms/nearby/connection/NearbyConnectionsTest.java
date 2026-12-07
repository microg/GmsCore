/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.connection;

import junit.framework.TestCase;

import com.google.android.gms.nearby.connection.AdvertisingOptions;
import com.google.android.gms.nearby.connection.ConnectionInfo;
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo;
import com.google.android.gms.nearby.connection.DiscoveryOptions;
import com.google.android.gms.nearby.connection.Payload;
import com.google.android.gms.nearby.connection.Strategy;
import com.google.android.gms.tasks.Task;

import org.junit.Assert;
import org.microg.gms.nearby.ConnectionsClientImpl;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class NearbyConnectionsTest extends TestCase {

    public void testStrategies() {
        Assert.assertNotNull(Strategy.P2P_CLUSTER);
        Assert.assertNotNull(Strategy.P2P_STAR);
        Assert.assertNotNull(Strategy.P2P_POINT_TO_POINT);
        Assert.assertNotSame(Strategy.P2P_CLUSTER, Strategy.P2P_STAR);
        Assert.assertNotSame(Strategy.P2P_STAR, Strategy.P2P_POINT_TO_POINT);
        Assert.assertNotSame(Strategy.P2P_CLUSTER, Strategy.P2P_POINT_TO_POINT);
        Assert.assertEquals(Strategy.P2P_STAR, Strategy.P2P_STAR);
        Assert.assertEquals("P2P_STAR", Strategy.P2P_STAR.toString());
        Assert.assertEquals(Strategy.P2P_STAR.hashCode(), Strategy.P2P_STAR.hashCode());
    }

    public void testOptions() {
        AdvertisingOptions adv = new AdvertisingOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build();
        Assert.assertSame(Strategy.P2P_CLUSTER, adv.getStrategy());
        DiscoveryOptions disc = new DiscoveryOptions.Builder().setStrategy(Strategy.P2P_POINT_TO_POINT).build();
        Assert.assertSame(Strategy.P2P_POINT_TO_POINT, disc.getStrategy());
        Assert.assertSame(Strategy.P2P_STAR, new AdvertisingOptions.Builder().build().getStrategy());
        Assert.assertSame(Strategy.P2P_STAR, new DiscoveryOptions.Builder().build().getStrategy());
        Assert.assertSame(Strategy.P2P_STAR, new AdvertisingOptions.Builder().setStrategy(null).build().getStrategy());
        Assert.assertSame(Strategy.P2P_STAR, new DiscoveryOptions.Builder().setStrategy(null).build().getStrategy());
    }

    public void testEndpointInfoGetters() {
        DiscoveredEndpointInfo info = new DiscoveredEndpointInfo("id1", "Pixel", "svc");
        Assert.assertEquals("id1", info.getEndpointId());
        Assert.assertEquals("Pixel", info.getEndpointName());
        Assert.assertEquals("svc", info.getServiceId());
        ConnectionInfo ci = new ConnectionInfo("Pixel", true);
        Assert.assertEquals("Pixel", ci.getEndpointName());
        Assert.assertTrue(ci.isIncomingConnection());
    }

    public void testPayloadBytes() {
        Payload p = Payload.fromBytes("hi".getBytes());
        Assert.assertEquals(Payload.Type.BYTES, p.getType());
        Assert.assertArrayEquals("hi".getBytes(), p.asBytes());
        Assert.assertEquals(0, Payload.fromBytes(null).asBytes().length);
        Assert.assertEquals(0, Payload.fromBytes(new byte[0]).asBytes().length);
    }

    public void testServiceUuidStable() {
        UUID a = ConnectionUtils.serviceUuid("test-service");
        UUID b = ConnectionUtils.serviceUuid("test-service");
        Assert.assertEquals(a, b);
        Assert.assertNotEquals(a, ConnectionUtils.serviceUuid("other-service"));
        Assert.assertNotNull(ConnectionUtils.serviceUuid(null));
    }

    public void testFrameRoundTrip() throws Exception {
        byte[] payload = "hello nearby".getBytes("UTF-8");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ShareFrame.writeFrame(out, payload);
        byte[] back = ShareFrame.readFrame(new ByteArrayInputStream(out.toByteArray()));
        Assert.assertArrayEquals(payload, back);
    }

    public void testFrameEmpty() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ShareFrame.writeFrame(out, new byte[0]);
        byte[] back = ShareFrame.readFrame(new ByteArrayInputStream(out.toByteArray()));
        Assert.assertEquals(0, back.length);
    }

    public void testFrameNullWritesEmpty() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ShareFrame.writeFrame(out, null);
        Assert.assertArrayEquals(new byte[]{0, 0, 0, 0}, out.toByteArray());
    }

    public void testFrameTooLarge() throws Exception {
        try {
            ShareFrame.writeFrame(new ByteArrayOutputStream(), new byte[ShareFrame.MAX_FRAME_BYTES + 1]);
            Assert.fail("expected IOException");
        } catch (IOException expected) {
        }
    }

    public void testFrameExactMax() throws Exception {
        byte[] payload = new byte[ShareFrame.MAX_FRAME_BYTES];
        Arrays.fill(payload, (byte) 7);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ShareFrame.writeFrame(out, payload);
        byte[] back = ShareFrame.readFrame(new ByteArrayInputStream(out.toByteArray()));
        Assert.assertEquals(payload.length, back.length);
    }

    public void testFrameBadLength() throws Exception {
        try {
            ShareFrame.readFrame(new ByteArrayInputStream(new byte[]{(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF}));
            Assert.fail("expected IOException");
        } catch (IOException expected) {
        }
        try {
            ShareFrame.readFrame(new ByteArrayInputStream(new byte[]{0x00, 0x60, 0x00, 0x00}));
            Assert.fail("expected IOException");
        } catch (IOException expected) {
        }
    }

    public void testFrameTruncated() throws Exception {
        byte[] header = new byte[]{0, 0, 0, 12, 1, 2};
        try {
            ShareFrame.readFrame(new ByteArrayInputStream(header));
            Assert.fail("expected EOFException");
        } catch (EOFException expected) {
        }
    }

    public void testFrameEmptyStream() throws Exception {
        try {
            ShareFrame.readFrame(new ByteArrayInputStream(new byte[0]));
            Assert.fail("expected EOFException");
        } catch (EOFException expected) {
        }
        try {
            ShareFrame.readFrame(new ByteArrayInputStream(new byte[]{0, 0}));
            Assert.fail("expected EOFException");
        } catch (EOFException expected) {
        }
    }

    public void testMdnsName() {
        String name = ConnectionUtils.mdnsServiceName("Pixel 8", "svc");
        Assert.assertTrue(name.endsWith(ConnectionUtils.MDNS_SERVICE_TYPE));
        Assert.assertNotEquals(ConnectionUtils.mdnsServiceName("Pixel 8", "svc-a"), ConnectionUtils.mdnsServiceName("Pixel 8", "svc-b"));
    }

    public void testMdnsBranches() {
        Assert.assertTrue(ConnectionUtils.mdnsServiceName(null, "svc").startsWith("microg-"));
        Assert.assertTrue(ConnectionUtils.mdnsServiceName("   ", "svc").startsWith("microg-"));
        String dotted = ConnectionUtils.mdnsServiceName("a.b/c d!", "svc");
        Assert.assertFalse(dotted.contains(" "));
        Assert.assertFalse(dotted.contains("/"));
        String longName = ConnectionUtils.mdnsServiceName("12345678901234567890123456789", "svc");
        String label = longName.substring(0, longName.indexOf('.'));
        Assert.assertTrue(label.length() <= 24 + 1 + 8);
        Assert.assertNotNull(ConnectionUtils.mdnsServiceName("Pixel", null));
    }

    public void testNameBytes() {
        Assert.assertArrayEquals("microg".getBytes(), ConnectionUtils.nameBytes(null));
        Assert.assertArrayEquals("microg".getBytes(), ConnectionUtils.nameBytes("   "));
        Assert.assertEquals(10, ConnectionUtils.nameBytes("12345678901234567890").length);
        Assert.assertEquals("Pixel 8", new String(ConnectionUtils.nameBytes("Pixel 8")));
    }

    public void testMatchEndpoint() {
        UUID expected = ConnectionUtils.serviceUuid("svc");
        List<UUID> advertised = new ArrayList<>();
        advertised.add(expected);
        DiscoveredEndpointInfo info = ConnectionUtils.matchEndpoint(expected, advertised, "peer".getBytes(), "AA:BB", "SysName", "svc");
        Assert.assertNotNull(info);
        Assert.assertEquals("AA:BB", info.getEndpointId());
        Assert.assertEquals("peer", info.getEndpointName());
        Assert.assertNull(ConnectionUtils.matchEndpoint(expected, new ArrayList<UUID>(), "peer".getBytes(), "AA:BB", "SysName", "svc"));
        Assert.assertNull(ConnectionUtils.matchEndpoint(expected, null, "peer".getBytes(), "AA:BB", "SysName", "svc"));
        Assert.assertNull(ConnectionUtils.matchEndpoint(expected, advertised, "peer".getBytes(), null, "SysName", "svc"));
        DiscoveredEndpointInfo fallback = ConnectionUtils.matchEndpoint(expected, advertised, null, "AA:BB", null, "svc");
        Assert.assertEquals("AA:BB", fallback.getEndpointName());
    }

    public void testShouldDeliver() {
        Map<String, Long> seen = new HashMap<>();
        Assert.assertTrue(ConnectionUtils.shouldDeliver(seen, "a", 100000));
        Assert.assertFalse(ConnectionUtils.shouldDeliver(seen, "a", 100001));
        Assert.assertTrue(ConnectionUtils.shouldDeliver(seen, "a", 100000 + 3001));
        Assert.assertTrue(ConnectionUtils.shouldDeliver(seen, "b", 100001));
    }

    public void testValidationFailsFast() {
        ConnectionsClientImpl client = new ConnectionsClientImpl(null);
        Task<Void> t1 = client.startAdvertising("n", null, null, null);
        Assert.assertFalse(t1.isSuccessful());
        Task<Void> t2 = client.startAdvertising("n", "", null, null);
        Assert.assertFalse(t2.isSuccessful());
        Task<Void> t3 = client.startDiscovery(null, null, null);
        Assert.assertFalse(t3.isSuccessful());
        Task<Void> t4 = client.startDiscovery("svc", null, null);
        Assert.assertFalse(t4.isSuccessful());
        Task<Void> t5 = client.startAdvertising("n", "svc", null, null);
        Assert.assertFalse(t5.isSuccessful());
        Task<Void> t6 = client.startDiscovery("svc", new com.google.android.gms.nearby.connection.EndpointDiscoveryCallback() {
        }, null);
        Assert.assertFalse(t6.isSuccessful());
    }

    public void testStopsAreIdempotent() {
        ConnectionsClientImpl client = new ConnectionsClientImpl(null);
        Assert.assertTrue(client.stopAdvertising().isSuccessful());
        Assert.assertTrue(client.stopDiscovery().isSuccessful());
        client.stopAllEndpoints();
    }

    public void testConnectionStubsFailFast() {
        ConnectionsClientImpl client = new ConnectionsClientImpl(null);
        Assert.assertFalse(client.requestConnection("n", "id", null).isSuccessful());
        Assert.assertFalse(client.acceptConnection("id", null).isSuccessful());
        Assert.assertFalse(client.rejectConnection("id").isSuccessful());
        Assert.assertFalse(client.sendPayload("id", Payload.fromBytes(new byte[]{1})).isSuccessful());
        client.disconnectFromEndpoint("id");
    }
}
