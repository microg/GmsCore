/* SPDX-License-Identifier: Apache-2.0 */
package com.google.android.gms.smartdevice.d2d;

import org.microg.safeparcel.AutoSafeParcelable;
import org.microg.safeparcel.SafeParceled;

/** SafeParcelable wire contract for source-device account transfer. */
public class AccountTransferResult extends AutoSafeParcelable {
    @SafeParceled(2)
    public BootstrapAccount account;
    @SafeParceled(3)
    public int result;
    @SafeParceled(4)
    public int lockscreenAuthType;

    public AccountTransferResult() {
    }

    public AccountTransferResult(BootstrapAccount account, int result, int lockscreenAuthType) {
        this.account = account;
        this.result = result;
        this.lockscreenAuthType = lockscreenAuthType;
    }

    public static final Creator<AccountTransferResult> CREATOR = new AutoCreator<AccountTransferResult>(AccountTransferResult.class);
}
