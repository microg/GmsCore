/*
 * SPDX-FileCopyrightText: 2023 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.dynamite.descriptors.com.google.android.gms.maps_dynamite;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Resources;

import androidx.annotation.Keep;

@Keep
public class ModuleDescriptor {
    public static final String MODULE_ID = "com.google.android.gms.maps_dynamite";
    public static final int MODULE_VERSION = 1;
    public static Resources moduleResources;

    public static void init(Context context) throws PackageManager.NameNotFoundException, ReflectiveOperationException {
        Resources resources = context.getPackageManager().getResourcesForApplication(context.getApplicationInfo());
        context.getClassLoader().loadClass(ModuleDescriptor.class.getName()).getField("moduleResources").set(null, resources);
    }
}
