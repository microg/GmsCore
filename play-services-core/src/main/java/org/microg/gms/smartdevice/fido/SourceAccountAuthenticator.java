/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.smartdevice.fido;

import android.accounts.Account;
import android.content.Context;
import android.os.SystemClock;
import com.upokecenter.cbor.CBORException;
import com.upokecenter.cbor.CBOREncodeOptions;
import com.upokecenter.cbor.CBORObject;
import com.upokecenter.cbor.CBORType;

import java.io.Closeable;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Private Wear3 account-transfer authenticator, not a general WebAuthn or Binder signing API.
 * Transport authentication is not user consent and a CTAP UV request is not user verification.
 * All calls must run on the service's IO worker. No server-authorization success is implied by
 * a completed assertion sequence; the watch still has to complete genuine Google authorization.
 */
public final class SourceAccountAuthenticator implements Closeable {
    private static final int SUCCESS = 0;
    private static final int INVALID_COMMAND = 1;
    private static final int INVALID_PARAMETER = 2;
    private static final int TIMEOUT = 5;
    private static final int INVALID_CBOR = 0x12;
    private static final int MISSING_PARAMETER = 0x14;
    private static final int OPERATION_DENIED = 0x27;
    private static final int UNSUPPORTED_OPTION = 0x2b;
    private static final int NO_CREDENTIALS = 0x2e;
    private static final int NOT_ALLOWED = 0x30;
    private static final int OTHER = 0x7f;
    private static final long NEXT_ASSERTION_TIMEOUT_MS = 30000;
    private static final int MAX_COMMAND_BYTES = 8192;
    // pair12-wear3 phone-events.jsonl:18; stock cjtj supplies this getInfo AAGUID.
    private static final byte[] AAGUID = {(byte)0xb9,0x3f,(byte)0xd9,0x61,(byte)0xf2,(byte)0xe6,0x46,0x2f,(byte)0xb1,0x22,(byte)0x82,0,0x22,0x47,(byte)0xde,0x78};

    interface Clock { long now(); }

    private final EnrolledAccountSigner signer;
    private final List<EnrolledAccountSigner.Credential> selected = new ArrayList<>();
    private final List<EnrolledAccountSigner.Credential> sequence = new ArrayList<>();
    private final List<Account> asserted = new ArrayList<>();
    private final boolean userVerified;
    private final Clock clock;
    private byte[] clientDataHash;
    private long lastAssertionTime;
    private boolean started;
    private boolean failed;
    private boolean closed;

    /**
     * Call ONLY after a trusted in-app UI confirms transfer of these exact accounts to this
     * particular transport session. This call attests local user presence. It must never be
     * reached merely because a peer or SourceStartDirectTransferOptions requests UP or UV.
     * trustedUserVerified may be true ONLY after a successful device-credential or biometric
     * verification bound to that confirmation, never from a request's uv flag or caller claim.
     */
    public static SourceAccountAuthenticator afterUserConfirmation(Context context, List<Account> selectedAccounts,
                                                                  boolean trustedUserVerified) throws IOException {
        return new SourceAccountAuthenticator(new EnrolledAccountSigner(context), selectedAccounts,
                trustedUserVerified, SystemClock::elapsedRealtime);
    }

    SourceAccountAuthenticator(EnrolledAccountSigner signer, List<Account> selectedAccounts,
                               boolean userVerified, Clock clock) throws IOException {
        this.signer = signer;
        this.userVerified = userVerified;
        this.clock = clock;
        try {
            if (selectedAccounts == null || selectedAccounts.isEmpty()) throw new IllegalArgumentException("Explicit account selection required");
            Set<Account> unique = new HashSet<>();
            for (Account account : selectedAccounts) {
                if (account == null || !unique.add(account)) throw new IllegalArgumentException("Invalid account selection");
                EnrolledAccountSigner.Credential credential = signer.select(account);
                if (credential != null) selected.add(credential);
            }
        } catch (IOException | RuntimeException e) {
            signer.close();
            throw e;
        }
    }

    /** Takes one CTAP command byte plus CBOR parameters; returns status byte plus CBOR payload. */
    public synchronized byte[] handle(byte[] command) {
        if (closed) return status(OPERATION_DENIED);
        if (command == null || command.length == 0 || command.length > MAX_COMMAND_BYTES) return status(INVALID_PARAMETER);
        int code = command[0] & 255;
        if (code == 4) return command.length == 1 ? getInfo() : status(INVALID_PARAMETER);
        if (code == 8) return command.length == 1 ? nextAssertion() : status(INVALID_PARAMETER);
        if (code != 2) return status(INVALID_COMMAND);
        if (started) return status(NOT_ALLOWED);
        CBORObject request;
        try {
            request = CBORObject.DecodeFromBytes(Arrays.copyOfRange(command, 1, command.length));
        } catch (CBORException | IllegalArgumentException e) {
            return status(INVALID_CBOR);
        }
        try {
            return getAssertion(request);
        } catch (RequestException e) {
            return status(e.status);
        }
    }

    private byte[] getAssertion(CBORObject request) throws RequestException {
        requireType(request, CBORType.Map);
        CBORObject rp = request.get(1);
        CBORObject hash = request.get(2);
        if (rp == null || hash == null) throw new RequestException(MISSING_PARAMETER);
        requireType(rp, CBORType.TextString);
        requireType(hash, CBORType.ByteString);
        if (!"google.com".equals(rp.AsString()) || hash.GetByteString().length != 32) throw new RequestException(INVALID_PARAMETER);
        if (request.get(6) != null || request.get(7) != null) throw new RequestException(UNSUPPORTED_OPTION);
        CBORObject options = request.get(5);
        if (options != null) {
            requireType(options, CBORType.Map);
            for (CBORObject option : options.getKeys()) {
                requireType(option, CBORType.TextString);
                if (!"up".equals(option.AsString()) && !"uv".equals(option.AsString())) throw new RequestException(UNSUPPORTED_OPTION);
                requireType(options.get(option), CBORType.Boolean);
            }
            // Stock pair12 requests uv=true but returns UP-only. Preserve that behavior:
            // accepting this option never upgrades the trusted local verification state.
        }
        CBORObject extensions = request.get(4);
        if (extensions != null) {
            requireType(extensions, CBORType.Map);
            if (extensions.get("multiAssertion") != null) requireType(extensions.get("multiAssertion"), CBORType.Boolean);
            if (extensions.get("sessionId") != null) requireType(extensions.get("sessionId"), CBORType.Integer);
            // sessionId is peer telemetry, never authorization or signed extension output.
        }
        List<byte[]> allowed = null;
        CBORObject allowList = request.get(3);
        if (allowList != null) {
            requireType(allowList, CBORType.Array);
            allowed = new ArrayList<>();
            for (CBORObject descriptor : allowList.getValues()) {
                requireType(descriptor, CBORType.Map);
                CBORObject type = descriptor.get("type");
                CBORObject id = descriptor.get("id");
                if (type == null || id == null) throw new RequestException(MISSING_PARAMETER);
                requireType(type, CBORType.TextString);
                requireType(id, CBORType.ByteString);
                if (!"public-key".equals(type.AsString())) throw new RequestException(INVALID_PARAMETER);
                allowed.add(id.GetByteString());
            }
        }
        started = true;
        clientDataHash = hash.GetByteString();
        for (EnrolledAccountSigner.Credential credential : selected) {
            if (allowed == null || allowed.isEmpty() || contains(allowed, credential.handle)) sequence.add(credential);
        }
        if (sequence.isEmpty()) {
            failed = true;
            return status(NO_CREDENTIALS);
        }
        return signNext();
    }

    private byte[] nextAssertion() {
        if (!started || failed || asserted.size() >= sequence.size()) return status(NO_CREDENTIALS);
        if (clock.now() - lastAssertionTime >= NEXT_ASSERTION_TIMEOUT_MS) {
            failed = true;
            return status(TIMEOUT);
        }
        return signNext();
    }

    private byte[] signNext() {
        EnrolledAccountSigner.Credential credential = sequence.get(asserted.size());
        try {
            EnrolledAccountSigner.Assertion assertion = signer.sign(credential, clientDataHash, userVerified);
            CBORObject response = CBORObject.NewMap()
                    .Add(1, CBORObject.NewMap().Add("id", credential.handle).Add("type", "public-key"))
                    .Add(2, assertion.authenticatorData)
                    .Add(3, assertion.signature)
                    .Add(4, CBORObject.NewMap().Add("id", credential.account.name.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            if (asserted.isEmpty()) response.Add(5, sequence.size());
            byte[] encoded = success(response);
            asserted.add(credential.account);
            lastAssertionTime = clock.now();
            return encoded;
        } catch (EnrolledAccountSigner.CredentialUnavailableException e) {
            failed = true;
            return status(NO_CREDENTIALS);
        } catch (IOException | GeneralSecurityException | IllegalStateException e) {
            failed = true;
            return status(OTHER);
        }
    }

    private static byte[] getInfo() {
        // Exact pair12 capabilities, not a generic platform-authenticator template.
        return success(CBORObject.NewMap().Add(1, CBORObject.NewArray().Add("FIDO_2_0"))
                .Add(3, AAGUID).Add(4, CBORObject.NewMap().Add("rk", false).Add("up", true)
                        .Add("uv", true).Add("plat", false).Add("clientPin", false)));
    }

    /** Number of credentials selected for the accepted getAssertion, not server-authorized accounts. */
    public synchronized int getAssertionCount() { return sequence.size(); }
    public synchronized int getSuccessfulAssertionCount() { return asserted.size(); }
    public synchronized boolean isAssertionSequenceComplete() {
        return started && !failed && !asserted.isEmpty() && asserted.size() == sequence.size();
    }
    public synchronized List<Account> getAssertedAccounts() {
        return Collections.unmodifiableList(new ArrayList<>(asserted));
    }

    private static boolean contains(List<byte[]> values, byte[] handle) {
        for (byte[] value : values) if (MessageDigest.isEqual(value, handle)) return true;
        return false;
    }
    private static void requireType(CBORObject value, CBORType type) throws RequestException {
        if (value == null || value.isTagged() || value.getType() != type) throw new RequestException(INVALID_CBOR);
    }
    private static byte[] status(int code) { return new byte[]{(byte)code}; }
    private static byte[] success(CBORObject response) {
        byte[] payload = response.EncodeToBytes(CBOREncodeOptions.DefaultCtap2Canonical);
        byte[] result = new byte[1 + payload.length];
        result[0] = SUCCESS;
        System.arraycopy(payload, 0, result, 1, payload.length);
        return result;
    }
    private static final class RequestException extends Exception {
        final int status;
        RequestException(int status) { this.status = status; }
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        if (clientDataHash != null) Arrays.fill(clientDataHash, (byte)0);
        selected.clear();
        sequence.clear();
        signer.close();
    }
}
