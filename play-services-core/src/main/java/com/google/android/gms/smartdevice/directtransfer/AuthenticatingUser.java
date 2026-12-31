/* SPDX-License-Identifier: Apache-2.0 */
package com.google.android.gms.smartdevice.directtransfer;

import org.microg.safeparcel.AutoSafeParcelable;
import org.microg.safeparcel.SafeParceled;

/** Wire equivalent of d2d.AuthenticatingUser; an identity hint, not proof of authentication. */
public class AuthenticatingUser extends AutoSafeParcelable {
    @SafeParceled(2) public String obfuscatedGaiaId;
    public String getObfuscatedGaiaId() { return obfuscatedGaiaId; }
    public static final Creator<AuthenticatingUser> CREATOR = new AutoCreator<>(AuthenticatingUser.class);
}
