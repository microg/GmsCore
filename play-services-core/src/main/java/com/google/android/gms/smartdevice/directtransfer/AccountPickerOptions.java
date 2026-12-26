/* SPDX-License-Identifier: Apache-2.0 */
package com.google.android.gms.smartdevice.directtransfer;

import org.microg.safeparcel.AutoSafeParcelable;
import org.microg.safeparcel.SafeParceled;

/** All account-selection policy fields are retained, including unsupported policy requests. */
public class AccountPickerOptions extends AutoSafeParcelable {
    @SafeParceled(2) public String title;
    @SafeParceled(3) public String description;
    @SafeParceled(4) public boolean skipButtonVisible = true;
    @SafeParceled(5) public boolean multiSelectEnabled;
    @SafeParceled(6) public boolean supervisedAccountsSupported;
    @SafeParceled(7) public boolean corpAccountsSupported;
    @SafeParceled(8) public boolean kidsOnboardingEnforced;

    public String getTitle() { return title; }
    public String getDescription() { return description; }
    public boolean isSkipButtonVisible() { return skipButtonVisible; }
    public boolean isMultiSelectEnabled() { return multiSelectEnabled; }
    public boolean areSupervisedAccountsSupported() { return supervisedAccountsSupported; }
    public boolean areCorpAccountsSupported() { return corpAccountsSupported; }
    public boolean isKidsOnboardingEnforced() { return kidsOnboardingEnforced; }

    public static final Creator<AccountPickerOptions> CREATOR = new AutoCreator<>(AccountPickerOptions.class);
}
