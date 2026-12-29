/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.fitness.service

import com.google.android.gms.fitness.data.DataPoint
import com.google.android.gms.fitness.data.DataSource
import com.google.android.gms.fitness.data.DataType
import com.google.android.gms.fitness.data.Field
import com.google.android.gms.fitness.data.Value
import org.microg.gms.common.Constants
import java.util.concurrent.TimeUnit

internal val STEP_DATA_SOURCE: DataSource = DataSource.Builder()
    .setAppPackageName(Constants.GMS_PACKAGE_NAME)
    .setDataType(DataType.TYPE_STEP_COUNT_DELTA)
    .setType(DataSource.TYPE_DERIVED)
    .setStreamName("estimated_steps")
    .build()

internal val MERGE_STEP_DELTAS_DATA_SOURCE: DataSource = DataSource.Builder()
    .setAppPackageName(Constants.GMS_PACKAGE_NAME)
    .setDataType(DataType.TYPE_STEP_COUNT_DELTA)
    .setType(DataSource.TYPE_DERIVED)
    .setStreamName("merge_step_deltas")
    .build()

private val DERIVED_STEP_DELTA_IDENTIFIERS = setOf(STEP_DATA_SOURCE.streamIdentifier, MERGE_STEP_DELTAS_DATA_SOURCE.streamIdentifier)

internal val DataSource.isDerivedStepDeltas: Boolean
    get() = streamIdentifier in DERIVED_STEP_DELTA_IDENTIFIERS

internal val DataType.isStepCount: Boolean
    get() = name == DataType.TYPE_STEP_COUNT_DELTA.name || name == DataType.TYPE_STEP_COUNT_CUMULATIVE.name

internal fun cumulativeStepsDataPoint(dataSource: DataSource, steps: Int, startTimeNanos: Long, endTimeNanos: Long): DataPoint =
    DataPoint.builder(dataSource)
        .setIntValues(steps)
        .setTimeInterval(startTimeNanos, endTimeNanos, TimeUnit.NANOSECONDS)
        .build()

private val StoredDataPoint.steps: Int?
    get() = runCatching { values.firstOrNull()?.asInt() }.getOrNull()

private val StoredDataPoint.isBaseline: Boolean
    get() = startTimeNanos >= endTimeNanos

@Suppress("DEPRECATION")
private fun intValue(value: Int) = Value(Field.FORMAT_INT32, false, 0f, null, null, null, null, null).apply { setInt(value) }

private fun stepDelta(dataSource: DataSource, previous: StoredDataPoint?, current: StoredDataPoint, minStartTimeNanos: Long): StoredDataPoint? {
    if (previous == null || current.isBaseline) return null
    val currentSteps = current.steps ?: return null
    val previousSteps = previous.steps ?: return null
    val (startTimeNanos, steps) = if (current.startTimeNanos > previous.endTimeNanos || currentSteps < previousSteps) {
        // Counter was reset (reboot) since the previous sample
        maxOf(current.startTimeNanos, previous.endTimeNanos) to currentSteps
    } else {
        previous.endTimeNanos to currentSteps - previousSteps
    }
    if (steps <= 0) return null
    return StoredDataPoint(dataSource, current.dataSource, maxOf(startTimeNanos, minStartTimeNanos), current.endTimeNanos, arrayOf(intValue(steps)))
}

private fun FitnessDatabase.stepCounterDataSources() = getDataSources(listOf(DataType.TYPE_STEP_COUNT_CUMULATIVE))

internal fun FitnessDatabase.getStepDeltas(startTimeNanos: Long, endTimeNanos: Long, dataSource: DataSource = STEP_DATA_SOURCE): List<StoredDataPoint> {
    if (endTimeNanos <= startTimeNanos) return emptyList()
    return stepCounterDataSources().flatMap { counter ->
        val counterSources = listOf(counter)
        var previous = getDataPoints(Long.MIN_VALUE, startTimeNanos, dataSources = counterSources, limit = 1, descending = true).firstOrNull()
        getDataPoints(startTimeNanos, endTimeNanos, dataSources = counterSources).mapNotNull { current ->
            stepDelta(dataSource, previous, current, startTimeNanos).also { previous = current }
        }
    }.sortedBy { it.endTimeNanos }
}

internal fun FitnessDatabase.deleteDataPointsWithStepDeltas(
    startTimeNanos: Long,
    endTimeNanos: Long,
    dataTypes: Collection<DataType>? = null,
    dataSources: Collection<DataSource>? = null
) {
    if (endTimeNanos <= startTimeNanos) return
    val deleteAll = dataTypes == null && dataSources == null
    val deletesStepDeltas = deleteAll || dataTypes.orEmpty().any { it.name == DataType.TYPE_STEP_COUNT_DELTA.name } ||
            dataSources.orEmpty().any { it.isDerivedStepDeltas }
    val counters = stepCounterDataSources()
    val affectedCounters = if (deletesStepDeltas || dataTypes.orEmpty().any { it.name == DataType.TYPE_STEP_COUNT_CUMULATIVE.name }) {
        counters
    } else {
        val identifiers = dataSources.orEmpty().map { it.streamIdentifier }.toSet()
        counters.filter { it.streamIdentifier in identifiers }
    }
    val baselines = affectedCounters.mapNotNull { counter ->
        val lastDeleted = getDataPoints(startTimeNanos, endTimeNanos, dataSources = listOf(counter), limit = 1, descending = true).firstOrNull()
        lastDeleted?.steps?.let { counter to it }
    }
    if (deleteAll) {
        deleteDataPoints(startTimeNanos, endTimeNanos)
    } else {
        deleteDataPoints(
            startTimeNanos, endTimeNanos,
            dataTypes = dataTypes.orEmpty(),
            dataSources = dataSources.orEmpty().filterNot { it.isDerivedStepDeltas } + if (deletesStepDeltas) counters else emptyList()
        )
    }
    val baselineTimeNanos = minOf(endTimeNanos, TimeUnit.MILLISECONDS.toNanos(System.currentTimeMillis()))
    for ((counter, steps) in baselines) {
        insertDataPoints(counter, listOf(cumulativeStepsDataPoint(counter, steps, baselineTimeNanos, baselineTimeNanos)))
    }
}
