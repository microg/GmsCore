/*
 * SPDX-FileCopyrightText: 2023 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.fitness.service.history

import com.google.android.gms.fitness.service.FITNESS_FEATURES
import android.content.Context
import android.os.Parcel
import android.util.Log
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.internal.ConnectionInfo
import com.google.android.gms.common.internal.GetServiceRequest
import com.google.android.gms.common.internal.IGmsCallbacks
import com.google.android.gms.fitness.internal.IGoogleFitHistoryApi
import com.google.android.gms.common.api.Status
import com.google.android.gms.common.data.DataHolder
import com.google.android.gms.fitness.FitnessStatusCodes
import com.google.android.gms.fitness.data.Bucket
import com.google.android.gms.fitness.data.DataPoint
import com.google.android.gms.fitness.data.DataSet
import com.google.android.gms.fitness.data.DataSource
import com.google.android.gms.fitness.data.DataType
import com.google.android.gms.fitness.data.Field
import com.google.android.gms.fitness.data.RawBucket
import com.google.android.gms.fitness.data.RawDataPoint
import com.google.android.gms.fitness.data.RawDataSet
import com.google.android.gms.fitness.data.Value
import com.google.android.gms.fitness.request.DailyTotalRequest
import com.google.android.gms.fitness.request.DataDeleteRequest
import com.google.android.gms.fitness.request.DataInsertRequest
import com.google.android.gms.fitness.request.DataPointChangesRequest
import com.google.android.gms.fitness.request.DataReadRequest
import com.google.android.gms.fitness.request.DataSourceChangesRequest
import com.google.android.gms.fitness.request.DataUpdateListenerRegistrationRequest
import com.google.android.gms.fitness.request.DataUpdateListenerUnregistrationRequest
import com.google.android.gms.fitness.request.DataUpdateRequest
import com.google.android.gms.fitness.request.DebugInfoRequest
import com.google.android.gms.fitness.request.GetFileUriRequest
import com.google.android.gms.fitness.request.GetSyncInfoRequest
import com.google.android.gms.fitness.request.ReadRawRequest
import com.google.android.gms.fitness.request.ReadStatsRequest
import com.google.android.gms.fitness.request.SessionChangesRequest
import com.google.android.gms.fitness.request.DataReadResult
import com.google.android.gms.fitness.result.DailyTotalResult
import com.google.android.gms.fitness.result.DataPointChangesResult
import com.google.android.gms.fitness.result.DataSourceChangesResult
import com.google.android.gms.fitness.result.DataStatsResult
import com.google.android.gms.fitness.result.ReadRawResult
import com.google.android.gms.fitness.result.SessionChangesResult
import com.google.android.gms.fitness.service.FitnessDatabase
import com.google.android.gms.fitness.service.FitnessStepRecorder
import com.google.android.gms.fitness.service.STEP_DATA_SOURCE
import com.google.android.gms.fitness.service.StoredDataPoint
import com.google.android.gms.fitness.service.deleteDataPointsWithStepDeltas
import com.google.android.gms.fitness.service.enforceActivityRecognitionPermission
import com.google.android.gms.fitness.service.fitnessAccountName
import com.google.android.gms.fitness.service.getStepDeltas
import com.google.android.gms.fitness.service.isDerivedStepDeltas
import com.google.android.gms.fitness.service.isStepCount
import org.microg.gms.BaseService
import org.microg.gms.common.Constants
import org.microg.gms.common.GmsService
import org.microg.gms.common.PackageUtils
import org.microg.gms.utils.warnOnTransactionIssues
import java.util.Calendar
import java.util.concurrent.TimeUnit

private const val TAG = "FitHistoryBroker"

private val SUMMED_DATA_TYPES = setOf(
    DataType.TYPE_STEP_COUNT_DELTA,
    DataType.TYPE_DISTANCE_DELTA,
    DataType.TYPE_CALORIES_EXPENDED,
    DataType.TYPE_HYDRATION,
    DataType.TYPE_MOVE_MINUTES
).map { it.name }.toSet()

class FitHistoryBroker : BaseService(TAG, GmsService.FIT_HISTORY) {
    override fun handleServiceRequest(callback: IGmsCallbacks, request: GetServiceRequest, service: GmsService) {
        val packageName = PackageUtils.getAndCheckCallingPackage(this, request.packageName)
            ?: throw IllegalArgumentException("Missing package name")
        Log.d(TAG, "handleServiceRequest: packageName: $packageName")
        callback.onPostInitCompleteWithConnectionInfo(CommonStatusCodes.SUCCESS, FitHistoryBrokerImpl(applicationContext, request.account.fitnessAccountName, packageName).asBinder(),
            ConnectionInfo().apply {
                features = FITNESS_FEATURES
            })
    }
}

class FitHistoryBrokerImpl(
    private val context: Context,
    private val accountName: String?,
    private val packageName: String
) : IGoogleFitHistoryApi.Stub() {

    private val database: FitnessDatabase
        get() = FitnessDatabase.getInstance(context, accountName)

    override fun readData(request: DataReadRequest?) {
        Log.d(TAG, "readData: $request")
        if (request == null) return
        val dataTypes = request.dataTypes.orEmpty()
        val dataSources = request.dataSources.orEmpty()
        val aggregatedDataTypes = request.aggregatedDataTypes.orEmpty()
        val aggregatedDataSources = request.aggregatedDataSources.orEmpty()
        val requestedTypes = dataTypes + dataSources.map { it.dataType } + aggregatedDataTypes + aggregatedDataSources.map { it.dataType }
        if (requestedTypes.any { it.isStepCount }) {
            context.enforceActivityRecognitionPermission(packageName)
            // Make sure steps are recorded if the process was restarted
            FitnessStepRecorder.resume(context)
        }

        val aggregating = aggregatedDataTypes.isNotEmpty() || aggregatedDataSources.isNotEmpty()
        if (aggregating && (request.bucketDurationMillis <= 0 || request.bucketType != Bucket.TYPE_TIME ||
                    (aggregatedDataTypes + aggregatedDataSources.map { it.dataType }).any { it.name !in SUMMED_DATA_TYPES })
        ) {
            return request.callback.onPostResult(dataReadResult(Status(FitnessStatusCodes.AGGREGATION_NOT_SUPPORTED)))
        }

        val startTimeNanos = TimeUnit.MILLISECONDS.toNanos(request.startTimeMillis)
        val endTimeNanos = TimeUnit.MILLISECONDS.toNanos(request.endTimeMillis)
        val uniqueDataSources = mutableListOf<DataSource>()
        val rawDataSets = dataTypes.flatMap { dataType ->
            val points = database.readDataPoints(dataType, startTimeNanos, endTimeNanos)
            if (points.isEmpty()) {
                listOfNotNull(defaultDataSource(dataType)?.let { rawDataSet(it, emptyList(), uniqueDataSources) })
            } else {
                points.groupBy { it.dataSource.streamIdentifier }.values.map { rawDataSet(it.first().dataSource, it.limit(request.limit), uniqueDataSources) }
            }
        } + dataSources.map { dataSource ->
            rawDataSet(dataSource, database.readDataPoints(dataSource, startTimeNanos, endTimeNanos).limit(request.limit), uniqueDataSources)
        }
        val rawBuckets = if (aggregating) {
            val aggregates = aggregatedDataTypes.map { aggregateDataSource(it) to database.readDataPoints(it, startTimeNanos, endTimeNanos) } +
                    aggregatedDataSources.map { aggregateDataSource(it.dataType) to database.readDataPoints(it, startTimeNanos, endTimeNanos) }
            buildBuckets(request, aggregates, uniqueDataSources)
        } else {
            emptyList()
        }
        request.callback.onPostResult(dataReadResult(Status.SUCCESS).apply {
            this.rawDataSets = rawDataSets
            this.rawBuckets = rawBuckets
            this.uniqueDataSources = uniqueDataSources
        })
    }

    private fun FitnessDatabase.readDataPoints(dataType: DataType, startTimeNanos: Long, endTimeNanos: Long): List<StoredDataPoint> {
        val stored = getDataPoints(startTimeNanos, endTimeNanos, dataTypes = listOf(dataType))
        if (dataType.name != DataType.TYPE_STEP_COUNT_DELTA.name) return stored
        return (getStepDeltas(startTimeNanos, endTimeNanos) + stored).sortedBy { it.endTimeNanos }
    }

    private fun FitnessDatabase.readDataPoints(dataSource: DataSource, startTimeNanos: Long, endTimeNanos: Long): List<StoredDataPoint> =
        if (dataSource.isDerivedStepDeltas) {
            getStepDeltas(startTimeNanos, endTimeNanos, dataSource)
        } else {
            getDataPoints(startTimeNanos, endTimeNanos, dataSources = listOf(dataSource))
        }

    private fun List<StoredDataPoint>.limit(limit: Int) = if (limit > 0) take(limit) else this

    private fun defaultDataSource(dataType: DataType): DataSource? =
        STEP_DATA_SOURCE.takeIf { dataType.name == DataType.TYPE_STEP_COUNT_DELTA.name }

    private fun aggregateDataSource(dataType: DataType): DataSource = defaultDataSource(dataType) ?: DataSource.Builder()
        .setAppPackageName(Constants.GMS_PACKAGE_NAME)
        .setDataType(dataType)
        .setType(DataSource.TYPE_DERIVED)
        .setStreamName("aggregated")
        .build()

    private fun indexOf(dataSource: DataSource, uniqueDataSources: MutableList<DataSource>): Int {
        val index = uniqueDataSources.indexOfFirst { it.streamIdentifier == dataSource.streamIdentifier }
        if (index >= 0) return index
        uniqueDataSources.add(dataSource)
        return uniqueDataSources.size - 1
    }

    private fun rawDataSet(dataSource: DataSource, points: List<StoredDataPoint>, uniqueDataSources: MutableList<DataSource>) =
        RawDataSet(indexOf(dataSource, uniqueDataSources), points.map { point ->
            RawDataPoint(
                point.endTimeNanos,
                point.startTimeNanos,
                point.values,
                indexOf(point.dataSource, uniqueDataSources),
                point.originDataSource?.let { indexOf(it, uniqueDataSources) } ?: -1,
                0
            )
        })

    private fun dataReadResult(status: Status) = DataReadResult().apply {
        this.status = status
        rawDataSets = emptyList()
        rawBuckets = emptyList()
        uniqueDataSources = emptyList()
        batchCount = 1
    }

    private fun buildBuckets(
        request: DataReadRequest,
        aggregates: List<Pair<DataSource, List<StoredDataPoint>>>,
        uniqueDataSources: MutableList<DataSource>
    ): List<RawBucket> = buildList {
        var start = request.startTimeMillis
        while (start < request.endTimeMillis) {
            val end = if (start > Long.MAX_VALUE - request.bucketDurationMillis) {
                request.endTimeMillis
            } else {
                minOf(start + request.bucketDurationMillis, request.endTimeMillis)
            }
            val startNanos = TimeUnit.MILLISECONDS.toNanos(start)
            val endNanos = TimeUnit.MILLISECONDS.toNanos(end)
            val dataSets = aggregates.mapNotNull { (dataSource, points) ->
                val bucketPoints = points.filter { it.endTimeNanos > startNanos && it.endTimeNanos <= endNanos }
                if (bucketPoints.isEmpty()) return@mapNotNull null
                val sum = StoredDataPoint(dataSource, null, startNanos, endNanos, sumValues(dataSource.dataType, bucketPoints))
                rawDataSet(dataSource, listOf(sum), uniqueDataSources)
            }
            if (dataSets.isNotEmpty()) {
                add(RawBucket(start, end, null, 4, dataSets, Bucket.TYPE_TIME))
            }
            start = end
        }
    }

    @Suppress("DEPRECATION")
    private fun sumValues(dataType: DataType, points: List<StoredDataPoint>): Array<Value> =
        dataType.fields.mapIndexed { index, field ->
            val values = points.mapNotNull { it.values.getOrNull(index) }
            Value(field.format, false, 0f, null, null, null, null, null).apply {
                when (field.format) {
                    Field.FORMAT_INT32 -> setInt(values.sumOf { runCatching { it.asInt() }.getOrDefault(0) })
                    Field.FORMAT_FLOAT -> setFloat(values.sumOf { runCatching { it.asFloat().toDouble() }.getOrDefault(0.0) }.toFloat())
                }
            }
        }.toTypedArray()

    override fun insertData(request: DataInsertRequest?) {
        Log.d(TAG, "insertData: $request")
        if (request == null) return
        val dataSet = request.dataSet
        if (dataSet != null) {
            if (dataSet.dataSource.dataType.isStepCount) context.enforceActivityRecognitionPermission(packageName)
            database.insertDataPoints(dataSet.dataSource, dataSet.dataPoints)
        }
        request.callback?.onResult(Status.SUCCESS)
    }

    override fun deleteData(request: DataDeleteRequest?) {
        Log.d(TAG, "deleteData: $request")
        if (request == null) return
        val deletesSteps = request.deleteAllData ||
                request.dataTypes.orEmpty().any { it.isStepCount } ||
                request.dataSources.orEmpty().any { it.dataType.isStepCount }
        if (deletesSteps) context.enforceActivityRecognitionPermission(packageName)
        val startTimeNanos = TimeUnit.MILLISECONDS.toNanos(request.startTimeMillis)
        val endTimeNanos = TimeUnit.MILLISECONDS.toNanos(request.endTimeMillis)
        if (request.deleteAllData) {
            database.deleteDataPointsWithStepDeltas(startTimeNanos, endTimeNanos)
        } else {
            database.deleteDataPointsWithStepDeltas(startTimeNanos, endTimeNanos, request.dataTypes.orEmpty(), request.dataSources.orEmpty())
        }
        request.callback?.onResult(Status.SUCCESS)
    }

    override fun getSyncInfo(request: GetSyncInfoRequest) {
        Log.d(TAG, "Not implemented getSyncInfo: $request")
    }

    override fun readStats(request: ReadStatsRequest?) {
        Log.d(TAG, "Not implemented readStats: $request")
        request?.callback?.onResult(DataStatsResult().apply {
            status = Status.SUCCESS
            dataSourceStatsResultList = emptyList()
        })
    }

    override fun readRaw(request: ReadRawRequest?) {
        Log.d(TAG, "Not implemented readRaw: $request")
        request?.callback?.onResult(ReadRawResult().apply {
            dataHolder = DataHolder.empty(CommonStatusCodes.SUCCESS)
            dataHolders = emptyList()
        })
    }

    override fun getDailyTotal(request: DailyTotalRequest?) {
        Log.d(TAG, "getDailyTotal: $request")
        val dataType = request?.dataType
        if (dataType == null || dataType.name !in SUMMED_DATA_TYPES) {
            request?.callback?.onResult(DailyTotalResult(Status(FitnessStatusCodes.AGGREGATION_NOT_SUPPORTED), null))
            return
        }
        if (dataType.isStepCount) {
            context.enforceActivityRecognitionPermission(packageName)
            FitnessStepRecorder.resume(context)
        }
        val startTimeMillis = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val endTimeMillis = System.currentTimeMillis()
        val points = database.readDataPoints(dataType, TimeUnit.MILLISECONDS.toNanos(startTimeMillis), TimeUnit.MILLISECONDS.toNanos(endTimeMillis))
        val dataSource = aggregateDataSource(dataType)
        val total = DataSet.builder(dataSource)
        if (points.isNotEmpty()) {
            val sums = sumValues(dataType, points)
            val point = DataPoint.create(dataSource).setTimeInterval(startTimeMillis, endTimeMillis, TimeUnit.MILLISECONDS)
            dataType.fields.forEachIndexed { index, field ->
                when (field.format) {
                    Field.FORMAT_INT32 -> point.getValue(field).setInt(sums[index].asInt())
                    Field.FORMAT_FLOAT -> point.getValue(field).setFloat(sums[index].asFloat())
                }
            }
            total.add(point)
        }
        request.callback?.onResult(DailyTotalResult(Status.SUCCESS, total.build()))
    }

    override fun insertDataPrivileged(request: DataInsertRequest?) {
        Log.d(TAG, "Not implemented insertDataPrivileged: $request")
    }

    override fun updateData(request: DataUpdateRequest?) {
        Log.d(TAG, "Not implemented updateData: $request")
    }

    override fun registerDataUpdateListener(request: DataUpdateListenerRegistrationRequest?) {
        Log.d(TAG, "Not implemented registerDataUpdateListener: $request")
    }

    override fun unregisterDataUpdateListener(request: DataUpdateListenerUnregistrationRequest?) {
        Log.d(TAG, "Not implemented unregisterDataUpdateListener: $request")
    }

    override fun getFileUri(request: GetFileUriRequest?) {
        Log.d(TAG, "Not implemented getFileUri: $request")
    }

    override fun getDebugInfo(request: DebugInfoRequest?) {
        Log.d(TAG, "Not implemented getDebugInfo: $request")
    }

    override fun getDataPointChanges(request: DataPointChangesRequest?) {
        Log.d(TAG, "Not implemented getDataPointChanges: $request")
        request?.callback?.onResult(DataPointChangesResult().apply { dataHolder = DataHolder.empty(CommonStatusCodes.SUCCESS) })
    }

    override fun getSessionChanges(request: SessionChangesRequest?) {
        Log.d(TAG, "Not implemented getSessionChanges: $request")
        request?.callback?.onResult(SessionChangesResult().apply { dataHolder = DataHolder.empty(CommonStatusCodes.SUCCESS) })
    }

    override fun getDataSourceChanges(request: DataSourceChangesRequest?) {
        Log.d(TAG, "Not implemented getDataSourceChanges: $request")
        request?.callback?.onResult(DataSourceChangesResult().apply { dataHolder = DataHolder.empty(CommonStatusCodes.SUCCESS) })
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
        warnOnTransactionIssues(code, reply, flags, TAG) { super.onTransact(code, data, reply, flags) }
}
