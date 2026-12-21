/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.droidguard

import dalvik.system.DexClassLoader

/**
 * ClassLoader for DroidGuard VM bytecode containers.
 *
 * Uses child-first resolution for VM-private classes while keeping platform,
 * runtime, and DroidGuard host-callback packages parent-first so shared ABI
 * types remain identical across host and VM boundaries.
 */
class DgVmClassLoader(
    dexPath: String,
    optimizedDirectory: String?,
    librarySearchPath: String?,
    parent: ClassLoader
) : DexClassLoader(dexPath, optimizedDirectory, librarySearchPath, parent) {

    @Synchronized
    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        findLoadedClass(name)?.let { loaded ->
            if (resolve) resolveClass(loaded)
            return loaded
        }

        if (shouldDelegateParentFirst(name)) {
            return super.loadClass(name, resolve)
        }

        val vmClass = try {
            findClass(name)
        } catch (_: ClassNotFoundException) {
            null
        }
        if (vmClass != null) {
            if (resolve) resolveClass(vmClass)
            return vmClass
        }

        return super.loadClass(name, resolve)
    }

    companion object {
        private val PARENT_FIRST_PREFIXES = arrayOf(
            "java.",
            "javax.",
            "sun.",
            "dalvik.",
            "android.",
            "androidx.",
            "org.xml.",
            "org.w3c.",
            "org.json.",
            "org.microg.gms.droidguard.",
            "com.google.android.gms.droidguard."
        )

        @JvmStatic
        fun shouldDelegateParentFirst(className: String): Boolean {
            for (prefix in PARENT_FIRST_PREFIXES) {
                if (className.startsWith(prefix)) {
                    return true
                }
            }
            return false
        }
    }
}
