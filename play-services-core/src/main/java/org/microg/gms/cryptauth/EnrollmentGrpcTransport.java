/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.cryptauth;

import com.squareup.wire.GrpcClient;
import cryptauthv2.ClientDirective;
import cryptauthv2.ClientMetadata;
import cryptauthv2.EnrollKeysRequest;
import cryptauthv2.EnrollKeysResponse;
import cryptauthv2.InvokeNext;
import cryptauthv2.KeyDirective;
import cryptauthv2.PolicyReference;
import cryptauthv2.SyncKeysRequest;
import cryptauthv2.SyncKeysResponse;
import google.cryptauth.enrollment.v1.GrpcEnrollmentClient;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import okio.ByteString;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Stock CryptAuth Enrollment transport: unary gRPC with protobuf messages. */
final class EnrollmentGrpcTransport implements EnrollmentProtocol.Transport {
    private final GrpcEnrollmentClient client;

    EnrollmentGrpcTransport(String baseUrl, String authToken, String apiKey,
            String packageName, String certificate, String spatulaHeader) {
        OkHttpClient http = new OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .callTimeout(60, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .addInterceptor(chain -> {
                    okhttp3.Request.Builder request = chain.request().newBuilder()
                            .header("Authorization", "Bearer " + authToken)
                            .header("te", "trailers")
                            .header("X-Goog-Api-Key", apiKey)
                            .header("X-Android-Package", packageName)
                            .header("X-Android-Cert", certificate);
                    if (spatulaHeader != null) request.header("X-Goog-Spatula", spatulaHeader);
                    return chain.proceed(request.build());
                })
                .build();
        client = new GrpcEnrollmentClient(new GrpcClient.Builder()
                .client(http)
                .baseUrl(baseUrl)
                .minMessageToCompress(Long.MAX_VALUE)
                .build());
    }

    @Override public JSONObject sync(JSONObject request) throws Exception {
        return syncResponse(client.SyncKeys().executeBlocking(syncRequest(request)));
    }

    @Override public JSONObject enroll(JSONObject request) throws Exception {
        return enrollResponse(client.EnrollKeys().executeBlocking(enrollRequest(request)));
    }

    private static SyncKeysRequest syncRequest(JSONObject json) throws Exception {
        List<SyncKeysRequest.SyncSingleKeyRequest> keys = new ArrayList<>();
        JSONArray requests = json.getJSONArray("syncSingleKeyRequests");
        for (int i = 0; i < requests.length(); i++) {
            JSONObject key = requests.getJSONObject(i);
            List<ByteString> handles = new ArrayList<>();
            JSONArray encodedHandles = key.getJSONArray("keyHandles");
            for (int j = 0; j < encodedHandles.length(); j++) {
                handles.add(bytes(encodedHandles.getString(j)));
            }
            keys.add(new SyncKeysRequest.SyncSingleKeyRequest.Builder()
                    .key_name(key.getString("keyName"))
                    .key_handles(handles)
                    .policy_reference(policyReference(key))
                    .build());
        }
        SyncKeysRequest.Builder request = new SyncKeysRequest.Builder()
                .application_name(json.getString("applicationName"))
                .client_version(json.getString("clientVersion"))
                .sync_single_key_requests(keys)
                .policy_reference(policyReference(json))
                .client_app_metadata(bytes(json.getString("clientAppMetadata")));
        if (json.has("clientMetadata")) {
            JSONObject metadata = json.getJSONObject("clientMetadata");
            ClientMetadata.Builder builder = new ClientMetadata.Builder();
            if (metadata.has("invocationReason")) {
                builder.invocation_reason(enumValue(ClientMetadata.InvocationReason.class,
                        metadata.getString("invocationReason")));
            }
            request.client_metadata(builder.build());
        }
        return request.build();
    }

    private static EnrollKeysRequest enrollRequest(JSONObject json) throws Exception {
        List<EnrollKeysRequest.EnrollSingleKeyRequest> keys = new ArrayList<>();
        JSONArray requests = json.getJSONArray("enrollSingleKeyRequests");
        for (int i = 0; i < requests.length(); i++) {
            JSONObject key = requests.getJSONObject(i);
            keys.add(new EnrollKeysRequest.EnrollSingleKeyRequest.Builder()
                    .key_name(key.getString("keyName"))
                    .new_key_handle(bytes(key.getString("newKeyHandle")))
                    .key_material(bytes(key.getString("keyMaterial")))
                    .key_proof(bytes(key.getString("keyProof")))
                    .build());
        }
        EnrollKeysRequest.Builder request = new EnrollKeysRequest.Builder()
                .random_session_id(bytes(json.getString("randomSessionId")))
                .enroll_single_key_requests(keys);
        if (json.has("clientEphemeralDh")) {
            request.client_ephemeral_dh(bytes(json.getString("clientEphemeralDh")));
        }
        return request.build();
    }

    private static JSONObject syncResponse(SyncKeysResponse response) throws Exception {
        rejectUnknown(response.unknownFields());
        JSONObject json = new JSONObject()
                .put("randomSessionId", encode(response.random_session_id))
                .put("serverStatus", response.server_status.name());
        if (response.server_ephemeral_dh.size() != 0) {
            json.put("serverEphemeralDh", encode(response.server_ephemeral_dh));
        }
        JSONArray keys = new JSONArray();
        for (SyncKeysResponse.SyncSingleKeyResponse key : response.sync_single_key_responses) {
            rejectUnknown(key.unknownFields());
            JSONObject converted = new JSONObject()
                    .put("keyCreation", key.key_creation.name())
                    .put("keyType", key.key_type.name())
                    .put("keyStorageLevel", key.key_storage_level.name())
                    .put("hardwareUserPresenceRequired", key.hardware_user_presence_required)
                    .put("userVerificationRequired", key.user_verification_required)
                    .put("userAuthenticationValidityDurationSeconds", key.user_authentication_validity_duration_seconds);
            JSONArray actions = new JSONArray();
            for (SyncKeysResponse.SyncSingleKeyResponse.KeyAction action : key.key_actions) {

                actions.put(action.name());
            }
            converted.put("keyActions", actions);
            if (key.key_directive != null) converted.put("keyDirective", keyDirective(key.key_directive));
            keys.put(converted);
        }
        json.put("syncSingleKeyResponses", keys);
        if (response.client_directive != null) {
            ClientDirective directive = response.client_directive;
            rejectUnknown(directive.unknownFields());
            JSONObject converted = new JSONObject().put("checkinDelayMillis", directive.checkin_delay_millis)
                    .put("retryAttempts", directive.retry_attempts)
                    .put("retryPeriodMillis", directive.retry_period_millis)
                    .put("createTimeMillis", directive.create_time_millis);
            if (directive.policy_reference != null) {
                rejectUnknown(directive.policy_reference.unknownFields());
                converted.put("policyReference", policyReference(directive.policy_reference));
            }
            JSONArray invokeNext = new JSONArray();
            for (InvokeNext next : directive.invoke_next) {
                rejectUnknown(next.unknownFields());
                invokeNext.put(new JSONObject().put("service", next.service.name()).put("keyName", next.key_name));
            }
            converted.put("invokeNext", invokeNext);
            json.put("clientDirective", converted);
        }
        return json;
    }

    private static JSONObject enrollResponse(EnrollKeysResponse response) throws Exception {
        rejectUnknown(response.unknownFields());
        JSONObject json = new JSONObject();
        if (!response.enroll_single_key_responses.isEmpty()) {
            JSONArray keys = new JSONArray();
            for (int i = 0; i < response.enroll_single_key_responses.size(); i++) keys.put(new JSONObject());
            json.put("enrollSingleKeyResponses", keys);
        }
        return json;
    }

    private static JSONObject keyDirective(KeyDirective directive) throws Exception {
        rejectUnknown(directive.unknownFields());
        JSONObject json = new JSONObject().put("enrollTimeMillis", Long.toString(directive.enroll_time_millis));
        if (directive.policy_reference != null) {
            rejectUnknown(directive.policy_reference.unknownFields());
            json.put("policyReference", policyReference(directive.policy_reference));
        }
        return json.put("crossproofKeyNames", new JSONArray(directive.crossproof_key_names));
    }

    private static JSONObject policyReference(PolicyReference reference) throws Exception {
        rejectUnknown(reference.unknownFields());
        return new JSONObject().put("name", reference.name).put("version", Long.toString(reference.version));
    }

    private static PolicyReference policyReference(JSONObject json) throws Exception {
        JSONObject reference = json.optJSONObject("policyReference");
        if (reference == null) return null;
        return new PolicyReference.Builder().name(reference.getString("name"))
                .version(Long.parseLong(reference.get("version").toString())).build();
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, String value) throws IOException {
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException e) {
            throw new IOException("Unknown CryptAuth enum value", e);
        }
    }

    private static void rejectUnknown(ByteString unknownFields) throws IOException {
        if (unknownFields.size() != 0) throw new IOException("Unknown CryptAuth field");
    }

    private static ByteString bytes(String encoded) throws IOException {
        return ByteString.of(EnrollmentProtocol.decode(encoded));
    }

    private static String encode(ByteString bytes) {
        return EnrollmentProtocol.encode(bytes.toByteArray());
    }
}
