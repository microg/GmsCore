/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.cryptauth;

import com.squareup.wire.GrpcException;
import com.squareup.wire.GrpcStatus;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.util.*;
import android.util.Base64;

/** CryptAuth v2 enrollment. Never publishes generated keys before the server reply. */
final class EnrollmentProtocol {
    interface Transport {
        JSONObject sync(JSONObject request) throws Exception;
        JSONObject enroll(JSONObject request) throws Exception;
    }
    private final EnrollmentStore store;
    private final String account;
    private final String generation;
    private final List<String> names;

    EnrollmentProtocol(EnrollmentStore store, String account, String generation, List<String> names) {
        this.store=store;this.account=account;this.generation=generation;this.names=new ArrayList<>(names);
        if (names.isEmpty() || new HashSet<>(names).size()!=names.size()) throw new IllegalArgumentException("Invalid key names");
    }

    void run(JSONObject metadata, Transport transport) throws Exception {
        synchronized (store.getAccountLock(account)) {
            store.verifyAccountGeneration(account,generation);
            EnrollmentStore.Pending pending=store.getPending(account);
            if (pending!=null) {
                try {
                    complete(pending,transport);
                } catch (GrpcException e) {
                    if (!isSessionRejected(e.getGrpcStatus())) throw e;
                    // Only an explicit session rejection permits discarding the exact request and staged keys.
                    store.discardPending(account,generation);
                }
            }
            List<EnrollmentStore.Key> current=store.enumerate(account);
            JSONObject request=new JSONObject(metadata.toString());
            JSONArray requests=new JSONArray();
            List<List<EnrollmentStore.Key>> groups=new ArrayList<>();
            for (String name:names) {
                List<EnrollmentStore.Key> keys=new ArrayList<>(); JSONArray handles=new JSONArray();
                for (EnrollmentStore.Key key:current) if (key.name.equals(name)) { keys.add(key); handles.put(encode(key.handle)); }
                JSONObject entry=new JSONObject().put("keyName",name).put("keyHandles",handles);
                if (!keys.isEmpty() && keys.get(0).policy!=null && json(keys.get(0).policy).has("policyReference")) {
                    JSONObject policy=json(keys.get(0).policy);
                    entry.put("policyReference", policyReference(policy));
                }
                requests.put(entry);groups.add(keys);
            }
            request.put("syncSingleKeyRequests",requests);
            byte[] oldPolicy=store.getPolicy(account);
            if(oldPolicy!=null) { JSONObject policy=json(oldPolicy); if(policy.has("policyReference")) request.put("policyReference", policyReference(policy)); }
            JSONObject response=transport.sync(request);
            if (response==null) throw new IOException("Missing SyncKeys response");
            if (enumValue(response,"serverStatus",0,"SERVER_OK","SERVER_OVERLOADED")!=0) throw new IOException("CryptAuth server overloaded");
            JSONArray directives=response.optJSONArray("syncSingleKeyResponses");
            if (directives==null || directives.length()!=names.size()) throw new IOException("SyncKeys response count mismatch");
            byte[] session=decode(response.getString("randomSessionId"));
            if (session.length==0 || session.length>4096) throw new IOException("Invalid enrollment session");
            JSONObject clientPolicy=response.optJSONObject("clientDirective");
            if (clientPolicy != null && clientPolicy.has("policyReference")) policyReference(clientPolicy);
            byte[] policy=clientPolicy==null?oldPolicy:clientPolicy.toString().getBytes(StandardCharsets.UTF_8);
            List<EnrollmentStore.Key> future=new ArrayList<>();
            for(EnrollmentStore.Key k:current) if(!names.contains(k.name))future.add(k);
            JSONArray enroll=new JSONArray();
            KeyPair ephemeral=null;
            for(int i=0;i<names.size();i++) {
                JSONObject directive=directives.getJSONObject(i);
                String name=names.get(i);List<EnrollmentStore.Key> keys=groups.get(i);
                JSONArray actions=directive.optJSONArray("keyActions");int count=actions==null?0:actions.length();
                if(count!=keys.size())throw new IOException("Key action count mismatch");
                JSONObject keyPolicy=directive.optJSONObject("keyDirective");
                if(keyPolicy!=null) {
                    if(keyPolicy.has("policyReference")) policyReference(keyPolicy);
                    if(keyPolicy.has("crossproofKeyNames")) {
                        JSONArray cross=keyPolicy.getJSONArray("crossproofKeyNames");
                        if(cross.length()>0) throw new IOException("Cross-key enrollment proof policy not yet verified");
                    }
                }
                for(String flag:new String[]{"hardwareUserPresenceRequired","userVerificationRequired"}) {
                    if(directive.has(flag) && !(directive.get(flag) instanceof Boolean))throw new IOException("Invalid enrollment boolean policy");
                }
                if(directive.optBoolean("hardwareUserPresenceRequired") || directive.optBoolean("userVerificationRequired"))
                    throw new IOException("Unsupported hardware or user-verification enrollment policy");
                byte[] keyPolicyBytes=keyPolicy==null?(keys.isEmpty()?null:keys.get(0).policy):keyPolicy.toString().getBytes(StandardCharsets.UTF_8);
                for(int j=0;j<keys.size();j++) {
                    int action=enumObject(actions.get(j),"KEY_ACTION_UNSPECIFIED","ACTIVATE","DEACTIVATE","DELETE");
                    EnrollmentStore.Key k=keys.get(j);
                    if(action==3)continue;
                    future.add(new EnrollmentStore.Key(k.name,k.handle,k.keyType,k.privateKey,k.publicKey,k.symmetricKey,
                            action==0?k.active:action==1,k.counter,keyPolicyBytes));
                }
                int creation=enumValue(directive,"keyCreation",0,"NONE","ACTIVE","INACTIVE");
                if(creation==0)continue;
                int storage=enumValue(directive,"keyStorageLevel",0,"KEY_STORAGE_LEVEL_UNSPECIFIED","SOFTWARE","TRUSTED_EXECUTION_ENVIRONMENT","DEDICATED_SECURE_ELEMENT");
                if(storage>1 || directive.optBoolean("hardwareUserPresenceRequired") || directive.optBoolean("userVerificationRequired"))
                    throw new IOException("Unsupported hardware or user-verification enrollment policy");
                int type=keyType(directive.get("keyType"));
                byte[] handle=EnrollmentCrypto.createHandle(name);byte[] priv=null,pub=null,symmetric=null,material,proof;
                EnrollmentStore.Key retained = null;
                for (EnrollmentStore.Key existing : future) {
                    if (existing.name.equals(name) && Arrays.equals(existing.handle, handle)) { retained = existing; break; }
                }
                if (retained != null) {
                    if (retained.keyType != type) throw new IOException("Enrollment key type changed for existing handle");
                    // PublicKey's handle is always device_key. Reuse its keypair in the request as well as locally;
                    // enrolling new public material while retaining the old private key would make signing impossible.
                    priv = retained.privateKey; pub = retained.publicKey; symmetric = retained.symmetricKey;
                    if (type == 4) {
                        material = pub;
                        proof = EnrollmentCrypto.asymmetricProof(EnrollmentCrypto.decodePrivateKey(priv), session);
                    } else {
                        material = symmetric;
                        proof = EnrollmentCrypto.symmetricProof(symmetric, name, session);
                    }
                } else if(type==4) {
                    KeyPair pair=EnrollmentCrypto.generateKeyPair();priv=pair.getPrivate().getEncoded();pub=EnrollmentCrypto.encodePublicKey(pair.getPublic());
                    material=pub;proof=EnrollmentCrypto.asymmetricProof(pair.getPrivate(),session);
                } else if(type==1 || type==2) {
                    if(ephemeral==null)ephemeral=EnrollmentCrypto.generateKeyPair();
                    symmetric=EnrollmentCrypto.deriveSymmetricKey(ephemeral.getPrivate(),decode(response.getString("serverEphemeralDh")),name,type==1?16:32);
                    material=symmetric;proof=EnrollmentCrypto.symmetricProof(symmetric,name,session);
                } else throw new IOException("Unsupported enrollment key type");
                JSONObject entry=new JSONObject().put("keyName",name).put("newKeyHandle",encode(handle)).put("keyMaterial",encode(material)).put("keyProof",encode(proof));
                boolean duplicateHandle = retained != null;
                for (int k = 0; k < future.size(); k++) {
                    EnrollmentStore.Key existing = future.get(k);
                    if (!existing.name.equals(name) || Arrays.equals(existing.handle, handle)) continue;
                    if (creation == 1 && existing.active) {
                        future.set(k, new EnrollmentStore.Key(existing.name, existing.handle, existing.keyType,
                                existing.privateKey, existing.publicKey, existing.symmetricKey, false,
                                existing.counter, existing.policy));
                    }
                }
                if (!duplicateHandle) future.add(new EnrollmentStore.Key(name,handle,type,priv,pub,symmetric,creation==1,0,keyPolicyBytes));
                enroll.put(entry);
            }
            if(enroll.length()==0) { store.applySnapshot(account,future,policy,generation);return; }
            JSONObject enrollment=new JSONObject().put("randomSessionId",encode(session)).put("enrollSingleKeyRequests",enroll);
            if(ephemeral!=null)enrollment.put("clientEphemeralDh",encode(EnrollmentCrypto.encodePublicKey(ephemeral.getPublic())));
            EnrollmentStore.Pending staged=store.stagePending(account,new EnrollmentStore.Pending(enrollment.toString().getBytes(StandardCharsets.UTF_8),future,policy),generation);
            complete(staged,transport);
        }
    }
    private void complete(EnrollmentStore.Pending pending,Transport transport)throws Exception {
        JSONObject request=json(pending.request); JSONObject response=transport.enroll(request);
        if (response == null) throw new IOException("Missing EnrollKeys response");
        JSONArray replies = response.has("enrollSingleKeyResponses") ? response.getJSONArray("enrollSingleKeyResponses") : null;
        if (replies != null && replies.length() != 0) {
            if (replies.length() != request.getJSONArray("enrollSingleKeyRequests").length()) throw new IOException("EnrollKeys response count mismatch");
            for (int i = 0; i < replies.length(); i++) replies.getJSONObject(i);
        }
        store.commitPending(account,pending.request,generation);
    }
    private static boolean isSessionRejected(GrpcStatus status) {
        return status == GrpcStatus.INVALID_ARGUMENT || status == GrpcStatus.NOT_FOUND
                || status == GrpcStatus.ALREADY_EXISTS || status == GrpcStatus.FAILED_PRECONDITION
                || status == GrpcStatus.OUT_OF_RANGE;
    }

    static String encode(byte[] bytes){return Base64.encodeToString(bytes,Base64.NO_WRAP);}
    static byte[] decode(String encoded)throws IOException {
        if(encoded.length()>1024*1024)throw new IOException("Enrollment field too large");
        try{return Base64.decode(encoded,Base64.DEFAULT);}catch(IllegalArgumentException e){throw new IOException("Invalid enrollment base64",e);}
    }
    private static JSONObject json(byte[] bytes)throws Exception{return new JSONObject(new String(bytes,StandardCharsets.UTF_8));}
    private static JSONObject policyReference(JSONObject directive) throws Exception {
        JSONObject reference = directive.getJSONObject("policyReference");
        if (!(reference.get("name") instanceof String)) throw new IOException("Invalid policy name");
        Object version = reference.get("version");
        if (version instanceof Number) {
            Number number = (Number)version;
            if (number.doubleValue() != number.longValue()) throw new IOException("Non-integral policy version");
        } else if (version instanceof String) {
            try { Long.parseLong((String)version); } catch (NumberFormatException e) { throw new IOException("Invalid policy version", e); }
        } else {
            throw new IOException("Invalid policy version");
        }
        return reference;
    }

    private static int keyType(Object value)throws IOException {
        if(value instanceof Number){int n=((Number)value).intValue();if(n==1||n==2||n==4)return n;}
        if("RAW128".equals(value))return 1;if("RAW256".equals(value))return 2;if("P256".equals(value))return 4;
        throw new IOException("Unsupported enrollment key type");
    }
    private static int enumValue(JSONObject json,String name,int fallback,String...values)throws Exception{return json.has(name)?enumObject(json.get(name),values):fallback;}
    private static int enumObject(Object value,String...values)throws IOException {
        if(value instanceof Number){
            Number number=(Number)value;
            int n=number.intValue();
            if(number.doubleValue()!=n)throw new IOException("Non-integral enrollment enum");
            if(n>=0 && n<values.length)return n;
        }
        for(int i=0;i<values.length;i++)if(values[i].equals(value))return i;
        throw new IOException("Unknown enrollment enum");
    }
}
