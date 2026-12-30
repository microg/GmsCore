/*
 * SPDX-FileCopyrightText: 2022 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast.framework;

import com.google.android.gms.cast.LaunchOptions;
import com.google.android.gms.cast.framework.media.CastMediaOptions;

import org.microg.gms.common.PublicApi;
import org.microg.safeparcel.AutoSafeParcelable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@PublicApi
public class CastOptions extends AutoSafeParcelable {
    @Field(2)
    private String receiverApplicationId;
    @Field(value = 3, subClass = String.class)
    private List<String> supportedNamespaces = new ArrayList<>();
    @Field(4)
    private boolean stopReceiverApplicationWhenEndingSession;
    @Field(5)
    private LaunchOptions launchOptions = new LaunchOptions();
    @Field(6)
    private boolean resumeSavedSession = true;
    @Field(7)
    private CastMediaOptions castMediaOptions = new CastMediaOptions.Builder().build();
    @Field(8)
    private boolean enableReconnectionService = true;
    @Field(9)
    private double volumeDeltaBeforeIceCreamSandwich = 0.05;
    @Field(10)
    private boolean enableIpv6Support;
    @Field(11)
    private boolean outputSwitcherEnabled;
    @Field(12)
    private boolean isRemoteToLocalEnabled;
    @Field(value = 13, subClass = String.class)
    private List<String> routeDiscoveryReceiverApplicationIds = new ArrayList<>();
    @Field(14)
    private boolean sessionTransferEnabled = true;
    @Field(15)
    private int persistCastButtonEnabled;
    @Field(16)
    private boolean resumeSessionAfterTransferEnabled;
    @Field(17)
    private CastExperimentOptions castExperimentOptions;
    @Field(18)
    private CastFeatureVersions castFeatureVersions;

    public CastOptions() {
    }

    public String getReceiverApplicationId() {
        return receiverApplicationId != null ? receiverApplicationId : "";
    }

    public void setReceiverApplicationId(String receiverApplicationId) {
        this.receiverApplicationId = receiverApplicationId;
    }

    public List<String> getSupportedNamespaces() {
        return supportedNamespaces != null ? Collections.unmodifiableList(supportedNamespaces) : Collections.emptyList();
    }

    public boolean getStopReceiverApplicationWhenEndingSession() {
        return stopReceiverApplicationWhenEndingSession;
    }

    public LaunchOptions getLaunchOptions() {
        return launchOptions != null ? launchOptions : new LaunchOptions();
    }

    public boolean getResumeSavedSession() {
        return resumeSavedSession;
    }

    public CastMediaOptions getCastMediaOptions() {
        return castMediaOptions;
    }

    public boolean getEnableReconnectionService() {
        return enableReconnectionService;
    }

    public double getVolumeDeltaBeforeIceCreamSandwich() {
        return volumeDeltaBeforeIceCreamSandwich;
    }

    public boolean getEnableIpv6Support() {
        return enableIpv6Support;
    }

    public boolean isOutputSwitcherEnabled() {
        return outputSwitcherEnabled;
    }

    public boolean isRemoteToLocalEnabled() {
        return isRemoteToLocalEnabled;
    }

    public List<String> getRouteDiscoveryReceiverApplicationIds() {
        return routeDiscoveryReceiverApplicationIds != null
                ? Collections.unmodifiableList(routeDiscoveryReceiverApplicationIds)
                : Collections.emptyList();
    }

    public boolean isSessionTransferEnabled() {
        return sessionTransferEnabled;
    }

    public static final class Builder {
        private String receiverApplicationId = "";
        private List<String> supportedNamespaces = new ArrayList<>();
        private boolean stopReceiverApplicationWhenEndingSession = false;
        private LaunchOptions launchOptions = new LaunchOptions();
        private boolean resumeSavedSession = true;
        private CastMediaOptions castMediaOptions = new CastMediaOptions.Builder().build();
        private boolean enableReconnectionService = true;
        private double volumeDeltaBeforeIceCreamSandwich = 0.05;
        private boolean enableIpv6Support = false;
        private boolean outputSwitcherEnabled = false;
        private boolean isRemoteToLocalEnabled = false;
        private List<String> routeDiscoveryReceiverApplicationIds = new ArrayList<>();
        private boolean sessionTransferEnabled = true;
        private boolean resumeSessionAfterTransferEnabled = false;

        public Builder setReceiverApplicationId(String receiverApplicationId) {
            this.receiverApplicationId = receiverApplicationId;
            return this;
        }

        public Builder setSupportedNamespaces(List<String> supportedNamespaces) {
            this.supportedNamespaces = supportedNamespaces != null ? new ArrayList<>(supportedNamespaces) : new ArrayList<>();
            return this;
        }

        public Builder setStopReceiverApplicationWhenEndingSession(boolean stopReceiverApplicationWhenEndingSession) {
            this.stopReceiverApplicationWhenEndingSession = stopReceiverApplicationWhenEndingSession;
            return this;
        }

        public Builder setLaunchOptions(LaunchOptions launchOptions) {
            this.launchOptions = launchOptions != null ? launchOptions : new LaunchOptions();
            return this;
        }

        public Builder setResumeSavedSession(boolean resumeSavedSession) {
            this.resumeSavedSession = resumeSavedSession;
            return this;
        }

        public Builder setCastMediaOptions(CastMediaOptions castMediaOptions) {
            this.castMediaOptions = castMediaOptions;
            return this;
        }

        public Builder setEnableReconnectionService(boolean enableReconnectionService) {
            this.enableReconnectionService = enableReconnectionService;
            return this;
        }

        public Builder setVolumeDeltaBeforeIceCreamSandwich(double volumeDelta) {
            if (volumeDelta <= 0.0 || volumeDelta > 0.5) {
                throw new IllegalArgumentException("volumeDelta must be > 0 and <= 0.5");
            }
            this.volumeDeltaBeforeIceCreamSandwich = volumeDelta;
            return this;
        }

        public Builder setEnableIpv6Support(boolean enableIpv6Support) {
            this.enableIpv6Support = enableIpv6Support;
            return this;
        }

        public Builder setOutputSwitcherEnabled(boolean outputSwitcherEnabled) {
            this.outputSwitcherEnabled = outputSwitcherEnabled;
            return this;
        }

        public Builder setRemoteToLocalEnabled(boolean remoteToLocalEnabled) {
            this.isRemoteToLocalEnabled = remoteToLocalEnabled;
            return this;
        }

        public Builder setRouteDiscoveryReceiverApplicationIds(List<String> appIds) {
            this.routeDiscoveryReceiverApplicationIds = appIds != null ? new ArrayList<>(appIds) : new ArrayList<>();
            return this;
        }

        public Builder setSessionTransferEnabled(boolean sessionTransferEnabled) {
            this.sessionTransferEnabled = sessionTransferEnabled;
            return this;
        }

        public Builder setResumeSessionAfterTransferEnabled(boolean enabled) {
            this.resumeSessionAfterTransferEnabled = enabled;
            return this;
        }

        public CastOptions build() {
            CastOptions opts = new CastOptions();
            opts.receiverApplicationId = this.receiverApplicationId != null ? this.receiverApplicationId : "";
            opts.supportedNamespaces = new ArrayList<>(this.supportedNamespaces);
            opts.stopReceiverApplicationWhenEndingSession = this.stopReceiverApplicationWhenEndingSession;
            opts.launchOptions = this.launchOptions;
            opts.resumeSavedSession = this.resumeSavedSession;
            opts.castMediaOptions = this.castMediaOptions;
            opts.enableReconnectionService = this.enableReconnectionService;
            opts.volumeDeltaBeforeIceCreamSandwich = this.volumeDeltaBeforeIceCreamSandwich;
            opts.enableIpv6Support = this.enableIpv6Support;
            opts.outputSwitcherEnabled = this.outputSwitcherEnabled;
            opts.isRemoteToLocalEnabled = this.isRemoteToLocalEnabled;
            opts.routeDiscoveryReceiverApplicationIds = new ArrayList<>(this.routeDiscoveryReceiverApplicationIds);
            opts.sessionTransferEnabled = this.sessionTransferEnabled;
            opts.resumeSessionAfterTransferEnabled = this.resumeSessionAfterTransferEnabled;
            return opts;
        }
    }

    public static final Creator<CastOptions> CREATOR = new AutoCreator<>(CastOptions.class);
}
