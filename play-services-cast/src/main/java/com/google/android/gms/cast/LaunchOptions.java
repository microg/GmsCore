/*
 * SPDX-FileCopyrightText: 2015 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 * Notice: Portions of this file are reproduced from work created and shared by Google and used
 *         according to terms described in the Creative Commons 4.0 Attribution License.
 *         See https://developers.google.com/readme/policies for details.
 */

package com.google.android.gms.cast;

import androidx.annotation.NonNull;
import com.google.android.gms.common.api.GoogleApiClient;
import org.microg.gms.utils.ToStringHelper;
import org.microg.safeparcel.AutoSafeParcelable;

import java.util.Locale;
import java.util.Objects;

/**
 * An object that holds options that affect how a receiver application is launched. See
 * {@link Cast.CastApi#launchApplication(GoogleApiClient, String, LaunchOptions)}.
 */
public class LaunchOptions extends AutoSafeParcelable {
    @Field(2)
    private boolean relaunchIfRunning = false;
    @Field(3)
    private String language;
    @Field(4)
    private boolean androidReceiverCompatible = false;
    @Field(5)
    private CredentialsData credentialsData = null;

    public LaunchOptions() {
        Locale locale = Locale.getDefault();
        StringBuilder sb = new StringBuilder(locale.getLanguage());
        if (!locale.getCountry().isEmpty()) {
            sb.append("-").append(locale.getCountry());
        }
        if (!locale.getVariant().isEmpty()) {
            sb.append("-").append(locale.getVariant());
        }
        language = sb.toString();
    }

    public LaunchOptions(boolean relaunchIfRunning, String language, boolean androidReceiverCompatible, CredentialsData credentialsData) {
        this.relaunchIfRunning = relaunchIfRunning;
        this.language = language;
        this.androidReceiverCompatible = androidReceiverCompatible;
        this.credentialsData = credentialsData;
    }

    public boolean getAndroidReceiverCompatible() {
        return androidReceiverCompatible;
    }

    public void setAndroidReceiverCompatible(boolean androidReceiverCompatible) {
        this.androidReceiverCompatible = androidReceiverCompatible;
    }

    public CredentialsData getCredentialsData() {
        return credentialsData;
    }

    public String getLanguage() {
        return language;
    }

    public boolean getRelaunchIfRunning() {
        return relaunchIfRunning;
    }

    public void setLanguage(String language) {
        this.language = language;
    }

    public void setRelaunchIfRunning(boolean relaunchIfRunning) {
        this.relaunchIfRunning = relaunchIfRunning;
    }

    public static final class Builder {
        private final LaunchOptions options;

        public Builder() {
            this.options = new LaunchOptions();
        }

        public Builder(LaunchOptions launchOptions) {
            this.options = new LaunchOptions(
                    launchOptions.getRelaunchIfRunning(),
                    launchOptions.getLanguage(),
                    launchOptions.getAndroidReceiverCompatible(),
                    launchOptions.getCredentialsData()
            );
        }

        public Builder setRelaunchIfRunning(boolean relaunchIfRunning) {
            options.setRelaunchIfRunning(relaunchIfRunning);
            return this;
        }

        public Builder setLocale(Locale locale) {
            options.setLanguage(CastMediaControlIntent.languageTagForLocale(locale));
            return this;
        }

        public Builder setAndroidReceiverCompatible(boolean compatible) {
            options.setAndroidReceiverCompatible(compatible);
            return this;
        }

        public Builder setCredentialsData(CredentialsData credentialsData) {
            options.credentialsData = credentialsData;
            return this;
        }

        public LaunchOptions build() {
            return options;
        }
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof LaunchOptions)) return false;
        LaunchOptions other = (LaunchOptions) obj;
        return relaunchIfRunning == other.relaunchIfRunning
                && Objects.equals(language, other.language)
                && androidReceiverCompatible == other.androidReceiverCompatible
                && Objects.equals(credentialsData, other.credentialsData);
    }

    @Override
    public int hashCode() {
        return Objects.hash(relaunchIfRunning, language, androidReceiverCompatible, credentialsData);
    }

    @NonNull
    @Override
    public String toString() {
        return ToStringHelper.name("LaunchOptions")
                .field("relaunchIfRunning", relaunchIfRunning)
                .field("language", language)
                .field("androidReceiverCompatible", androidReceiverCompatible)
                .end();
    }

    public static final Creator<LaunchOptions> CREATOR = new AutoCreator<>(LaunchOptions.class);
}
