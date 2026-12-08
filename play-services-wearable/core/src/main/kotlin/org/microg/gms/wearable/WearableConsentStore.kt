/*
 * SPDX-FileCopyrightText: 2025 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.wearable.internal.ConsentResponse

data class WearableConsentRecord(
    val nodeId: String,
    val hasTosConsent: Boolean,
    val hasLoggingConsent: Boolean,
    val hasCloudSyncConsent: Boolean,
    val hasLocationConsent: Boolean,
    val lastUpdatedMs: Long
) {
    fun toConsentResponse(statusCode: Int = CommonStatusCodes.SUCCESS): ConsentResponse =
        ConsentResponse(
            statusCode,
            hasTosConsent,
            hasLoggingConsent,
            hasCloudSyncConsent,
            hasLocationConsent,
            nodeId.takeIf { it != WearableConsentStore.GLOBAL_NODE_KEY },
            lastUpdatedMs
        )
}

/**
 * Cross-process SQLite store for Wear OS Terms of Service and optional feature consents.
 *
 * TermsOfServiceActivity runs in the `:ui` process while WearableService runs in the
 * primary process, so SQLite storage avoids SharedPreferences cross-process staleness.
 */
class WearableConsentStore(context: Context) : SQLiteOpenHelper(
    context.applicationContext ?: context,
    DB_NAME,
    null,
    DB_VERSION
) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_CONSENT (
                $COL_NODE_ID TEXT PRIMARY KEY,
                $COL_TOS INTEGER NOT NULL DEFAULT 0,
                $COL_LOGGING INTEGER NOT NULL DEFAULT 0,
                $COL_CLOUD_SYNC INTEGER NOT NULL DEFAULT 0,
                $COL_LOCATION INTEGER NOT NULL DEFAULT 0,
                $COL_UPDATED_AT INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    @Synchronized
    fun saveConsent(
        nodeId: String?,
        hasTosConsent: Boolean,
        hasLoggingConsent: Boolean = false,
        hasCloudSyncConsent: Boolean = false,
        hasLocationConsent: Boolean = false,
        timestampMs: Long = System.currentTimeMillis()
    ): WearableConsentRecord {
        val normalizedKey = normalizeNodeKey(nodeId)
        val record = WearableConsentRecord(
            nodeId = normalizedKey,
            hasTosConsent = hasTosConsent,
            hasLoggingConsent = hasLoggingConsent,
            hasCloudSyncConsent = hasCloudSyncConsent,
            hasLocationConsent = hasLocationConsent,
            lastUpdatedMs = timestampMs
        )
        val values = ContentValues().apply {
            put(COL_NODE_ID, normalizedKey)
            put(COL_TOS, if (hasTosConsent) 1 else 0)
            put(COL_LOGGING, if (hasLoggingConsent) 1 else 0)
            put(COL_CLOUD_SYNC, if (hasCloudSyncConsent) 1 else 0)
            put(COL_LOCATION, if (hasLocationConsent) 1 else 0)
            put(COL_UPDATED_AT, timestampMs)
        }
        writableDatabase.insertWithOnConflict(TABLE_CONSENT, null, values, SQLiteDatabase.CONFLICT_REPLACE)
        return record
    }

    @Synchronized
    fun getConsent(nodeId: String? = null): WearableConsentRecord {
        val normalizedKey = normalizeNodeKey(nodeId)
        val perNode = if (normalizedKey != GLOBAL_NODE_KEY) queryRow(normalizedKey) else null
        val global = queryRow(GLOBAL_NODE_KEY)
        return resolveConsent(perNode, global, nodeId)
    }

    fun hasAcceptedTos(nodeId: String? = null): Boolean = getConsent(nodeId).hasTosConsent

    @Synchronized
    fun clearAll() {
        writableDatabase.delete(TABLE_CONSENT, null, null)
    }

    private fun queryRow(nodeKey: String): WearableConsentRecord? {
        readableDatabase.query(
            TABLE_CONSENT,
            arrayOf(COL_NODE_ID, COL_TOS, COL_LOGGING, COL_CLOUD_SYNC, COL_LOCATION, COL_UPDATED_AT),
            "$COL_NODE_ID = ?",
            arrayOf(nodeKey),
            null,
            null,
            null
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return WearableConsentRecord(
                nodeId = cursor.getString(0),
                hasTosConsent = cursor.getInt(1) != 0,
                hasLoggingConsent = cursor.getInt(2) != 0,
                hasCloudSyncConsent = cursor.getInt(3) != 0,
                hasLocationConsent = cursor.getInt(4) != 0,
                lastUpdatedMs = cursor.getLong(5)
            )
        }
    }

    companion object {
        const val GLOBAL_NODE_KEY = "__global__"

        private const val DB_NAME = "wearable_consent.db"
        private const val DB_VERSION = 1
        private const val TABLE_CONSENT = "wearable_consent"
        private const val COL_NODE_ID = "node_id"
        private const val COL_TOS = "tos_accepted"
        private const val COL_LOGGING = "logging_consent"
        private const val COL_CLOUD_SYNC = "cloud_sync_consent"
        private const val COL_LOCATION = "location_consent"
        private const val COL_UPDATED_AT = "updated_at_ms"

        @JvmStatic
        fun normalizeNodeKey(nodeId: String?): String {
            val trimmed = nodeId?.trim()
            return if (trimmed.isNullOrEmpty()) GLOBAL_NODE_KEY else trimmed
        }

        @JvmStatic
        fun buildDefaultRecord(nodeId: String? = null): WearableConsentRecord =
            WearableConsentRecord(
                nodeId = normalizeNodeKey(nodeId),
                hasTosConsent = false,
                hasLoggingConsent = false,
                hasCloudSyncConsent = false,
                hasLocationConsent = false,
                lastUpdatedMs = 0L
            )

        @JvmStatic
        fun resolveConsent(
            perNode: WearableConsentRecord?,
            global: WearableConsentRecord?,
            requestedNodeId: String?
        ): WearableConsentRecord =
            perNode ?: global ?: buildDefaultRecord(requestedNodeId)
    }
}
