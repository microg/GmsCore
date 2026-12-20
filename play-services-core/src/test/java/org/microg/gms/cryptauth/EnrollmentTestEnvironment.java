package org.microg.gms.cryptauth;

import org.robolectric.RuntimeEnvironment;

/** Repository-side test factory; the JVM protocol harness provides its own. */
final class EnrollmentTestEnvironment {
    static EnrollmentStore createStore() {
        return new EnrollmentStore(RuntimeEnvironment.getApplication());
    }
    private EnrollmentTestEnvironment() {}
}
