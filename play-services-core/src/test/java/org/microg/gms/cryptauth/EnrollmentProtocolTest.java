/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.cryptauth;

import org.json.*;
import org.junit.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import com.squareup.wire.GrpcException;
import com.squareup.wire.GrpcStatus;
import static org.junit.Assert.*;

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 28, manifest = org.robolectric.annotation.Config.NONE)
public class EnrollmentProtocolTest {
    private EnrollmentStore store;
    @Before public void setUp() { store = EnrollmentTestEnvironment.createStore(); }
    @After public void tearDown() throws IOException { store.close(); }

    private JSONObject directive(String type) throws Exception {
        return new JSONObject().put("keyCreation", "ACTIVE").put("keyType", type)
                .put("keyStorageLevel", "SOFTWARE").put("keyDirective", new JSONObject()
                        .put("policyReference", new JSONObject().put("name", "test").put("version", "1"))
                        .put("enrollTimeMillis", "123"));
    }
    private JSONObject sync(JSONArray directives) throws Exception {
        return new JSONObject().put("randomSessionId", "AQID").put("syncSingleKeyResponses", directives)
                .put("clientDirective", new JSONObject().put("policyReference", new JSONObject().put("name", "test").put("version", "1")));
    }
    @Test public void enrollsRealKeysAndReusesHandlesOnNextSync() throws Exception {
        List<String> names = Collections.singletonList("fido:android_software_key");
        new EnrollmentProtocol(store, "a", "generation", names).run(new JSONObject(), new EnrollmentProtocol.Transport() {
            public JSONObject sync(JSONObject request) throws Exception {
                assertEquals(0, request.getJSONArray("syncSingleKeyRequests").getJSONObject(0).getJSONArray("keyHandles").length());
                return EnrollmentProtocolTest.this.sync(new JSONArray().put(directive("P256")));
            }
            public JSONObject enroll(JSONObject request) throws Exception {
                JSONObject key = request.getJSONArray("enrollSingleKeyRequests").getJSONObject(0);
                byte[] material = EnrollmentProtocol.decode(key.getString("keyMaterial"));
                java.security.Signature verifier = java.security.Signature.getInstance("SHA256withECDSA");
                verifier.initVerify(EnrollmentCrypto.decodePublicKey(material));
                verifier.update("CryptAuth Key Proof".getBytes(StandardCharsets.UTF_8));
                verifier.update(new byte[]{1,2,3});
                assertTrue(verifier.verify(EnrollmentProtocol.decode(key.getString("keyProof"))));
                return new JSONObject().put("enrollSingleKeyResponses", new JSONArray().put(new JSONObject()));
            }
        });
        byte[] handle = store.enumerate("a").get(0).handle;
        new EnrollmentProtocol(store, "a", "generation", names).run(new JSONObject(), new EnrollmentProtocol.Transport() {
            public JSONObject sync(JSONObject request) throws Exception {
                assertArrayEquals(handle, EnrollmentProtocol.decode(request.getJSONArray("syncSingleKeyRequests").getJSONObject(0).getJSONArray("keyHandles").getString(0)));
                return EnrollmentProtocolTest.this.sync(new JSONArray().put(new JSONObject().put("keyActions", new JSONArray().put("ACTIVATE"))));
            }
            public JSONObject enroll(JSONObject request) { fail("Sync-only must not send empty enrollment"); return null; }
        });
        assertArrayEquals(handle, store.enumerate("a").get(0).handle);
    }

    @Test public void retriesExactPendingRequestAfterNetworkFailure() throws Exception {
        List<String> names = Collections.singletonList("PublicKey");
        List<String> attempts = new ArrayList<>();
        EnrollmentProtocol.Transport transport = new EnrollmentProtocol.Transport() {
            public JSONObject sync(JSONObject request) throws Exception {
                return EnrollmentProtocolTest.this.sync(new JSONArray().put(attempts.isEmpty() ? directive("P256")
                        : new JSONObject().put("keyActions", new JSONArray().put("ACTIVATE"))));
            }
            public JSONObject enroll(JSONObject request) throws Exception {
                attempts.add(request.toString());
                if (attempts.size()==1) throw new IOException("network outcome unknown");
                return new JSONObject().put("enrollSingleKeyResponses", new JSONArray().put(new JSONObject()));
            }
        };
        assertThrows(IOException.class, () -> new EnrollmentProtocol(store,"a","generation",names).run(new JSONObject(),transport));
        assertTrue(store.enumerate("a").isEmpty());
        assertNotNull(store.getPending("a"));
        new EnrollmentProtocol(store,"a","generation",names).run(new JSONObject(),transport);
        assertEquals(attempts.get(0),attempts.get(1));
        assertNull(store.getPending("a"));
        assertEquals(1,store.enumerate("a").size());
    }

    @Test public void rejectedPendingReplayFallsBackToFreshSyncButTransientFailureKeepsIt() throws Exception {
        List<String> names = Collections.singletonList("PublicKey");
        Exception[] stagedFailure = {new IOException("network outcome unknown")};
        List<String> enrolled = new ArrayList<>();
        EnrollmentProtocol.Transport transport = new EnrollmentProtocol.Transport() {
            private String staged;
            public JSONObject sync(JSONObject request) throws Exception {
                return EnrollmentProtocolTest.this.sync(new JSONArray().put(directive("P256")));
            }
            public JSONObject enroll(JSONObject request) throws Exception {
                String material = request.getJSONArray("enrollSingleKeyRequests").getJSONObject(0).getString("keyMaterial");
                if (staged == null) staged = material;
                if (material.equals(staged)) throw stagedFailure[0];
                enrolled.add(material);
                return new JSONObject().put("enrollSingleKeyResponses", new JSONArray().put(new JSONObject()));
            }
        };
        assertThrows(IOException.class, () -> new EnrollmentProtocol(store, "a", "generation", names).run(new JSONObject(), transport));
        byte[] staged = store.getPending("a").request;

        stagedFailure[0] = new GrpcException(GrpcStatus.UNAVAILABLE, "try again", null, null);
        assertThrows(GrpcException.class, () -> new EnrollmentProtocol(store, "a", "generation", names).run(new JSONObject(), transport));
        assertArrayEquals(staged, store.getPending("a").request);

        for (GrpcStatus status : new GrpcStatus[]{GrpcStatus.UNAUTHENTICATED, GrpcStatus.INTERNAL}) {
            stagedFailure[0] = new GrpcException(status, "not a session rejection", null, null);
            assertThrows(GrpcException.class, () -> new EnrollmentProtocol(store, "a", "generation", names).run(new JSONObject(), transport));
            assertArrayEquals(staged, store.getPending("a").request);
        }

        stagedFailure[0] = new GrpcException(GrpcStatus.FAILED_PRECONDITION, "session expired", null, null);
        new EnrollmentProtocol(store, "a", "generation", names).run(new JSONObject(), transport);
        assertEquals(1, enrolled.size());
        assertNull(store.getPending("a"));
        assertEquals(1, store.enumerate("a").size());
    }

    @Test public void keptKeyWinsOverNewKeyWithSameHandleLikeStock() throws Exception {
        List<String> names = Collections.singletonList("PublicKey");
        EnrollmentProtocol.Transport first = new EnrollmentProtocol.Transport() {
            public JSONObject sync(JSONObject request) throws Exception {
                return EnrollmentProtocolTest.this.sync(new JSONArray().put(directive("P256")));
            }
            public JSONObject enroll(JSONObject request) throws Exception {
                return new JSONObject().put("enrollSingleKeyResponses", new JSONArray().put(new JSONObject()));
            }
        };
        new EnrollmentProtocol(store, "a", "generation", names).run(new JSONObject(), first);
        EnrollmentStore.Key kept = store.enumerate("a").get(0);
        int[] enrolled = {0};
        new EnrollmentProtocol(store, "a", "generation", names).run(new JSONObject(), new EnrollmentProtocol.Transport() {
            public JSONObject sync(JSONObject request) throws Exception {
                return EnrollmentProtocolTest.this.sync(new JSONArray().put(directive("P256").put("keyActions", new JSONArray().put("ACTIVATE"))));
            }
            public JSONObject enroll(JSONObject request) throws Exception {
                JSONArray requests = request.getJSONArray("enrollSingleKeyRequests");
                enrolled[0] = requests.length();
                // Reusing device_key must also reuse the matching retained public key in the outgoing request.
                assertArrayEquals(kept.publicKey, EnrollmentProtocol.decode(requests.getJSONObject(0).getString("keyMaterial")));
                return new JSONObject().put("enrollSingleKeyResponses", new JSONArray().put(new JSONObject()));
            }
        });
        assertEquals(1, enrolled[0]);
        List<EnrollmentStore.Key> keys = store.enumerate("a");
        assertEquals(1, keys.size());
        assertArrayEquals(kept.handle, keys.get(0).handle);
        assertArrayEquals(kept.publicKey, keys.get(0).publicKey);
        assertTrue(keys.get(0).active);
    }

    @Test public void newActiveKeyDeactivatesEarlierKeysOfTheSameNameLikeStock() throws Exception {
        List<String> names = Collections.singletonList("fido:android_software_key");
        EnrollmentProtocol.Transport success = new EnrollmentProtocol.Transport() {
            private boolean rotated;
            public JSONObject sync(JSONObject request) throws Exception {
                JSONObject directive = directive("P256");
                if (rotated) directive.put("keyActions", new JSONArray().put("ACTIVATE"));
                rotated = true;
                return EnrollmentProtocolTest.this.sync(new JSONArray().put(directive));
            }
            public JSONObject enroll(JSONObject request) throws Exception {
                return new JSONObject().put("enrollSingleKeyResponses", new JSONArray().put(new JSONObject()));
            }
        };
        new EnrollmentProtocol(store, "a", "generation", names).run(new JSONObject(), success);
        byte[] earlier = store.enumerate("a").get(0).handle;
        new EnrollmentProtocol(store, "a", "generation", names).run(new JSONObject(), success);
        List<EnrollmentStore.Key> keys = store.enumerate("a");
        assertEquals(2, keys.size());
        for (EnrollmentStore.Key key : keys) assertEquals(!Arrays.equals(earlier, key.handle), key.active);
    }

    @Test public void rejectsUnsupportedHardwarePolicyWithoutCommittingKeys() throws Exception {
        EnrollmentProtocol.Transport transport = new EnrollmentProtocol.Transport() {
            public JSONObject sync(JSONObject request) throws Exception {
                return EnrollmentProtocolTest.this.sync(new JSONArray().put(directive("P256").put("hardwareUserPresenceRequired",true)));
            }
            public JSONObject enroll(JSONObject request) { fail("Unsupported policy must not enroll"); return null; }
        };
        assertThrows(IOException.class, () -> new EnrollmentProtocol(store,"a","generation",Collections.singletonList("PublicKey")).run(new JSONObject(),transport));
        assertTrue(store.enumerate("a").isEmpty()); assertNull(store.getPending("a"));
    }

    @Test public void rejectsResponseCountMismatchAndOverloadedServer() throws Exception {
        for (JSONObject response : new JSONObject[]{sync(new JSONArray()), sync(new JSONArray().put(new JSONObject())).put("serverStatus","SERVER_OVERLOADED")}) {
            assertThrows(IOException.class, () -> new EnrollmentProtocol(store,"a","generation",Collections.singletonList("PublicKey")).run(new JSONObject(),new EnrollmentProtocol.Transport(){
                public JSONObject sync(JSONObject request){return response;}
                public JSONObject enroll(JSONObject request){fail();return null;}
            }));
        }
        assertTrue(store.enumerate("a").isEmpty());
    }

    @Test public void refreshesMetadataAfterCompletingPendingEnrollment() throws Exception {
        List<String> names = Collections.singletonList("PublicKey");
        EnrollmentProtocol.Transport transport = new EnrollmentProtocol.Transport() {
            private boolean complete;
            public JSONObject sync(JSONObject request) throws Exception {
                if (complete) {                    assertEquals("current", request.getString("metadata"));
                    return EnrollmentProtocolTest.this.sync(new JSONArray().put(new JSONObject().put("keyActions", new JSONArray().put("ACTIVATE"))));
                }
                return EnrollmentProtocolTest.this.sync(new JSONArray().put(directive("P256")));
            }
            public JSONObject enroll(JSONObject request) throws Exception {
                if (!complete) { complete = true; throw new IOException("network outcome unknown"); }
                return new JSONObject().put("enrollSingleKeyResponses", new JSONArray().put(new JSONObject()));
            }
        };
        assertThrows(IOException.class, () -> new EnrollmentProtocol(store, "a", "generation", names).run(new JSONObject().put("metadata", "old"), transport));
        new EnrollmentProtocol(store, "a", "generation", names).run(new JSONObject().put("metadata", "current"), transport);
    }

    @Test public void rejectsMalformedRepliesBeforePublishingKeys() throws Exception {
        for (Object reply : new Object[]{new JSONArray(), "invalid"}) {
            EnrollmentProtocol.Transport transport = new EnrollmentProtocol.Transport() {
                public JSONObject sync(JSONObject request) throws Exception {
                    return EnrollmentProtocolTest.this.sync(new JSONArray().put(directive("P256")));
                }
                public JSONObject enroll(JSONObject request) throws Exception {
                    return new JSONObject().put("enrollSingleKeyResponses", new JSONArray().put(reply));
                }
            };
            assertThrows(Exception.class, () -> new EnrollmentProtocol(store, "a", "generation", Collections.singletonList("PublicKey")).run(new JSONObject(), transport));
            assertTrue(store.enumerate("a").isEmpty());
            assertNotNull(store.getPending("a"));
            store.removeAccount("a");
        }
    }

    @Test public void acceptsEmptySuccessfulEnrollKeysResponses() throws Exception {
        for (JSONObject response : new JSONObject[]{new JSONObject(), new JSONObject().put("enrollSingleKeyResponses", new JSONArray())}) {
            new EnrollmentProtocol(store, "a", "generation", Collections.singletonList("PublicKey")).run(new JSONObject(), new EnrollmentProtocol.Transport() {
                public JSONObject sync(JSONObject request) throws Exception {
                    return EnrollmentProtocolTest.this.sync(new JSONArray().put(directive("P256")));
                }
                public JSONObject enroll(JSONObject request) { return response; }
            });
            assertEquals(1, store.enumerate("a").size());
            assertNull(store.getPending("a"));
            store.removeAccount("a");
        }
    }

    @Test public void rejectsMalformedPolicyReferenceContents() throws Exception {
        for (JSONObject policy : new JSONObject[]{
                new JSONObject().put("name", new JSONObject()).put("version", "1"),
                new JSONObject().put("name", "test").put("version", "1.5")}) {
            EnrollmentProtocol.Transport transport = new EnrollmentProtocol.Transport() {
                public JSONObject sync(JSONObject request) throws Exception {
                    return EnrollmentProtocolTest.this.sync(new JSONArray().put(directive("P256")
                            .put("keyDirective", new JSONObject().put("policyReference", policy))));
                }
                public JSONObject enroll(JSONObject request) { fail("Malformed policy must not enroll"); return null; }
            };
            assertThrows(Exception.class, () -> new EnrollmentProtocol(store, "a", "generation", Collections.singletonList("PublicKey")).run(new JSONObject(), transport));
            assertTrue(store.enumerate("a").isEmpty());
            assertNull(store.getPending("a"));
        }
    }

    @Test public void rejectsMalformedPoliciesWithoutLoweringStorage() throws Exception {
        Object[][] invalid = {
                {"keyStorageLevel", 3.5}, {"hardwareUserPresenceRequired", 1},
                {"keyDirective", directive("P256").getJSONObject("keyDirective").put("crossproofKeyNames", new JSONObject())},
                {"keyDirective", new JSONObject().put("policyReference", "invalid")}
        };
        for (Object[] field : invalid) {
            EnrollmentProtocol.Transport transport = new EnrollmentProtocol.Transport() {
                public JSONObject sync(JSONObject request) throws Exception {
                    return EnrollmentProtocolTest.this.sync(new JSONArray().put(directive("P256").put((String) field[0], field[1])));
                }
                public JSONObject enroll(JSONObject request) { fail("Invalid policy must not enroll: " + field[0] + "=" + field[1]); return null; }
            };
            try {
                new EnrollmentProtocol(store, "a", "generation", Collections.singletonList("PublicKey")).run(new JSONObject(), transport);
                fail("Accepted malformed policy field " + field[0] + "=" + field[1]);
            } catch (IOException | org.json.JSONException expected) {
            }
            assertTrue(store.enumerate("a").isEmpty());
            assertNull(store.getPending("a"));
        }
    }
}
