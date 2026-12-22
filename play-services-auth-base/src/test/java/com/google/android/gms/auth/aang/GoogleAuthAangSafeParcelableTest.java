/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.auth.aang;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.accounts.Account;
import android.net.Network;
import android.os.Parcel;
import android.os.Parcelable;

import com.google.android.gms.common.internal.safeparcel.SafeParcelReader;
import com.google.android.gms.common.internal.safeparcel.SafeParcelable;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowNetwork;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GoogleAuthAangSafeParcelableTest {

    private static <T extends Parcelable> T roundTrip(T input, Parcelable.Creator<T> creator) {
        Parcel parcel = Parcel.obtain();
        try {
            input.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            T output = creator.createFromParcel(parcel);
            assertEquals("Unread bytes left after createFromParcel for " + input.getClass().getSimpleName(),
                    0, parcel.dataAvail());
            assertEquals(0, input.describeContents());
            return output;
        } finally {
            parcel.recycle();
        }
    }

    private static Set<Integer> readWireFieldIds(SafeParcelable value) {
        Parcel parcel = Parcel.obtain();
        try {
            value.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            int end = SafeParcelReader.readObjectHeader(parcel);
            Set<Integer> fieldIds = new LinkedHashSet<>();
            while (parcel.dataPosition() < end) {
                int header = SafeParcelReader.readHeader(parcel);
                fieldIds.add(SafeParcelReader.getFieldId(header));
                SafeParcelReader.skip(parcel, header);
            }
            assertEquals(end, parcel.dataPosition());
            return fieldIds;
        } finally {
            parcel.recycle();
        }
    }

    @Test
    public void appRestrictionInfoRoundTripsAndOmitsField2OnWire() {
        byte[] protoBytes = "secret-proto-payload".getBytes(StandardCharsets.UTF_8);
        AppRestrictionInfo input = new AppRestrictionInfo(
                "Restricted",
                "Dismiss",
                "Learn more",
                "https://example.com/help",
                protoBytes
        );

        Set<Integer> fieldIds = readWireFieldIds(input);
        assertEquals(new LinkedHashSet<>(Arrays.asList(1, 3, 4, 5, 6)), fieldIds);
        assertFalse("Field 2 must not be written on wire", fieldIds.contains(2));

        AppRestrictionInfo output = roundTrip(input, AppRestrictionInfo.CREATOR);
        assertEquals("Restricted", output.title);
        assertEquals("Dismiss", output.dismissButtonLabel);
        assertEquals("Learn more", output.actionButtonLabel);
        assertEquals("https://example.com/help", output.actionButtonUrl);
        assertArrayEquals(protoBytes, output.richBodyTextHtmlProtoBytes);
        assertFalse(output.toString().contains("secret-proto-payload"));

        AppRestrictionInfo empty = roundTrip(
                new AppRestrictionInfo(null, null, null, null, null),
                AppRestrictionInfo.CREATOR
        );
        assertNull(empty.title);
        assertNull(empty.dismissButtonLabel);
        assertNull(empty.actionButtonLabel);
        assertNull(empty.actionButtonUrl);
        assertNull(empty.richBodyTextHtmlProtoBytes);
        assertEquals(2, AppRestrictionInfo.CREATOR.newArray(2).length);
    }

    @Test
    public void getAccountsRequestRoundTripsAllFiveFields() {
        GetAccountsRequest input = new GetAccountsRequest(
                "com.google",
                Arrays.asList("service_uca", "service_hosted"),
                Collections.singletonList("HOSTED"),
                true,
                true
        );

        assertEquals(new LinkedHashSet<>(Arrays.asList(1, 2, 3, 4, 5)), readWireFieldIds(input));

        GetAccountsRequest output = roundTrip(input, GetAccountsRequest.CREATOR);
        assertEquals("com.google", output.accountType);
        assertEquals(Arrays.asList("service_uca", "service_hosted"), output.capabilities);
        assertEquals(Collections.singletonList("HOSTED"), output.features);
        assertTrue(output.includeRestrictedAccounts);
        assertTrue(output.includeTransientAccounts);

        GetAccountsRequest minimal = roundTrip(
                new GetAccountsRequest(null, Collections.emptyList(), null, false, true),
                GetAccountsRequest.CREATOR
        );
        assertNull(minimal.accountType);
        assertEquals(Collections.emptyList(), minimal.capabilities);
        assertNull(minimal.features);
        assertFalse(minimal.includeRestrictedAccounts);
        assertTrue(minimal.includeTransientAccounts);
        assertEquals(3, GetAccountsRequest.CREATOR.newArray(3).length);
    }

    @Test
    public void getTokenRequestRoundTripsAllFifteenFieldsAndRedactsOptions() {
        GoogleAccount account = new GoogleAccount("gaia-123", "com.google", "user@example.com");
        byte[] requestOptions = "sensitive-token-options".getBytes(StandardCharsets.UTF_8);
        Network network = ShadowNetwork.newInstance(42);

        GetTokenRequest input = new GetTokenRequest(
                account,
                "gaia-override-456",
                Arrays.asList("openid", "email"),
                Collections.singletonList("https://accounts.google.com"),
                Collections.singletonList("ac2dm"),
                Collections.singletonList("client-id-1"),
                2,
                "delegatee-user-789",
                true,
                requestOptions,
                "com.example.app",
                true,
                network,
                true,
                7
        );

        Set<Integer> expectedIds = new LinkedHashSet<>(Arrays.asList(
                1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15));
        assertEquals(expectedIds, readWireFieldIds(input));

        GetTokenRequest output = roundTrip(input, GetTokenRequest.CREATOR);
        assertEquals(account, output.account);
        assertEquals("gaia-override-456", output.obfuscatedGaiaId);
        assertEquals(Arrays.asList("openid", "email"), output.oauth2Scopes);
        assertEquals(Collections.singletonList("https://accounts.google.com"), output.webLoginUrls);
        assertEquals(Collections.singletonList("ac2dm"), output.clientLoginScopes);
        assertEquals(Collections.singletonList("client-id-1"), output.oauth2TokenIdScopes);
        assertEquals(2, output.delegationType);
        assertEquals("delegatee-user-789", output.delegateeUserId);
        assertTrue(output.handleNotification);
        assertArrayEquals(requestOptions, output.tokenRequestOptions);
        assertEquals("com.example.app", output.androidPackageName);
        assertTrue(output.suppressProgressScreen);
        assertNotNull(output.network);
        assertEquals(network.getNetworkHandle(), output.network.getNetworkHandle());
        assertTrue(output.useNewExceptions);
        assertEquals(7, output.clientVersion);

        String serializedString = output.toString();
        assertFalse(serializedString.contains("sensitive-token-options"));
        assertFalse(serializedString.contains(Arrays.toString(requestOptions)));

        GetTokenRequest minimal = roundTrip(
                new GetTokenRequest(null, null, null, null, null, null, 0, null,
                        false, null, null, false, null, false, 0),
                GetTokenRequest.CREATOR
        );
        assertNull(minimal.account);
        assertNull(minimal.obfuscatedGaiaId);
        assertNull(minimal.oauth2Scopes);
        assertNull(minimal.tokenRequestOptions);
        assertNull(minimal.network);
        assertFalse(minimal.useNewExceptions);
        assertEquals(0, minimal.delegationType);
        assertEquals(0, minimal.clientVersion);
        assertEquals(2, GetTokenRequest.CREATOR.newArray(2).length);
    }

    @Test
    public void getTokenResponseAndMetadataPreserveNullExpiryAndRedactToken() {
        List<String> scopes = Arrays.asList("openid", "profile");

        Oauth2TokenMetadata nullExpiry = new Oauth2TokenMetadata(null, scopes);
        assertFalse(readWireFieldIds(nullExpiry).contains(1));
        Oauth2TokenMetadata nullExpiryOut = roundTrip(nullExpiry, Oauth2TokenMetadata.CREATOR);
        assertNull("Null expirationTimeSecs must remain null, not 0L", nullExpiryOut.expirationTimeSecs);
        assertEquals(scopes, nullExpiryOut.scopes);

        Oauth2TokenMetadata zeroExpiry = new Oauth2TokenMetadata(0L, null);
        assertTrue(readWireFieldIds(zeroExpiry).contains(1));
        Oauth2TokenMetadata zeroExpiryOut = roundTrip(zeroExpiry, Oauth2TokenMetadata.CREATOR);
        assertEquals(Long.valueOf(0L), zeroExpiryOut.expirationTimeSecs);
        assertNull(zeroExpiryOut.scopes);

        Oauth2TokenMetadata validExpiry = new Oauth2TokenMetadata(1735000000L, scopes);
        GetTokenResponse response = new GetTokenResponse("ya29.super-secret-oauth-token", validExpiry);
        GetTokenResponse responseOut = roundTrip(response, GetTokenResponse.CREATOR);
        assertEquals("ya29.super-secret-oauth-token", responseOut.token);
        assertNotNull(responseOut.metadata);
        assertEquals(Long.valueOf(1735000000L), responseOut.metadata.expirationTimeSecs);
        assertEquals(scopes, responseOut.metadata.scopes);
        assertFalse(responseOut.toString().contains("ya29.super-secret-oauth-token"));

        GetTokenResponse nullResponse = roundTrip(new GetTokenResponse(null, null), GetTokenResponse.CREATOR);
        assertNull(nullResponse.token);
        assertNull(nullResponse.metadata);
        assertEquals(2, Oauth2TokenMetadata.CREATOR.newArray(2).length);
        assertEquals(2, GetTokenResponse.CREATOR.newArray(2).length);
    }

    @Test
    public void googleAccountRoundTripsToAccountAndEquality() {
        GoogleAccount first = new GoogleAccount("gaia-001", "com.google", "alice@example.com");
        GoogleAccount second = roundTrip(first, GoogleAccount.CREATOR);
        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
        assertEquals(new Account("alice@example.com", "com.google"), second.toAccount());

        assertNotEquals(first, new GoogleAccount("gaia-002", "com.google", "alice@example.com"));
        assertNull(new GoogleAccount("gaia-001", "com.google", null).toAccount());
        assertNull(new GoogleAccount("gaia-001", "com.google", "   ").toAccount());
        assertNull(new GoogleAccount("gaia-001", null, "alice@example.com").toAccount());
        assertNull(new GoogleAccount("gaia-001", "", "alice@example.com").toAccount());
        assertEquals(4, GoogleAccount.CREATOR.newArray(4).length);
    }

    @Test
    public void restrictionModelsAndResponsesRoundTripPopulatedAndNull() {
        GoogleAccount account = new GoogleAccount("gaia-77", "com.google", "bob@example.com");
        AppRestrictionState restricted = new AppRestrictionState(true, false);
        AppRestrictionState restrictedOut = roundTrip(restricted, AppRestrictionState.CREATOR);
        assertEquals(restricted, restrictedOut);
        assertEquals(restricted.hashCode(), restrictedOut.hashCode());
        assertTrue(restrictedOut.isAccountRestricted);
        assertFalse(restrictedOut.isAccountHidden);
        assertNotEquals(restricted, new AppRestrictionState(true, true));

        AccountWithAppRestrictionState withState = new AccountWithAppRestrictionState(account, restricted);
        AccountWithAppRestrictionState withStateOut = roundTrip(withState, AccountWithAppRestrictionState.CREATOR);
        assertEquals(withState, withStateOut);
        assertEquals(withState.hashCode(), withStateOut.hashCode());
        AccountWithAppRestrictionState withStateNull = roundTrip(
                new AccountWithAppRestrictionState(null, null),
                AccountWithAppRestrictionState.CREATOR
        );
        assertNull(withStateNull.googleAccount);
        assertNull(withStateNull.appRestrictionState);

        AppRestrictionInfo info = new AppRestrictionInfo("Title", "OK", null, null, null);
        AppRestriction restriction = roundTrip(new AppRestriction(restricted, info), AppRestriction.CREATOR);
        assertEquals(restricted, restriction.state);
        assertNotNull(restriction.info);
        assertEquals("Title", restriction.info.title);
        AppRestriction restrictionNoInfo = roundTrip(new AppRestriction(restricted, null), AppRestriction.CREATOR);
        assertEquals(restricted, restrictionNoInfo.state);
        assertNull(restrictionNoInfo.info);

        ErrorDetails errorDetails = roundTrip(new ErrorDetails(true, false), ErrorDetails.CREATOR);
        assertTrue(errorDetails.suppressNotifications);
        assertFalse(errorDetails.isNotificationPosted);

        FetchAppRestrictionRequest fetchReq = roundTrip(
                new FetchAppRestrictionRequest(account, "en-US"),
                FetchAppRestrictionRequest.CREATOR
        );
        assertEquals(account, fetchReq.account);
        assertEquals("en-US", fetchReq.languageTag);
        FetchAppRestrictionRequest fetchNull = roundTrip(
                new FetchAppRestrictionRequest(null, null),
                FetchAppRestrictionRequest.CREATOR
        );
        assertNull(fetchNull.account);
        assertNull(fetchNull.languageTag);

        HasCapabilitiesRequest capReq = roundTrip(
                new HasCapabilitiesRequest(account, Arrays.asList("cap_a", "cap_b")),
                HasCapabilitiesRequest.CREATOR
        );
        assertEquals(account, capReq.account);
        assertEquals(Arrays.asList("cap_a", "cap_b"), capReq.capabilities);
        HasCapabilitiesRequest capNull = roundTrip(
                new HasCapabilitiesRequest(null, null),
                HasCapabilitiesRequest.CREATOR
        );
        assertNull(capNull.account);
        assertNull(capNull.capabilities);

        GetAccountsResponse accountsResp = roundTrip(
                new GetAccountsResponse(
                        Collections.singletonList(account),
                        Collections.singletonList(withState)
                ),
                GetAccountsResponse.CREATOR
        );
        assertEquals(Collections.singletonList(account), accountsResp.visibleAccounts);
        assertEquals(Collections.singletonList(withState), accountsResp.accountsWithAppRestrictionState);
        GetAccountsResponse emptyAccountsResp = roundTrip(
                new GetAccountsResponse(null, null),
                GetAccountsResponse.CREATOR
        );
        assertNull(emptyAccountsResp.visibleAccounts);
        assertNull(emptyAccountsResp.accountsWithAppRestrictionState);

        assertEquals(2, AppRestrictionState.CREATOR.newArray(2).length);
        assertEquals(2, AccountWithAppRestrictionState.CREATOR.newArray(2).length);
        assertEquals(2, AppRestriction.CREATOR.newArray(2).length);
        assertEquals(2, ErrorDetails.CREATOR.newArray(2).length);
        assertEquals(2, FetchAppRestrictionRequest.CREATOR.newArray(2).length);
        assertEquals(2, HasCapabilitiesRequest.CREATOR.newArray(2).length);
        assertEquals(2, GetAccountsResponse.CREATOR.newArray(2).length);
    }
}
