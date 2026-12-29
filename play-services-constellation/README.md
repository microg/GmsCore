<!--
SPDX-FileCopyrightText: 2026, microG Project Team
SPDX-License-Identifier: Apache-2.0
-->

# Constellation & Asterism (RCS phone number verification)

Implementation notes for the `play-services-constellation` and
`play-services-asterism` modules. Together they let clients such as Google
Messages verify the device phone number (UPI / phone number verification)
and retrieve the RCS provisioning document. Related: #2994, #3359, #3360.

## Module structure

Each feature is split the same way as other microG modules: a client-facing
API module (AIDL + SafeParcelable request/response types in
`com.google.android.gms.*`) and a `core` module with the service
implementation.

| Module | Contents |
| --- | --- |
| `play-services-constellation` | AIDL + parcelables: `VerifyPhoneNumber*`, `GetIidToken*`, `GetPnvCapabilities*`, `PhoneNumberInfo` |
| `play-services-constellation/core` | `ConstellationApiService`, verification flow, proto definitions + builders, challenge verifiers |
| `play-services-asterism` | AIDL + parcelables: `GetAsterismConsent*`, `SetAsterismConsent*` |
| `play-services-asterism/core` | `AsterismApiService`, consent handlers; depends on `play-services-constellation-core` for the shared proto/gRPC client |

The gRPC proto definitions live in
`play-services-constellation/core/src/main/proto/constellation.proto`
(package `google.internal.communications.phonedeviceverification.v1`) and are
generated with Wire (`rpcRole = 'client'`, suspending calls). Asterism reuses
them instead of defining its own copy.

## API surface

Constellation (`ConstellationApiService`):

- `verifyPhoneNumberV1`, `verifyPhoneNumberSingleUse`, `verifyPhoneNumber`
- `getIidToken`
- `getPnvCapabilities` — per-SIM capability report; currently reports the
  TS.43 path (public verification method 9) as supported only for allowed
  carrier IDs with a ready SIM.

Asterism (`AsterismApiService`):

- `getAsterismConsent`, `setAsterismConsent`
- `getIsPnvrConstellationDevice`

## Protocol flow

1. The client calls the AIDL service; the handler builds a
   `RequestBuildContext` (IID token, Gaia tokens) and a `RequestHeader`
   (client info, optional client auth signature, session id, trigger).
2. Requests go to the PhoneDeviceVerification gRPC service via `RpcClient`:
   `Sync` to fetch current verification/consent state, `Proceed` to answer a
   challenge, `GetConsent`/`SetConsent` for Asterism consent, and
   `GetVerifiedPhoneNumbers` on the PhoneNumber service.
3. `Sync` returns a `Verification` whose state is derived from which info
   field is set (`verification_info` → verified,
   `pending_verification_info` → pending, `unverified_info` → none).
   `VerificationMappings.kt` converts proto status/method values to the
   public client values (note TS.43 is proto value 11 but client method 9).
4. If a challenge is required, the matching verifier runs:
   TS.43 (`verification/ts43/`, including the FIPS 186-2 PRF key derivation
   for EAP-AKA'), MO-SMS, MT-SMS, registered SMS, or carrier ID.
   Flashcall is not implemented: the GMS implementation needs a hidden
   Android SDK API.
5. Verification tokens and consent state are persisted locally by
   `ConstellationStateStore` so later calls can reuse them.

Consent handling: Asterism requests carry integer enum values that are mapped
to proto enums in `com.google.android.gms.asterism` (`SetAsterismConsent.kt`,
`GetAsterismConsent.kt`), defaulting unknown values (e.g. unknown consent →
`CONSENT_UNKNOWN`, unknown request status → `RESOURCE_TOS_FALLBACK`).
On-demand consent additionally requires account name, consent variant and
trigger, plus a Gaia access token (`OnDemandConsentBuilder.kt`).

## Tests

Unit tests cover the pure-logic parts that need no device, SIM or network:

- `play-services-constellation/core/src/test/` — verification status/method
  mappings, FIPS 186-2 PRF derivation, proto builder helpers and Wire
  round-trips, PNV capability status mapping.
- `play-services-asterism/core/src/test/` — consent request/response enum
  mapping and defaults, device PNVR flow detection.

Run them with:

```sh
./gradlew :play-services-constellation-core:testDebugUnitTest \
          :play-services-asterism-core:testDebugUnitTest
```

## Verification status / limitations

- The unit tests above are the only automated coverage; the end-to-end flow
  (real SIM, carrier, DroidGuard/Play Integrity, Google Messages) has not
  been verified on a real device by this change and still needs testing in
  environments that pass DroidGuard/Play Integrity, ideally with logs or
  network captures.
- Only the TS.43 verification path was reported as tested by the original
  implementation; other challenge paths are implemented but unconfirmed.
- Flashcall is excluded (hidden Android SDK API, see above).
