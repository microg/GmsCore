/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.cryptauth;

import cryptauthv2.EnrollKeysRequest;
import cryptauthv2.EnrollKeysResponse;
import cryptauthv2.SyncKeysRequest;
import cryptauthv2.SyncKeysResponse;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.Buffer;
import okio.ByteString;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import static org.junit.Assert.*;

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 28, manifest = org.robolectric.annotation.Config.NONE)
public class EnrollmentGrpcTransportTest {
    @Test public void syncUsesCapturedGrpcMethodAndProtobufBody() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            SyncKeysResponse response = new SyncKeysResponse.Builder()
                    .random_session_id(ByteString.of((byte) 1, (byte) 2, (byte) 3))
                    .sync_single_key_responses(java.util.Collections.singletonList(
                            new SyncKeysResponse.SyncSingleKeyResponse.Builder()
                                    .key_creation(SyncKeysResponse.SyncSingleKeyResponse.KeyCreation.ACTIVE)
                                    .key_type(cryptauthv2.KeyType.P256)
                                    .key_directive(new cryptauthv2.KeyDirective.Builder()
                                            .policy_reference(new cryptauthv2.PolicyReference.Builder().name("key-policy").version(9).build())
                                            .crossproof_key_names(java.util.Collections.singletonList("PublicKey"))
                                            .enroll_time_millis(123)
                                            .build())
                                    .build()))
                    .client_directive(new cryptauthv2.ClientDirective.Builder()
                            .policy_reference(new cryptauthv2.PolicyReference.Builder().name("client-policy").version(11).build())
                            .checkin_delay_millis(60000)
                            .build())
                    .build();
            server.enqueue(grpcResponse(response.encodeByteString()));
            server.start();
            EnrollmentGrpcTransport transport = new EnrollmentGrpcTransport(server.url("/").toString(),
                    "test-oauth-token", "test-api-key", "test-package", "test-certificate", "test-spatula");
            JSONObject request = new JSONObject()
                    .put("applicationName", "com.google.android.gms")
                    .put("clientVersion", "1.0.0")
                    .put("clientMetadata", new JSONObject().put("invocationReason", "NEW_ACCOUNT"))
                    .put("clientAppMetadata", encode(new byte[]{9, 8}))
                    .put("syncSingleKeyRequests", new JSONArray().put(new JSONObject()
                            .put("keyName", "PublicKey")
                            .put("keyHandles", new JSONArray().put(encode(new byte[]{4, 5})))
                            .put("policyReference", new JSONObject().put("name", "test-policy").put("version", "7"))));

            JSONObject decoded = transport.sync(request);

            RecordedRequest recorded = server.takeRequest();
            assertEquals("/google.cryptauth.enrollment.v1.Enrollment/SyncKeys", recorded.getPath());
            assertEquals("Bearer test-oauth-token", recorded.getHeader("Authorization"));
            assertEquals("test-api-key", recorded.getHeader("X-Goog-Api-Key"));
            assertEquals("test-package", recorded.getHeader("X-Android-Package"));
            assertEquals("test-certificate", recorded.getHeader("X-Android-Cert"));
            assertEquals("test-spatula", recorded.getHeader("X-Goog-Spatula"));
            SyncKeysRequest wire = SyncKeysRequest.ADAPTER.decode(grpcBody(recorded));
            assertEquals("com.google.android.gms", wire.application_name);
            assertEquals(cryptauthv2.ClientMetadata.InvocationReason.NEW_ACCOUNT, wire.client_metadata.invocation_reason);
            assertArrayEquals(new byte[]{9, 8}, wire.client_app_metadata.toByteArray());
            assertEquals("PublicKey", wire.sync_single_key_requests.get(0).key_name);
            assertEquals(7, wire.sync_single_key_requests.get(0).policy_reference.version);
            assertArrayEquals(new byte[]{4, 5}, wire.sync_single_key_requests.get(0).key_handles.get(0).toByteArray());
            assertEquals("AQID", decoded.getString("randomSessionId"));
            assertEquals("ACTIVE", decoded.getJSONArray("syncSingleKeyResponses").getJSONObject(0).getString("keyCreation"));
            assertEquals("P256", decoded.getJSONArray("syncSingleKeyResponses").getJSONObject(0).getString("keyType"));
            JSONObject keyDirective = decoded.getJSONArray("syncSingleKeyResponses").getJSONObject(0).getJSONObject("keyDirective");
            assertEquals("key-policy", keyDirective.getJSONObject("policyReference").getString("name"));
            assertEquals("9", keyDirective.getJSONObject("policyReference").getString("version"));
            assertEquals("123", keyDirective.getString("enrollTimeMillis"));
            assertEquals("PublicKey", keyDirective.getJSONArray("crossproofKeyNames").getString(0));
            assertEquals("client-policy", decoded.getJSONObject("clientDirective").getJSONObject("policyReference").getString("name"));
            assertEquals(60000, decoded.getJSONObject("clientDirective").getLong("checkinDelayMillis"));
        }
    }

    @Test public void enrollUsesCapturedGrpcMethodAndAcceptsEmptyResponse() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(grpcResponse(new EnrollKeysResponse.Builder().build().encodeByteString()));
            server.start();
            EnrollmentGrpcTransport transport = new EnrollmentGrpcTransport(server.url("/").toString(),
                    "token", "key", "package", "certificate", null);
            JSONObject request = new JSONObject()
                    .put("randomSessionId", "AQID")
                    .put("clientEphemeralDh", encode(new byte[]{4, 5, 6}))
                    .put("enrollSingleKeyRequests", new JSONArray().put(new JSONObject()
                            .put("keyName", "fido:android_software_key")
                            .put("newKeyHandle", encode(new byte[]{7}))
                            .put("keyMaterial", encode(new byte[]{8}))
                            .put("keyProof", encode(new byte[]{9}))));

            JSONObject decoded = transport.enroll(request);

            RecordedRequest recorded = server.takeRequest();
            assertEquals("/google.cryptauth.enrollment.v1.Enrollment/EnrollKeys", recorded.getPath());
            EnrollKeysRequest wire = EnrollKeysRequest.ADAPTER.decode(grpcBody(recorded));
            assertArrayEquals(new byte[]{1, 2, 3}, wire.random_session_id.toByteArray());
            assertArrayEquals(new byte[]{4, 5, 6}, wire.client_ephemeral_dh.toByteArray());
            assertEquals("fido:android_software_key", wire.enroll_single_key_requests.get(0).key_name);
            assertArrayEquals(new byte[]{7}, wire.enroll_single_key_requests.get(0).new_key_handle.toByteArray());
            assertArrayEquals(new byte[]{8}, wire.enroll_single_key_requests.get(0).key_material.toByteArray());
            assertArrayEquals(new byte[]{9}, wire.enroll_single_key_requests.get(0).key_proof.toByteArray());
            assertEquals(0, decoded.length());
        }
    }

    @Test public void rejectsUnknownResponseEnum() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            Buffer raw = new Buffer();
            SyncKeysResponse.ADAPTER.encode(raw, new SyncKeysResponse.Builder()
                    .random_session_id(ByteString.of((byte) 1)).build());
            raw.writeByte(0x30).writeByte(0x63);
            server.enqueue(grpcResponse(raw.readByteString()));
            server.start();
            EnrollmentGrpcTransport transport = new EnrollmentGrpcTransport(server.url("/").toString(),
                    "test-oauth-token", "test-api-key", "test-package", "test-certificate", null);
            try {
                transport.sync(new JSONObject().put("applicationName", "com.google.android.gms")
                        .put("clientVersion", "1.0.0").put("clientAppMetadata", "")
                        .put("syncSingleKeyRequests", new JSONArray())
                        .put("clientMetadata", new JSONObject().put("invocationReason", "NEW_ACCOUNT")));
                fail("unknown enum accepted");
            } catch (Exception expected) {
                assertTrue(expected.getMessage().contains("Unknown CryptAuth field"));
            }
        }
    }

    private static MockResponse grpcResponse(ByteString message) {
        Buffer body = new Buffer().writeByte(0).writeInt(message.size()).write(message);
        return new MockResponse().setHeader("Content-Type", "application/grpc")
                .setHeader("grpc-status", "0").setBody(body);
    }

    private static ByteString grpcBody(RecordedRequest request) throws Exception {
        Buffer body = request.getBody().clone();
        assertEquals(0, body.readByte());
        int length = body.readInt();
        ByteString message = body.readByteString(length);
        assertEquals(0, body.size());
        return message;
    }

    private static String encode(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }
}
