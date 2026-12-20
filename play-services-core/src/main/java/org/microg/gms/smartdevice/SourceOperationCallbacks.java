/* SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.smartdevice;

import com.google.android.gms.common.api.Status;
import com.google.android.gms.smartdevice.d2d.BootstrapAccount;
import com.google.android.gms.smartdevice.d2d.internal.ISourceDeviceCallbacks;
import java.util.List;

/** Adapter for a single modern start/stop operation; unexpected callbacks are programming errors. */
public abstract class SourceOperationCallbacks extends ISourceDeviceCallbacks.Stub {
    @Override public void onBootstrappableAccountsResult(Status status, List<BootstrapAccount> accounts) { throw new IllegalStateException("Unexpected account enumeration"); }
    @Override public void onStartDirectTransferResult(Status status) { throw new IllegalStateException("Unexpected start result"); }
    @Override public void onAbortDirectTransferResult(Status status) { throw new IllegalStateException("Unexpected stop result"); }
}
