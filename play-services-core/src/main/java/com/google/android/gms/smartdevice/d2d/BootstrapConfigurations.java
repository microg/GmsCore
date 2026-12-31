/* SPDX-License-Identifier: Apache-2.0 */
package com.google.android.gms.smartdevice.d2d;

import android.os.Bundle;

import java.util.List;
import org.microg.safeparcel.AutoSafeParcelable;
import org.microg.safeparcel.SafeParceled;

/** Caller-supplied transfer options. hasUserConfirmed is not trusted authorization or user verification. */
public class BootstrapConfigurations extends AutoSafeParcelable {
    @SafeParceled(2)
    public String wifiNetworkSsid;
    @SafeParceled(3)
    public String wifiNetworkPassword;
    @SafeParceled(4)
    public String wifiNetworkSecurity;
    @SafeParceled(5)
    public boolean isLockScreenShown;
    @SafeParceled(value = 6, subClass = BootstrapAccount.class)
    public List<BootstrapAccount> bootstrapAccounts;
    @SafeParceled(7)
    public Bundle extraParameters;
    @SafeParceled(8)
    public boolean hasUserConfirmed;
    @SafeParceled(9)
    public boolean supportsUnencryptedCommunication;
    @SafeParceled(10)
    public int maxPacketSize;
    @SafeParceled(11)
    public long optionFlags;
    @SafeParceled(12)
    public long optionFlagSetIndicators;
    @SafeParceled(14)
    public boolean nearbyDirectTransfer;
    @SafeParceled(15)
    public boolean targetNearbyDirectTransfer;
    @SafeParceled(16)
    public boolean hideSkipAccount;
    @SafeParceled(17)
    public boolean accountPickerEnabled;
    @SafeParceled(20)
    public boolean unicornChallengeDeduplicationEnabled;

    public BootstrapConfigurations() {
    }

    public static final Creator<BootstrapConfigurations> CREATOR = new AutoCreator<BootstrapConfigurations>(BootstrapConfigurations.class);
}
