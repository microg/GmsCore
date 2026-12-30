/**
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.google.android.finsky.splitinstallservice

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.annotation.RequiresApi
import org.microg.vending.splitinstall.SplitTarget
import org.microg.vending.splitinstall.SplitTargetKind
import org.xmlpull.v1.XmlPullParser
import java.util.Locale

private val MODULE_NAME = Regex("[A-Za-z0-9_]+")
private val SPLIT_NAME = Regex("[A-Za-z0-9_.-]+")
private val LANGUAGE_TAG = Regex("[a-zA-Z]{2,3}(-[a-zA-Z0-9]{2,8})*")

internal fun parseSplitTargets(splits: List<Bundle>, expected: SplitTargetKind? = null, allowEmpty: Boolean = false): List<SplitTarget> {
    if (splits.isEmpty() && !allowEmpty) throw SplitInstallException(ERROR_INVALID_REQUEST)
    return splits.map { bundle ->
        val module = bundle.getString("module_name")
        val language = bundle.getString("language")
        if ((module == null) == (language == null)) throw SplitInstallException(ERROR_INVALID_REQUEST)
        val target = if (module != null) {
            if (module == "base" || !MODULE_NAME.matches(module)) throw SplitInstallException(ERROR_INVALID_REQUEST)
            SplitTarget(SplitTargetKind.MODULE, module)
        } else {
            if (language == null || !LANGUAGE_TAG.matches(language)) throw SplitInstallException(ERROR_INVALID_REQUEST)
            SplitTarget(SplitTargetKind.LANGUAGE, language)
        }
        if (expected != null && target.kind != expected) throw SplitInstallException(ERROR_INVALID_REQUEST)
        target
    }.distinct().sortedWith(compareBy({ it.kind }, { it.name }))
}

@RequiresApi(21)
internal fun Context.resolveSplitTargets(info: PackageInfo, targets: List<SplitTarget>, removal: Boolean = false): List<String> {
    val installed = info.splitNames.orEmpty().toSet()
    val modules = targets.filter { it.kind == SplitTargetKind.MODULE }.map { it.name }
    val languages = targets.filter { it.kind == SplitTargetKind.LANGUAGE }.map { it.name }
    val names = modules + languageSplits(info.packageName, modules, installed, languages, removal)
    return if (removal) (names + installed.filter { split -> modules.any { coversSplit(it, split) } }).distinct()
    else names.distinct()
}

@RequiresApi(21)
private fun Context.languageSplits(
    packageName: String, modules: List<String>, installed: Set<String>, languages: List<String>, removal: Boolean
): List<String> {
    if (languages.isEmpty()) return emptyList()
    val app = packageManager.getApplicationInfo(packageName, PackageManager.GET_META_DATA)
    val metadataId = app.metaData?.getInt("com.android.vending.splits") ?: 0
    val baseLanguages = languages.map { Locale.forLanguageTag(it).language }
    if (metadataId == 0) {
        if (!removal && baseLanguages.any { it.isEmpty() }) throw SplitInstallException(ERROR_MODULE_UNAVAILABLE)
        return baseLanguages.filter { it.isNotEmpty() }.map { "config.$it" }
    }
    val wantedModules = modules.toSet() + installed.filterNot { '.' in it } + ""
    val languageKeys = languages.zip(baseLanguages) { tag, base ->
        listOf(tag.lowercase(Locale.ROOT), base.lowercase(Locale.ROOT)).filter { it.isNotEmpty() }
    }
    val wantedLanguages = languageKeys.flatten().toSet()
    val matchedLanguages = mutableSetOf<String>()
    val names = packageManager.getResourcesForApplication(app).getXml(metadataId).use { parser ->
        buildList {
            var module = ""
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType != XmlPullParser.START_TAG) continue
                if (parser.name == "module") module = parser.getAttributeValue(null, "name").orEmpty()
                if (parser.name == "entry" && module in wantedModules) {
                    val key = parser.getAttributeValue(null, "key")?.lowercase(Locale.ROOT) ?: continue
                    if (key !in wantedLanguages) continue
                    val split = parser.getAttributeValue(null, "split") ?: continue
                    // Bundletool uses empty IDs for both the base module and its master APK.
                    val inMaster = split == module
                    if (!inMaster && (split == "base" || !SPLIT_NAME.matches(split))) continue
                    matchedLanguages += key
                    if (split.isNotEmpty() && (!removal || isLanguageConfigSplit(split, module))) add(split)
                }
            }
        }
    }
    if (!removal && languageKeys.any { keys -> keys.none { it in matchedLanguages } }) {
        throw SplitInstallException(ERROR_MODULE_UNAVAILABLE)
    }
    return names
}

internal fun isLanguageConfigSplit(split: String, module: String = split.substringBefore(".config.", "")): Boolean {
    if (module.isNotEmpty() && !MODULE_NAME.matches(module)) return false
    val prefix = if (module.isEmpty()) "config." else "$module.config."
    return split.startsWith(prefix) && split.length > prefix.length
}
