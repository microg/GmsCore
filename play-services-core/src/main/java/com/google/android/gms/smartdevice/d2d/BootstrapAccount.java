/* SPDX-License-Identifier: Apache-2.0 */
package com.google.android.gms.smartdevice.d2d;

import org.microg.safeparcel.AutoSafeParcelable;
import org.microg.safeparcel.SafeParceled;

/** SafeParcelable wire contract for source-device account transfer. */
public class BootstrapAccount extends AutoSafeParcelable {
    @SafeParceled(2)
    public String name;
    @SafeParceled(3)
    public String type;
    @SafeParceled(4)
    public boolean isManaged;
    @SafeParceled(5)
    public String parentId;
    @SafeParceled(6)
    public boolean isSupervised;

    public BootstrapAccount() {
    }

    public BootstrapAccount(String name, String type) {
        this.name = name;
        this.type = type;
    }

    public static final Creator<BootstrapAccount> CREATOR = new AutoCreator<BootstrapAccount>(BootstrapAccount.class);
}
