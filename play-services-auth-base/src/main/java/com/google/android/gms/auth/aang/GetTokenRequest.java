/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.auth.aang;

import android.net.Network;
import android.os.Parcel;

import androidx.annotation.NonNull;

import com.google.android.gms.common.internal.safeparcel.AbstractSafeParcelable;
import com.google.android.gms.common.internal.safeparcel.SafeParcelable;
import com.google.android.gms.common.internal.safeparcel.SafeParcelableCreatorAndWriter;

import org.microg.gms.common.Hide;
import org.microg.gms.utils.ToStringHelper;

import java.util.List;

@Hide
@SafeParcelable.Class
public class GetTokenRequest extends AbstractSafeParcelable {
    @Field(1)
    public final GoogleAccount account;

    @Field(2)
    public final String obfuscatedGaiaId;

    @Field(3)
    public final List<String> oauth2Scopes;

    @Field(4)
    public final List<String> webLoginUrls;

    @Field(5)
    public final List<String> clientLoginScopes;

    @Field(6)
    public final List<String> oauth2TokenIdScopes;

    @Field(7)
    public final int delegationType;

    @Field(8)
    public final String delegateeUserId;

    @Field(9)
    public final boolean handleNotification;

    @Field(10)
    public final byte[] tokenRequestOptions;

    @Field(11)
    public final String androidPackageName;

    @Field(12)
    public final boolean suppressProgressScreen;

    @Field(13)
    public final Network network;

    @Field(14)
    public final boolean useNewExceptions;

    @Field(15)
    public final int clientVersion;

    @Constructor
    public GetTokenRequest(
            @Param(1) GoogleAccount account,
            @Param(2) String obfuscatedGaiaId,
            @Param(3) List<String> oauth2Scopes,
            @Param(4) List<String> webLoginUrls,
            @Param(5) List<String> clientLoginScopes,
            @Param(6) List<String> oauth2TokenIdScopes,
            @Param(7) int delegationType,
            @Param(8) String delegateeUserId,
            @Param(9) boolean handleNotification,
            @Param(10) byte[] tokenRequestOptions,
            @Param(11) String androidPackageName,
            @Param(12) boolean suppressProgressScreen,
            @Param(13) Network network,
            @Param(14) boolean useNewExceptions,
            @Param(15) int clientVersion) {
        this.account = account;
        this.obfuscatedGaiaId = obfuscatedGaiaId;
        this.oauth2Scopes = oauth2Scopes;
        this.webLoginUrls = webLoginUrls;
        this.clientLoginScopes = clientLoginScopes;
        this.oauth2TokenIdScopes = oauth2TokenIdScopes;
        this.delegationType = delegationType;
        this.delegateeUserId = delegateeUserId;
        this.handleNotification = handleNotification;
        this.tokenRequestOptions = tokenRequestOptions;
        this.androidPackageName = androidPackageName;
        this.suppressProgressScreen = suppressProgressScreen;
        this.network = network;
        this.useNewExceptions = useNewExceptions;
        this.clientVersion = clientVersion;
    }

    @NonNull
    @Override
    public String toString() {
        return ToStringHelper.name("GetTokenRequest")
                .field("account", account)
                .field("obfuscatedGaiaId", obfuscatedGaiaId)
                .field("oauth2Scopes", oauth2Scopes)
                .field("webLoginUrls", webLoginUrls)
                .field("clientLoginScopes", clientLoginScopes)
                .field("oauth2TokenIdScopes", oauth2TokenIdScopes)
                .field("delegationType", delegationType)
                .field("delegateeUserId", delegateeUserId)
                .field("handleNotification", handleNotification)
                .field("hasTokenRequestOptions", tokenRequestOptions != null)
                .field("androidPackageName", androidPackageName)
                .field("suppressProgressScreen", suppressProgressScreen)
                .field("network", network)
                .field("useNewExceptions", useNewExceptions)
                .field("clientVersion", clientVersion)
                .end();
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }

    public static final SafeParcelableCreatorAndWriter<GetTokenRequest> CREATOR = findCreator(GetTokenRequest.class);
}
