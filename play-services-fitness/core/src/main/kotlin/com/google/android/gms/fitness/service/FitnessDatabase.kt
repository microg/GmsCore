/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.fitness.service

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Parcel
import androidx.core.database.sqlite.transaction
import com.google.android.gms.common.internal.safeparcel.SafeParcelableSerializer
import com.google.android.gms.fitness.data.DataPoint
import com.google.android.gms.fitness.data.DataSource
import com.google.android.gms.fitness.data.DataType
import com.google.android.gms.fitness.data.Subscription
import com.google.android.gms.fitness.data.Value
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

private const val DATABASE_NAME = "fitness.db"
private const val DATABASE_NAME_ACCOUNT_PREFIX = "$DATABASE_NAME."
private const val DATABASE_VERSION = 1

private const val TABLE_DATA_TYPES = "DataTypes"
private const val TABLE_DATA_SOURCES = "DataSources"
private const val TABLE_DATA_POINT_ROWS = "DataPointRows"
private const val TABLE_SUBSCRIPTIONS = "Subscriptions"

private const val FIELD_ID = "_id"
private const val FIELD_NAME = "name"
private const val FIELD_PROTO = "proto"
private const val FIELD_IDENTIFIER = "identifier"
private const val FIELD_DATA_TYPE_ID = "data_type_id"
private const val FIELD_DATA_SOURCE_ID = "data_source_id"
private const val FIELD_START_TIME = "start_time"
private const val FIELD_END_TIME = "end_time"
private const val FIELD_DATA_POINT = "data_point"
private const val FIELD_ORIGIN_DATA_SOURCE_ID = "origin_data_source_id"
private const val FIELD_IS_LOCAL_ONLY = "is_local_only"
private const val FIELD_APP_PACKAGE = "app_package"
private const val FIELD_SAMPLING_DELAY = "sampling_delay"
private const val FIELD_ACCURACY_MODE = "accuracy_mode"
private const val FIELD_TIMESTAMP = "timestamp"
private const val FIELD_REALM = "realm"
private const val FIELD_APP_ATTRIBUTION = "app_attribution"

/**
 * A data point as stored in the database. Times are in nanoseconds since epoch, [values] are ordered like the fields of
 * the [dataSource]'s data type.
 */
internal class StoredDataPoint(
    val dataSource: DataSource,
    val originDataSource: DataSource?,
    val startTimeNanos: Long,
    val endTimeNanos: Long,
    val values: Array<Value>
)

internal class FitnessDatabase private constructor(context: Context, val accountName: String?) :
    SQLiteOpenHelper(context, databaseName(accountName), null, DATABASE_VERSION) {

    private val dataTypeIds = ConcurrentHashMap<String, Long>()
    private val dataSourceIds = ConcurrentHashMap<String, Long>()
    private val dataSourcesById = ConcurrentHashMap<Long, DataSource>()

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE $TABLE_DATA_TYPES ($FIELD_ID INTEGER PRIMARY KEY AUTOINCREMENT, $FIELD_NAME TEXT NOT NULL, $FIELD_PROTO BLOB NOT NULL)")
        db.execSQL("CREATE TABLE $TABLE_DATA_SOURCES ($FIELD_ID INTEGER PRIMARY KEY AUTOINCREMENT, $FIELD_DATA_TYPE_ID INTEGER REFERENCES $TABLE_DATA_TYPES($FIELD_ID), $FIELD_IDENTIFIER TEXT NOT NULL, $FIELD_PROTO BLOB NOT NULL)")
        db.execSQL("CREATE TABLE $TABLE_DATA_POINT_ROWS ($FIELD_ID INTEGER PRIMARY KEY AUTOINCREMENT, $FIELD_DATA_SOURCE_ID INTEGER REFERENCES $TABLE_DATA_SOURCES($FIELD_ID), $FIELD_START_TIME INTEGER NOT NULL, $FIELD_END_TIME INTEGER NOT NULL, $FIELD_DATA_POINT BLOB NOT NULL, $FIELD_ORIGIN_DATA_SOURCE_ID INTEGER REFERENCES $TABLE_DATA_SOURCES($FIELD_ID), $FIELD_IS_LOCAL_ONLY INTEGER)")
        db.execSQL("CREATE TABLE $TABLE_SUBSCRIPTIONS ($FIELD_ID INTEGER PRIMARY KEY AUTOINCREMENT, $FIELD_APP_PACKAGE TEXT NOT NULL, $FIELD_DATA_SOURCE_ID INTEGER REFERENCES $TABLE_DATA_SOURCES ($FIELD_ID), $FIELD_DATA_TYPE_ID INTEGER REFERENCES $TABLE_DATA_TYPES ($FIELD_ID), $FIELD_SAMPLING_DELAY INTEGER NOT NULL, $FIELD_ACCURACY_MODE INTEGER NOT NULL, $FIELD_TIMESTAMP INTEGER NOT NULL, $FIELD_REALM INTEGER NOT NULL, $FIELD_APP_ATTRIBUTION TEXT)")
        db.execSQL("CREATE INDEX DataPointMinTimestamps ON $TABLE_DATA_POINT_ROWS($FIELD_DATA_SOURCE_ID, $FIELD_START_TIME)")
        db.execSQL("CREATE INDEX DataPointMaxTimestamps ON $TABLE_DATA_POINT_ROWS($FIELD_DATA_SOURCE_ID, $FIELD_END_TIME)")
        db.execSQL("CREATE UNIQUE INDEX DataSourcesIdentifiers ON $TABLE_DATA_SOURCES($FIELD_IDENTIFIER)")
        db.execSQL("CREATE INDEX DataTypeNames ON $TABLE_DATA_TYPES($FIELD_NAME)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS $TABLE_SUBSCRIPTIONS")
        db.execSQL("DROP TABLE IF EXISTS $TABLE_DATA_POINT_ROWS")
        db.execSQL("DROP TABLE IF EXISTS $TABLE_DATA_SOURCES")
        db.execSQL("DROP TABLE IF EXISTS $TABLE_DATA_TYPES")
        onCreate(db)
    }

    private inline fun <T> writeTransaction(body: SQLiteDatabase.() -> T): T = try {
        writableDatabase.transaction(body = body)
    } catch (e: Exception) {
        dataTypeIds.clear()
        dataSourceIds.clear()
        dataSourcesById.clear()
        throw e
    }

    private fun getOrInsertDataTypeId(db: SQLiteDatabase, dataType: DataType): Long {
        dataTypeIds[dataType.name]?.let { return it }
        val id = db.query(TABLE_DATA_TYPES, arrayOf(FIELD_ID), "$FIELD_NAME = ?", arrayOf(dataType.name), null, null, null, "1")
            .use { if (it.moveToFirst()) it.getLong(0) else null }
            ?: db.insertOrThrow(TABLE_DATA_TYPES, null, ContentValues().apply {
                put(FIELD_NAME, dataType.name)
                put(FIELD_PROTO, SafeParcelableSerializer.serializeToBytes(dataType))
            })
        dataTypeIds[dataType.name] = id
        return id
    }

    private fun getOrInsertDataSourceId(db: SQLiteDatabase, dataSource: DataSource): Long {
        val identifier = dataSource.streamIdentifier
        val id = findDataSourceId(db, identifier) ?: db.insertOrThrow(TABLE_DATA_SOURCES, null, ContentValues().apply {
            put(FIELD_DATA_TYPE_ID, getOrInsertDataTypeId(db, dataSource.dataType))
            put(FIELD_IDENTIFIER, identifier)
            put(FIELD_PROTO, SafeParcelableSerializer.serializeToBytes(dataSource))
        }).also {
            dataSourceIds[identifier] = it
            dataSourcesById[it] = dataSource
        }
        return id
    }

    private fun findDataSourceId(db: SQLiteDatabase, identifier: String): Long? = dataSourceIds[identifier]
        ?: db.query(TABLE_DATA_SOURCES, arrayOf(FIELD_ID), "$FIELD_IDENTIFIER = ?", arrayOf(identifier), null, null, null, "1")
            .use { if (it.moveToFirst()) it.getLong(0) else null }
            ?.also { dataSourceIds[identifier] = it }

    private fun getDataSource(db: SQLiteDatabase, id: Long): DataSource? = dataSourcesById[id]
        ?: db.query(TABLE_DATA_SOURCES, arrayOf(FIELD_PROTO), "$FIELD_ID = ?", arrayOf(id.toString()), null, null, null, "1")
            .use { if (it.moveToFirst()) runCatching { SafeParcelableSerializer.deserializeFromBytes(it.getBlob(0), DataSource.CREATOR) }.getOrNull() else null }
            ?.also { dataSourcesById[id] = it }

    private fun resolveDataSourceIds(db: SQLiteDatabase, dataTypes: Collection<DataType>?, dataSources: Collection<DataSource>?): List<Long> {
        if (dataTypes == null && dataSources == null) {
            return db.query(TABLE_DATA_SOURCES, arrayOf(FIELD_ID), null, null, null, null, null).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getLong(0)) }
            }
        }
        val ids = linkedSetOf<Long>()
        dataSources?.forEach { source -> findDataSourceId(db, source.streamIdentifier)?.let { ids.add(it) } }
        val typeNames = dataTypes?.map { it.name }?.distinct().orEmpty()
        if (typeNames.isNotEmpty()) {
            db.rawQuery(
                "SELECT s.$FIELD_ID FROM $TABLE_DATA_SOURCES s JOIN $TABLE_DATA_TYPES t ON s.$FIELD_DATA_TYPE_ID = t.$FIELD_ID " +
                        "WHERE t.$FIELD_NAME IN (${typeNames.joinToString(",") { "?" }})",
                typeNames.toTypedArray()
            ).use { cursor -> while (cursor.moveToNext()) ids.add(cursor.getLong(0)) }
        }
        return ids.toList()
    }

    fun getDataSources(dataTypes: Collection<DataType>? = null): List<DataSource> {
        val db = readableDatabase
        return resolveDataSourceIds(db, dataTypes, null).mapNotNull { getDataSource(db, it) }
    }

    fun addDataSources(dataSources: Collection<DataSource>) {
        if (dataSources.all { dataSourceIds.containsKey(it.streamIdentifier) }) return
        writeTransaction { dataSources.forEach { getOrInsertDataSourceId(this, it) } }
    }

    private fun dataPointValues(db: SQLiteDatabase, dataSource: DataSource, dataSourceId: Long, dataPoint: DataPoint, localOnly: Boolean) =
        ContentValues().apply {
            val fields = dataSource.dataType.fields
            val endTime = dataPoint.getEndTime(TimeUnit.NANOSECONDS)
            val origin = dataPoint.originalDataSource.takeIf { it.streamIdentifier != dataSource.streamIdentifier }
            put(FIELD_DATA_SOURCE_ID, dataSourceId)
            put(FIELD_START_TIME, dataPoint.getStartTime(TimeUnit.NANOSECONDS).takeIf { it > 0 } ?: endTime)
            put(FIELD_END_TIME, endTime)
            put(FIELD_DATA_POINT, encodeValues(Array(fields.size) { dataPoint.getValue(fields[it]) }))
            if (origin != null) put(FIELD_ORIGIN_DATA_SOURCE_ID, getOrInsertDataSourceId(db, origin))
            put(FIELD_IS_LOCAL_ONLY, if (localOnly) 1 else 0)
        }

    fun insertDataPoints(dataSource: DataSource, dataPoints: Collection<DataPoint>, localOnly: Boolean = true) {
        if (dataPoints.isEmpty()) return
        writeTransaction {
            val dataSourceId = getOrInsertDataSourceId(this, dataSource)
            for (dataPoint in dataPoints) {
                insertOrThrow(TABLE_DATA_POINT_ROWS, null, dataPointValues(this, dataSource, dataSourceId, dataPoint, localOnly))
            }
        }
    }

    fun insertOrReplaceLatestDataPoint(
        dataSource: DataSource,
        dataPoint: DataPoint,
        localOnly: Boolean = true,
        canReplace: (startTimeNanos: Long, endTimeNanos: Long) -> Boolean
    ) {
        writeTransaction {
            val dataSourceId = getOrInsertDataSourceId(this, dataSource)
            val values = dataPointValues(this, dataSource, dataSourceId, dataPoint, localOnly)
            val latestId = query(
                TABLE_DATA_POINT_ROWS, arrayOf(FIELD_ID, FIELD_START_TIME, FIELD_END_TIME), "$FIELD_DATA_SOURCE_ID = ?",
                arrayOf(dataSourceId.toString()), null, null, "$FIELD_END_TIME DESC", "1"
            ).use {
                if (it.moveToFirst() && canReplace(it.getLong(1), it.getLong(2))) it.getLong(0) else null
            }
            if (latestId != null) {
                update(TABLE_DATA_POINT_ROWS, values, "$FIELD_ID = ?", arrayOf(latestId.toString()))
            } else {
                insertOrThrow(TABLE_DATA_POINT_ROWS, null, values)
            }
        }
    }

    private fun dataPointSelection(ids: List<Long>) =
        "$FIELD_DATA_SOURCE_ID IN (${ids.joinToString(",")}) AND $FIELD_END_TIME > ? AND $FIELD_END_TIME <= ?"

    fun getDataPoints(
        startTimeNanos: Long,
        endTimeNanos: Long,
        dataTypes: Collection<DataType>? = null,
        dataSources: Collection<DataSource>? = null,
        limit: Int = 0,
        descending: Boolean = false
    ): List<StoredDataPoint> {
        if (endTimeNanos <= startTimeNanos) return emptyList()
        val db = readableDatabase
        val ids = resolveDataSourceIds(db, dataTypes, dataSources)
        if (ids.isEmpty()) return emptyList()
        return db.query(
            TABLE_DATA_POINT_ROWS,
            arrayOf(FIELD_DATA_SOURCE_ID, FIELD_ORIGIN_DATA_SOURCE_ID, FIELD_START_TIME, FIELD_END_TIME, FIELD_DATA_POINT),
            dataPointSelection(ids),
            arrayOf(startTimeNanos.toString(), endTimeNanos.toString()),
            null, null, "$FIELD_END_TIME ${if (descending) "DESC" else "ASC"}", limit.takeIf { it > 0 }?.toString()
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val dataSource = getDataSource(db, cursor.getLong(0)) ?: continue
                    val origin = if (cursor.isNull(1)) null else getDataSource(db, cursor.getLong(1))
                    val values = runCatching { decodeValues(cursor.getBlob(4)) }.getOrNull() ?: continue
                    add(StoredDataPoint(dataSource, origin, cursor.getLong(2), cursor.getLong(3), values))
                }
            }
        }
    }

    fun deleteDataPoints(
        startTimeNanos: Long,
        endTimeNanos: Long,
        dataTypes: Collection<DataType>? = null,
        dataSources: Collection<DataSource>? = null
    ): Int {
        if (endTimeNanos <= startTimeNanos) return 0
        val db = writableDatabase
        val ids = resolveDataSourceIds(db, dataTypes, dataSources)
        if (ids.isEmpty()) return 0
        return db.delete(TABLE_DATA_POINT_ROWS, dataPointSelection(ids), arrayOf(startTimeNanos.toString(), endTimeNanos.toString()))
    }

    fun putSubscription(packageName: String, subscription: Subscription) {
        val dataType = subscription.dataType ?: subscription.dataSource?.dataType ?: return
        writeTransaction {
            val dataTypeId = getOrInsertDataTypeId(this, dataType)
            val dataSourceId = subscription.dataSource?.let { getOrInsertDataSourceId(this, it) }
            if (dataSourceId != null) {
                delete(TABLE_SUBSCRIPTIONS, "$FIELD_APP_PACKAGE = ? AND $FIELD_DATA_SOURCE_ID = ?", arrayOf(packageName, dataSourceId.toString()))
            } else {
                delete(TABLE_SUBSCRIPTIONS, "$FIELD_APP_PACKAGE = ? AND $FIELD_DATA_SOURCE_ID IS NULL AND $FIELD_DATA_TYPE_ID = ?", arrayOf(packageName, dataTypeId.toString()))
            }
            insertOrThrow(TABLE_SUBSCRIPTIONS, null, ContentValues().apply {
                put(FIELD_APP_PACKAGE, packageName)
                if (dataSourceId != null) put(FIELD_DATA_SOURCE_ID, dataSourceId)
                // Always set, so subscriptions to a data source can be found by data type as well
                put(FIELD_DATA_TYPE_ID, dataTypeId)
                put(FIELD_SAMPLING_DELAY, subscription.samplingIntervalMicros)
                put(FIELD_ACCURACY_MODE, subscription.accuracyMode)
                put(FIELD_TIMESTAMP, System.currentTimeMillis())
                put(FIELD_REALM, subscription.subscriptionType)
            })
        }
    }

    private fun subscriptionSelection(packageName: String?, dataType: DataType?, dataSource: DataSource?): Pair<String?, Array<String>> {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (packageName != null) {
            clauses += "sub.$FIELD_APP_PACKAGE = ?"; args += packageName
        }
        if (dataType != null) {
            clauses += "t.$FIELD_NAME = ?"; args += dataType.name
        }
        if (dataSource != null) {
            clauses += "s.$FIELD_IDENTIFIER = ?"; args += dataSource.streamIdentifier
        }
        return clauses.takeIf { it.isNotEmpty() }?.joinToString(" AND ") to args.toTypedArray()
    }

    private fun subscriptionsQuery(columns: String, selection: String?, limit: Int = 0) =
        "SELECT $columns FROM $TABLE_SUBSCRIPTIONS sub " +
                "LEFT JOIN $TABLE_DATA_TYPES t ON sub.$FIELD_DATA_TYPE_ID = t.$FIELD_ID " +
                "LEFT JOIN $TABLE_DATA_SOURCES s ON sub.$FIELD_DATA_SOURCE_ID = s.$FIELD_ID" +
                (selection?.let { " WHERE $it" } ?: "") +
                (if (limit > 0) " LIMIT $limit" else "")

    fun getSubscriptions(packageName: String? = null, dataType: DataType? = null, dataSource: DataSource? = null): List<Subscription> {
        val (selection, args) = subscriptionSelection(packageName, dataType, dataSource)
        return readableDatabase.rawQuery(
            subscriptionsQuery("s.$FIELD_PROTO, t.$FIELD_PROTO, sub.$FIELD_SAMPLING_DELAY, sub.$FIELD_ACCURACY_MODE, sub.$FIELD_REALM", selection),
            args
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val subscribedSource = if (cursor.isNull(0)) null else
                        runCatching { SafeParcelableSerializer.deserializeFromBytes(cursor.getBlob(0), DataSource.CREATOR) }.getOrNull()
                    val subscribedType = if (subscribedSource != null || cursor.isNull(1)) null else
                        runCatching { SafeParcelableSerializer.deserializeFromBytes(cursor.getBlob(1), DataType.CREATOR) }.getOrNull()
                    if (subscribedSource == null && subscribedType == null) continue
                    add(Subscription(subscribedSource, subscribedType, cursor.getLong(2), cursor.getInt(3), cursor.getInt(4)))
                }
            }
        }
    }

    fun hasSubscriptions(packageName: String? = null, dataType: DataType? = null): Boolean {
        val (selection, args) = subscriptionSelection(packageName, dataType, null)
        return readableDatabase.rawQuery(subscriptionsQuery("1", selection, limit = 1), args).use { it.moveToFirst() }
    }

    fun deleteSubscriptions(packageName: String, dataType: DataType?, dataSource: DataSource?): Int {
        if (dataType == null && dataSource == null) return 0
        val (selection, args) = subscriptionSelection(packageName, dataType, dataSource)
        return writableDatabase.delete(TABLE_SUBSCRIPTIONS, "$FIELD_ID IN (${subscriptionsQuery("sub.$FIELD_ID", selection)})", args)
    }

    companion object {
        private val instances = ConcurrentHashMap<String, FitnessDatabase>()

        private fun databaseName(accountName: String?): String {
            if (accountName == null) return DATABASE_NAME
            require(accountName.isNotEmpty() && '/' !in accountName && '\u0000' !in accountName) { "Invalid account name" }
            return DATABASE_NAME_ACCOUNT_PREFIX + accountName
        }

        fun getInstance(context: Context, accountName: String?): FitnessDatabase =
            instances.getOrPut(databaseName(accountName)) { FitnessDatabase(context.applicationContext, accountName) }

        fun getAccountNames(context: Context): List<String?> = context.databaseList().mapNotNull { name ->
            when {
                name == DATABASE_NAME -> listOf(null)
                name.startsWith(DATABASE_NAME_ACCOUNT_PREFIX) && listOf("-journal", "-wal", "-shm").none { name.endsWith(it) } ->
                    listOf(name.substring(DATABASE_NAME_ACCOUNT_PREFIX.length))
                else -> null
            }
        }.flatten()

        private fun encodeValues(values: Array<Value>): ByteArray {
            val parcel = Parcel.obtain()
            try {
                parcel.writeTypedArray(values, 0)
                return parcel.marshall()
            } finally {
                parcel.recycle()
            }
        }

        private fun decodeValues(bytes: ByteArray): Array<Value> {
            val parcel = Parcel.obtain()
            try {
                parcel.unmarshall(bytes, 0, bytes.size)
                parcel.setDataPosition(0)
                return parcel.createTypedArray(Value.CREATOR)!!.requireNoNulls()
            } finally {
                parcel.recycle()
            }
        }
    }
}
