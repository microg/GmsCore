/* SPDX-License-Identifier: Apache-2.0 */
package com.google.android.gms.smartdevice.directtransfer;

import java.util.List;
import org.microg.safeparcel.AutoSafeParcelable;
import org.microg.safeparcel.SafeParceled;
import com.google.android.gms.smartdevice.d2d.BootstrapAccount;

/** Wire configuration. Caller-supplied verification preferences do not authorize bypassing verification. */
public class DirectTransferConfigurations extends AutoSafeParcelable {
    @SafeParceled(1) public String confirmationBodyText;
    @SafeParceled(2) public String confirmationBodyText3p;
    @SafeParceled(3) public String confirmationTitle;
    @SafeParceled(4) public String deviceIcon;
    @SafeParceled(5) public String theme;
    @SafeParceled(6) public boolean accountPickerEnabled;
    @SafeParceled(7) public AccountPickerOptions accountPickerOptions;
    @SafeParceled(8) public String transitionTitle;
    @SafeParceled(9) public String transitionDescription;
    @SafeParceled(10) public AuthenticatingUser authenticatingUser;
    @SafeParceled(value = 11, subClass = BootstrapAccount.class) public List<BootstrapAccount> bootstrapAccounts;
    @SafeParceled(12) public int userVerificationPreference;

    public @interface UserVerificationPreference {
        int DEFAULT = 0;
        int SKIP_CONFIRMATION_AND_UV = 1;
    }

    public String getConfirmationBodyText() { return confirmationBodyText; }
    public String getConfirmationBodyText3p() { return confirmationBodyText3p; }
    public String getConfirmationTitle() { return confirmationTitle; }
    public String getDeviceIcon() { return deviceIcon; }
    public String getTheme() { return theme; }
    public boolean isAccountPickerEnabled() { return accountPickerEnabled; }
    public AccountPickerOptions getAccountPickerOptions() { return accountPickerOptions; }
    public String getTransitionTitle() { return transitionTitle; }
    public String getTransitionDescription() { return transitionDescription; }
    public AuthenticatingUser getAuthenticatingUser() { return authenticatingUser; }
    public List<BootstrapAccount> getBootstrapAccounts() { return bootstrapAccounts; }
    public int getUserVerificationPreference() { return userVerificationPreference; }

    public static final Creator<DirectTransferConfigurations> CREATOR = new AutoCreator<>(DirectTransferConfigurations.class);
}
