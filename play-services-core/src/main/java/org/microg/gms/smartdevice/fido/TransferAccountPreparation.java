/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.smartdevice.fido;

import android.accounts.Account;
import android.content.Context;
import java.io.IOException;
import java.util.List;

/** Runs on the transfer IO worker, only after confirmation of the selected accounts. */
public final class TransferAccountPreparation {
    public interface Enroller {
        boolean enroll(Account account) throws Exception;
    }

    public static final class EnrollmentUnavailableException extends IOException {
        EnrollmentUnavailableException() { super("Account transfer enrollment unavailable"); }
    }

    public static void prepare(Context context, List<Account> accounts, Enroller enroller) throws Exception {
        try (EnrolledAccountSigner signer = new EnrolledAccountSigner(context)) {
            for (Account account : accounts) {
                if (signer.select(account) != null) continue;
                // select() releases the account lock before the network operation. The enrollment
                // protocol owns its own locking and publishes only server-accepted credentials.
                if (!enroller.enroll(account) || signer.select(account) == null) {
                    throw new EnrollmentUnavailableException();
                }
            }
        }
    }

    private TransferAccountPreparation() {}
}
