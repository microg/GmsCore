/*
 * SPDX-FileCopyrightText: 2022 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.dynamite;

import android.content.Context;
import android.os.IBinder;
import android.os.RemoteException;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.dynamic.ObjectWrapper;

import org.microg.gms.common.Constants;

import java.lang.reflect.Field;
import java.util.Objects;

public class DynamiteModule {
    private static final String TAG = "DynamiteModule";

    public static final int NONE = 0;
    public static final int NO_SELECTION = 0;
    public static final int LOCAL = -1;
    public static final int REMOTE = 1;

    private static IDynamiteLoader cachedLoader;

    @NonNull
    public static final VersionPolicy PREFER_REMOTE = (context, moduleId, versions) -> {
        VersionPolicy.SelectionResult result = new VersionPolicy.SelectionResult();
        result.remoteVersion = versions.getRemoteVersion(context, moduleId, true);
        if (result.remoteVersion != 0) {
            result.selection = REMOTE;
        } else {
            result.localVersion = versions.getLocalVersion(context, moduleId);
            if (result.localVersion != 0) {
                result.selection = LOCAL;
            }
        }
        return result;
    };

    @NonNull
    public static final VersionPolicy PREFER_LOCAL = (context, moduleId, versions) -> {
        VersionPolicy.SelectionResult result = new VersionPolicy.SelectionResult();
        result.localVersion = versions.getLocalVersion(context, moduleId);
        if (result.localVersion != 0) {
            result.selection = LOCAL;
        } else {
            result.remoteVersion = versions.getRemoteVersion(context, moduleId, true);
            if (result.remoteVersion != 0) {
                result.selection = REMOTE;
            }
        }
        return result;
    };

    @NonNull
    public static final VersionPolicy PREFER_REMOTE_VERSION_NO_FORCE_STAGING = (context, moduleId, versions) -> {
        VersionPolicy.SelectionResult result = new VersionPolicy.SelectionResult();
        result.remoteVersion = versions.getRemoteVersion(context, moduleId, false);
        if (result.remoteVersion == 0) {
            result.selection = NONE;
        } else {
            result.selection = REMOTE;
        }
        return result;
    };

    @NonNull
    public static final VersionPolicy PREFER_HIGHEST_OR_LOCAL_VERSION = (context, moduleId, versions) -> {
        VersionPolicy.SelectionResult result = new VersionPolicy.SelectionResult();
        result.localVersion = versions.getLocalVersion(context, moduleId);
        result.remoteVersion = versions.getRemoteVersion(context, moduleId, true);
        if (result.localVersion == 0 && result.remoteVersion == 0) {
            result.selection = NONE;
        } else if (result.localVersion >= result.remoteVersion) {
            result.selection = LOCAL;
        } else {
            result.selection = REMOTE;
        }
        return result;
    };

    @NonNull
    public static final VersionPolicy PREFER_HIGHEST_OR_LOCAL_VERSION_NO_FORCE_STAGING = (context, moduleId, versions) -> {
        VersionPolicy.SelectionResult result = new VersionPolicy.SelectionResult();
        result.localVersion = versions.getLocalVersion(context, moduleId);
        result.remoteVersion = versions.getRemoteVersion(context, moduleId, false);
        if (result.localVersion == 0 && result.remoteVersion == 0) {
            result.selection = NONE;
        } else if (result.localVersion >= result.remoteVersion) {
            result.selection = LOCAL;
        } else {
            result.selection = REMOTE;
        }
        return result;
    };

    @NonNull
    public static final VersionPolicy PREFER_HIGHEST_OR_REMOTE_VERSION = (context, moduleId, versions) -> {
        VersionPolicy.SelectionResult result = new VersionPolicy.SelectionResult();
        result.localVersion = versions.getLocalVersion(context, moduleId);
        if (result.localVersion != 0) {
            result.remoteVersion = versions.getRemoteVersion(context, moduleId, false);
        } else {
            result.remoteVersion = versions.getRemoteVersion(context, moduleId, true);
        }
        if (result.localVersion == 0 && result.remoteVersion == 0) {
            result.selection = NONE;
        } else if (result.remoteVersion >= result.localVersion) {
            result.selection = REMOTE;
        } else {
            result.selection = LOCAL;
        }
        return result;
    };

    public interface VersionPolicy {
        interface IVersions {
            int getLocalVersion(@NonNull Context context, @NonNull String moduleId);

            int getRemoteVersion(@NonNull Context context, @NonNull String moduleId, boolean forceStaging) throws LoadingException;

            IVersions Default = new IVersions() {
                @Override
                public int getLocalVersion(@NonNull Context context, @NonNull String moduleId) {
                    return DynamiteModule.getLocalVersion(context, moduleId);
                }

                @Override
                public int getRemoteVersion(@NonNull Context context, @NonNull String moduleId, boolean forceStaging) throws LoadingException {
                    return DynamiteModule.getRemoteVersion(context, moduleId, forceStaging);
                }
            };
        }

        class SelectionResult {
            public int localVersion = 0;
            public int remoteVersion = 0;
            public int selection = NONE;
        }

        SelectionResult selectModule(@NonNull Context context, @NonNull String moduleId, @NonNull IVersions versions) throws LoadingException;
    }

    public static class LoadingException extends Exception {
        public LoadingException(String message) {
            super(message);
        }

        public LoadingException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private final Context moduleContext;

    private DynamiteModule(Context moduleContext) {
        this.moduleContext = moduleContext;
    }

    public Context getModuleContext() {
        return moduleContext;
    }

    public static int getLocalVersion(@NonNull Context context, @NonNull String moduleId) {
        try {
            Context appContext = context.getApplicationContext();
            ClassLoader classLoader = (appContext != null ? appContext : context).getClassLoader();
            Class<?> clazz = classLoader.loadClass("com.google.android.gms.dynamite.descriptors." + moduleId + ".ModuleDescriptor");
            Field moduleIdField = clazz.getDeclaredField("MODULE_ID");
            Field moduleVersionField = clazz.getDeclaredField("MODULE_VERSION");
            if (!Objects.equals(moduleIdField.get(null), moduleId)) {
                Log.e(TAG, "Module descriptor id '" + moduleIdField.get(null) + "' didn't match expected id '" + moduleId + "'");
                return 0;
            }
            return moduleVersionField.getInt(null);
        } catch (ClassNotFoundException e) {
            Log.w(TAG, "Local module descriptor class for " + moduleId + " not found.");
            return 0;
        } catch (Exception e) {
            Log.e(TAG, "Failed to load module descriptor class.", e);
            return 0;
        }
    }

    public static int getRemoteVersion(@NonNull Context context, @NonNull String moduleId) {
        return getRemoteVersion(context, moduleId, false);
    }

    public static int getRemoteVersion(@NonNull Context context, @NonNull String moduleId, boolean forceStaging) {
        try {
            IDynamiteLoader loader = getDynamiteLoader(context);
            if (loader == null) return 0;
            int loaderVersion = loader.getIDynamiteLoaderVersion();
            if (loaderVersion >= 2) {
                return loader.getModuleVersionV2(ObjectWrapper.wrap(context), moduleId, forceStaging);
            }
            return loader.getModuleVersion2(ObjectWrapper.wrap(context), moduleId, forceStaging);
        } catch (RemoteException e) {
            Log.w(TAG, "Failed to retrieve remote module version: " + e.getMessage());
            return 0;
        }
    }

    @Nullable
    private static synchronized IDynamiteLoader getDynamiteLoader(@NonNull Context context) {
        if (cachedLoader != null) {
            return cachedLoader;
        }
        try {
            Context gmsContext = context.createPackageContext(
                    Constants.GMS_PACKAGE_NAME,
                    Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY
            );
            IBinder binder = (IBinder) gmsContext.getClassLoader()
                    .loadClass("com.google.android.gms.chimera.container.DynamiteLoaderImpl")
                    .newInstance();
            if (binder != null) {
                cachedLoader = IDynamiteLoader.Stub.asInterface(binder);
                return cachedLoader;
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to load IDynamiteLoader from GmsCore: " + e.getMessage());
        }
        return null;
    }

    @NonNull
    private static DynamiteModule loadRemoteModule(@NonNull Context context, @NonNull String moduleId, int version) throws LoadingException {
        IDynamiteLoader loader = getDynamiteLoader(context);
        if (loader == null) {
            throw new LoadingException("Failed to create IDynamiteLoader.");
        }
        try {
            int loaderVersion = loader.getIDynamiteLoaderVersion();
            IObjectWrapper wrappedModuleContext;
            if (loaderVersion >= 2) {
                wrappedModuleContext = loader.createModuleContextV2(ObjectWrapper.wrap(context), moduleId, version);
            } else {
                wrappedModuleContext = loader.createModuleContext(ObjectWrapper.wrap(context), moduleId, version);
            }
            Object unwrapped = ObjectWrapper.unwrap(wrappedModuleContext);
            if (!(unwrapped instanceof Context)) {
                throw new LoadingException("Failed to load remote module.");
            }
            return new DynamiteModule((Context) unwrapped);
        } catch (RemoteException e) {
            throw new LoadingException("Failed to load remote module.", e);
        } catch (LoadingException e) {
            throw e;
        } catch (Throwable t) {
            throw new LoadingException("Failed to load remote module.", t);
        }
    }

    @NonNull
    public static DynamiteModule load(@NonNull Context context, @NonNull VersionPolicy policy, @NonNull String moduleId) throws LoadingException {
        Context applicationContext = context.getApplicationContext();
        if (applicationContext == null) throw new LoadingException("null application Context", null);
        try {
            VersionPolicy.SelectionResult result = policy.selectModule(context, moduleId, VersionPolicy.IVersions.Default);
            Log.i(TAG, "Considering local module " + moduleId + ":" + result.localVersion + " and remote module " + moduleId + ":" + result.remoteVersion);
            switch (result.selection) {
                case NONE:
                    throw new LoadingException("No acceptable module " + moduleId + " found. Local version is " + result.localVersion + " and remote version is " + result.remoteVersion + ".");
                case LOCAL:
                    Log.i(TAG, "Selected local version of " + moduleId);
                    return new DynamiteModule(applicationContext);
                case REMOTE:
                    try {
                        return loadRemoteModule(context, moduleId, result.remoteVersion);
                    } catch (LoadingException e) {
                        Log.w(TAG, "Failed to load remote module: " + e.getMessage());
                        if (result.localVersion != 0) {
                            VersionPolicy.SelectionResult fallbackCheck = policy.selectModule(context, moduleId, new VersionPolicy.IVersions() {
                                @Override
                                public int getLocalVersion(@NonNull Context ctx, @NonNull String modId) {
                                    return result.localVersion;
                                }

                                @Override
                                public int getRemoteVersion(@NonNull Context ctx, @NonNull String modId, boolean forceStaging) {
                                    return 0;
                                }
                            });
                            if (fallbackCheck.selection == LOCAL) {
                                Log.i(TAG, "Selected local version of " + moduleId);
                                return new DynamiteModule(applicationContext);
                            }
                        }
                        throw new LoadingException("Remote load failed. No local fallback found.", e);
                    }
                default:
                    throw new LoadingException("VersionPolicy returned invalid code:" + result.selection);
            }
        } catch (LoadingException loadingException) {
            throw loadingException;
        } catch (Throwable e) {
            throw new LoadingException("Failed to load remote module.", e);
        }
    }

    @NonNull
    public IBinder instantiate(@NonNull String className) throws LoadingException {
        try {
            return (IBinder) this.moduleContext.getClassLoader().loadClass(className).newInstance();
        } catch (ClassNotFoundException | IllegalAccessException | InstantiationException | RuntimeException e) {
            throw new LoadingException("Failed to instantiate module class: " + className, e);
        }
    }
}
