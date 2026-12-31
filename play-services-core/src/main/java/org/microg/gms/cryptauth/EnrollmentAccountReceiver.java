package org.microg.gms.cryptauth;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import org.microg.gms.auth.AuthConstants;
import java.util.UUID;

/** Deletes local enrollment credentials after Android confirms account removal. */
public final class EnrollmentAccountReceiver extends BroadcastReceiver {
    public static final String GENERATION_USERDATA = "cryptauth_enrollment_generation";

    /** A fresh value on each add distinguishes same-name re-adds without storing credentials. */
    public static String newGeneration() {
        return UUID.randomUUID().toString();
    }
    @Override public void onReceive(Context context, Intent intent) {
        if (!AccountManager.ACTION_ACCOUNT_REMOVED.equals(intent.getAction())) return;
        String name = intent.getStringExtra(AccountManager.KEY_ACCOUNT_NAME);
        String type = intent.getStringExtra(AccountManager.KEY_ACCOUNT_TYPE);
        if (name == null || type == null) return;
        if (!AuthConstants.DEFAULT_ACCOUNT_TYPE.equals(type) && !AuthConstants.WORK_ACCOUNT_TYPE.equals(type)) return;
        PendingResult pending = goAsync();
        Context applicationContext = context.getApplicationContext();
        new Thread(() -> {
            EnrollmentStore store = new EnrollmentStore(applicationContext);
            try {
                String accountId = type + ":" + name;
                try (EnrollmentStore.AccountLock ignored = store.lockAccount(accountId)) {
                    // Enrollment writes hold this lock, so a same-name re-add cannot enroll after this lookup.
                    Account account = null;
                    for (Account candidate : AccountManager.get(applicationContext).getAccountsByType(type)) {
                        if (name.equals(candidate.name)) { account = candidate; break; }
                    }
                    String generation = account == null ? null : AccountManager.get(applicationContext).getUserData(account, GENERATION_USERDATA);
                    if (generation == null || !generation.equals(store.getGeneration(accountId))) {
                        store.removeAccount(accountId);
                        store.removeAccount(name); // Pre-typed-store state.
                    }
                }
            } catch (java.io.IOException e) {
                android.util.Log.w("EnrollmentAccount", "Unable to erase removed account enrollment");
            } finally {
                store.close();
                pending.finish();
            }
        }, "CryptAuthAccountRemoval").start();
    }
}
