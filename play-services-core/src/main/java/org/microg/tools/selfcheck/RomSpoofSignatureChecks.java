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

package org.microg.tools.selfcheck;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;

import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.google.android.gms.R;

import org.microg.gms.common.Constants;
import org.microg.gms.common.PackageUtils;
import org.microg.signature.fake.SystemQueryLog;

import static android.content.pm.PackageManager.PERMISSION_GRANTED;
import static android.os.Build.MANUFACTURER;
import static android.os.Build.VERSION.SDK_INT;
import static org.microg.gms.common.Constants.GMS_PACKAGE_SIGNATURE_SHA1;
import static org.microg.tools.selfcheck.SelfCheckGroup.Result.Negative;
import static org.microg.tools.selfcheck.SelfCheckGroup.Result.Positive;
import static org.microg.tools.selfcheck.SelfCheckGroup.Result.Unknown;

public class RomSpoofSignatureChecks implements SelfCheckGroup {

    public static final String FAKE_SIGNATURE_PERMISSION = "android.permission.FAKE_PACKAGE_SIGNATURE";
    private static final String HUAWEI_SIGNATURE_SERVICE_ACTION = "com.huawei.signature.diff";

    @Override
    public String getGroupName(Context context) {
        return context.getString(R.string.self_check_cat_fake_sig);
    }

    @Override
    public void doChecks(Context context, ResultCollector collector) {
        boolean spoofsSignature = addSystemSpoofsSignature(context, collector);
        addSystemQueriesHuaweiSignatureService(context, collector, spoofsSignature);
    }

    private void addSystemQueriesHuaweiSignatureService(Context context, ResultCollector collector, boolean spoofsSignature) {
        if (SDK_INT < 24 || !"HUAWEI".equalsIgnoreCase(MANUFACTURER)) return;
        Intent intent = new Intent(HUAWEI_SIGNATURE_SERVICE_ACTION).setPackage(context.getPackageName());
        if (context.getPackageManager().queryIntentServices(intent, 0).isEmpty()) return;
        boolean queried = SystemQueryLog.wasQueriedSinceBoot(context);
        if (!queried && spoofsSignature) {
            collector.addResult(
                    context.getString(R.string.self_check_name_huawei_signature_service),
                    Unknown,
                    context.getString(R.string.self_check_resolution_huawei_signature_service_not_recorded)
            );
            return;
        }
        collector.addResult(
                context.getString(R.string.self_check_name_huawei_signature_service),
                queried ? Positive : Negative,
                context.getString(R.string.self_check_resolution_huawei_signature_service)
        );
    }

    private boolean addSystemSpoofsSignature(Context context, ResultCollector collector) {
        boolean knowsPermission = true;
        try {
            context.getPackageManager().getPermissionInfo(FAKE_SIGNATURE_PERMISSION, 0);
        } catch (PackageManager.NameNotFoundException e) {
            knowsPermission = false;
        }
        boolean grantsPermission = false;
        if (knowsPermission) {
            grantsPermission = ContextCompat.checkSelfPermission(context, FAKE_SIGNATURE_PERMISSION) == PERMISSION_GRANTED;
        }
        boolean spoofsSignature = GMS_PACKAGE_SIGNATURE_SHA1.equals(PackageUtils.firstSignatureDigest(context, Constants.GMS_PACKAGE_NAME, true)) &&
                GMS_PACKAGE_SIGNATURE_SHA1.equals(PackageUtils.firstSignatureDigest(context, Constants.GMS_PACKAGE_NAME, false));
        if (knowsPermission && !spoofsSignature && !grantsPermission) {
            collector.addResult(
                    context.getString(R.string.self_check_name_system_spoofs),
                    spoofsSignature ? Positive : Negative,
                    context.getString(org.microg.tools.ui.R.string.self_check_resolution_permission),
                    fragment -> fragment.requestPermissions(new String[]{FAKE_SIGNATURE_PERMISSION}, 0)
            );
        } else {
            collector.addResult(
                    context.getString(R.string.self_check_name_system_spoofs),
                    spoofsSignature ? Positive : Negative,
                    context.getString(R.string.self_check_resolution_system_spoofs),
                    fragment -> fragment.requestPermissions(new String[]{FAKE_SIGNATURE_PERMISSION}, 0)
            );
        }
        return spoofsSignature;
    }
}
