/*
 * Copyright (C) 2013-2017 microG Project Team
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.microg.gms.wearable;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.IntentFilter;
import android.os.RemoteException;
import android.util.Log;

import androidx.core.content.ContextCompat;

import com.google.android.gms.common.Feature;
import com.google.android.gms.common.api.CommonStatusCodes;
import com.google.android.gms.common.internal.ConnectionInfo;
import com.google.android.gms.common.internal.GetServiceRequest;
import com.google.android.gms.common.internal.IGmsCallbacks;

import org.microg.gms.BaseService;
import org.microg.gms.common.GmsService;
import org.microg.gms.common.PackageUtils;

public class WearableService extends BaseService {

    public static final Feature[] FEATURES = new Feature[]{
            new Feature("app_client", 4L),
            new Feature("carrier_auth", 1L),
            new Feature("wear3_oem_companion", 1L),
            new Feature("wear_await_data_sync_complete", 1L),
            new Feature("wear_backup_restore", 8L),
            new Feature("wear_consent", 2L),
            new Feature("wear_consent_recordoptin", 1L),
            new Feature("wear_consent_recordoptin_swaadl", 1L),
            new Feature("wear_consent_supervised", 2L),
            new Feature("wear_get_phone_switching_feature_status", 1L),
            new Feature("wear_fast_pair_account_key_sync", 1L),
            new Feature("wear_fast_pair_get_account_keys", 1L),
            new Feature("wear_fast_pair_get_account_key_by_account", 1L),
            new Feature("wear_flush_batched_data", 1L),
            new Feature("wear_get_related_configs", 1L),
            new Feature("wear_get_node_id", 1L),
            new Feature("wear_logging_service", 2L),
            new Feature("wear_retry_connection", 1L),
            new Feature("wear_set_cloud_sync_setting_by_node", 1L),
            new Feature("wear_first_party_consents", 2L),
            new Feature("wear_update_config", 1L),
            new Feature("wear_update_connection_retry_strategy", 1L),
            new Feature("wear_update_delay_config", 1L),
            new Feature("wearable_services", 1L),
            new Feature("wear_cancel_migration", 1L),
            new Feature("wear_customizable_screens", 2L),
            new Feature("wear_wifi_immediate_connect", 1L),
            new Feature("wear_get_node_active_network_metered", 1L),
            new Feature("wear_consents_per_watch", 3L),
            new Feature("wear_material3_experience", 1L),
            new Feature("wear_offload_connection", 1L),
            new Feature("wear_get_local_capabilities", 1L),
            new Feature("wear_notify_channel_flushed", 1L)
    };

    private static volatile WearableImpl activeInstance;
    private WearableImpl wearable;
    private WearableBluetoothReceiver bluetoothReceiver;

    public WearableService() {
        super("GmsWearSvc", GmsService.WEAR);
    }

    public static WearableImpl getActiveWearable() {
        return activeInstance;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ConfigurationDatabaseHelper configurationDatabaseHelper = new ConfigurationDatabaseHelper(getApplicationContext());
        NodeDatabaseHelper nodeDatabaseHelper = new NodeDatabaseHelper(getApplicationContext());
        wearable = new WearableImpl(getApplicationContext(), nodeDatabaseHelper, configurationDatabaseHelper);
        activeInstance = wearable;
        bluetoothReceiver = new WearableBluetoothReceiver();
        IntentFilter btFilter = new IntentFilter();
        btFilter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        btFilter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        ContextCompat.registerReceiver(this, bluetoothReceiver, btFilter, ContextCompat.RECEIVER_NOT_EXPORTED);
        wearable.startSavedConnections();
    }

    @Override
    public void onDestroy() {
        if (bluetoothReceiver != null) {
            try {
                unregisterReceiver(bluetoothReceiver);
            } catch (IllegalArgumentException e) {
                Log.w("GmsWearSvc", "Bluetooth receiver was not registered", e);
            }
            bluetoothReceiver = null;
        }
        if (activeInstance == wearable) {
            activeInstance = null;
        }
        if (wearable != null) {
            wearable.stop();
        }
        super.onDestroy();
    }

    @Override
    public void handleServiceRequest(IGmsCallbacks callback, GetServiceRequest request, GmsService service) throws RemoteException {
        String callingPackage = PackageUtils.getAndCheckCallingPackage(this, request != null ? request.packageName : null);
        if (callingPackage == null && request != null) {
            callingPackage = request.packageName;
        }
        if (callingPackage == null) {
            callingPackage = getPackageName();
        }
        ConnectionInfo connectionInfo = new ConnectionInfo();
        connectionInfo.features = FEATURES;
        callback.onPostInitCompleteWithConnectionInfo(
                CommonStatusCodes.SUCCESS,
                new WearableServiceImpl(this, wearable, callingPackage),
                connectionInfo
        );
    }
}
