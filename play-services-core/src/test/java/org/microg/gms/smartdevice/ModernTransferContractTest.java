package org.microg.gms.smartdevice;

import android.os.BadParcelableException;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import com.google.android.gms.common.api.ApiMetadata;
import com.google.android.gms.smartdevice.d2d.internal.IDirectTransferListener;
import com.google.android.gms.smartdevice.directtransfer.DirectTransferConfigurations;
import com.google.android.gms.smartdevice.directtransfer.AccountPickerOptions;
import com.google.android.gms.smartdevice.directtransfer.internal.IDirectTransferCallback;
import com.google.android.gms.smartdevice.directtransfer.internal.ISourceDirectTransferService;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28, manifest=Config.NONE)
public class ModernTransferContractTest {
    @Test public void preservesVerificationAndAccountPickerPolicies() {
        DirectTransferConfigurations config = new DirectTransferConfigurations();
        config.userVerificationPreference = 1;
        config.accountPickerEnabled = true;
        config.accountPickerOptions = new AccountPickerOptions();
        config.accountPickerOptions.kidsOnboardingEnforced = true;
        Parcel parcel = Parcel.obtain();
        try {
            config.writeToParcel(parcel, 0); parcel.setDataPosition(0);
            DirectTransferConfigurations restored = DirectTransferConfigurations.CREATOR.createFromParcel(parcel);
            assertEquals(1, restored.userVerificationPreference);
            assertTrue(restored.accountPickerEnabled);
            assertTrue(restored.accountPickerOptions.kidsOnboardingEnforced);
            assertTrue(restored.accountPickerOptions.skipButtonVisible);
        } finally { parcel.recycle(); }
    }

    /** Stock gqnb reads an optional ApiMetadata after the arguments of start and stop, then enforces no trailing data. */
    @Test public void acceptsOptionalTrailingApiMetadataOnStartAndStopOnly() throws Exception {
        Recorder service = new Recorder();
        for (boolean metadata : new boolean[]{false, true}) {
            transact(service, ISourceDirectTransferService.Stub.TRANSACTION_start, start(), metadata, false);
            transact(service, ISourceDirectTransferService.Stub.TRANSACTION_stop, stop(), metadata, false);
        }
        assertEquals(2, service.starts);
        assertEquals(2, service.stops);
        for (int code : new int[]{ISourceDirectTransferService.Stub.TRANSACTION_start, ISourceDirectTransferService.Stub.TRANSACTION_stop}) {
            try {
                transact(service, code, code == ISourceDirectTransferService.Stub.TRANSACTION_start ? start() : stop(), true, true);
                fail("Data after ApiMetadata must be rejected");
            } catch (BadParcelableException expected) {
            }
        }
        assertEquals(2, service.starts);
        assertEquals(2, service.stops);
    }

    private static Parcel start() {
        Parcel data = Parcel.obtain();
        data.writeInterfaceToken(ISourceDirectTransferService.Stub.DESCRIPTOR);
        data.writeStrongBinder(null);
        data.writeInt(1);
        new DirectTransferConfigurations().writeToParcel(data, 0);
        data.writeTypedArray(new ParcelFileDescriptor[0], 0);
        data.writeStrongBinder(null);
        return data;
    }

    private static Parcel stop() {
        Parcel data = Parcel.obtain();
        data.writeInterfaceToken(ISourceDirectTransferService.Stub.DESCRIPTOR);
        data.writeStrongBinder(null);
        return data;
    }

    private static void transact(Recorder service, int code, Parcel data, boolean metadata, boolean trailing) throws Exception {
        try {
            if (metadata) {
                data.writeInt(1);
                ApiMetadata.DEFAULT.writeToParcel(data, 0);
            }
            if (trailing) data.writeInt(7);
            data.setDataPosition(0);
            service.call(code, data, null, IBinder.FLAG_ONEWAY);
        } finally { data.recycle(); }
    }

    private static final class Recorder extends ISourceDirectTransferService.Stub {
        int starts, stops;
        @Override public void start(IDirectTransferCallback callback, DirectTransferConfigurations configurations,
                                    ParcelFileDescriptor[] pipes, IDirectTransferListener listener) { starts++; }
        @Override public void stop(IDirectTransferCallback callback) { stops++; }
        boolean call(int code, Parcel data, Parcel reply, int flags) throws Exception { return onTransact(code, data, reply, flags); }
    }
}
