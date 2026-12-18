/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.fitness.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build.VERSION.SDK_INT
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.fitness.data.DataSource
import com.google.android.gms.fitness.data.DataType
import com.google.android.gms.fitness.data.Device
import com.google.android.gms.fitness.data.Subscription
import org.microg.gms.auth.AuthConstants
import org.microg.gms.common.Constants
import java.util.Collections
import java.util.concurrent.TimeUnit

private const val TAG = "FitnessStepRecorder"
private const val LEGACY_ACTIVITY_RECOGNITION_PERMISSION = "com.google.android.gms.permission.ACTIVITY_RECOGNITION"

@Volatile
private var stepCounterDataSource: DataSource? = null

private fun Context.stepCounterDataSource(sensor: Sensor): DataSource = stepCounterDataSource ?: DataSource.Builder()
    .setAppPackageName(Constants.GMS_PACKAGE_NAME)
    .setDataType(DataType.TYPE_STEP_COUNT_CUMULATIVE)
    .setType(DataSource.TYPE_RAW)
    .setDevice(Device.getLocalDevice(applicationContext))
    .setStreamName(sensor.name)
    .build()
    .also { stepCounterDataSource = it }

private fun Context.stepCounterSensor(): Sensor? =
    (getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)

private fun Context.stepCounterDataSource(): DataSource? = stepCounterDataSource ?: stepCounterSensor()?.let { stepCounterDataSource(it) }

private fun Context.stepDataSources() = listOfNotNull(stepCounterDataSource(), MERGE_STEP_DELTAS_DATA_SOURCE, STEP_DATA_SOURCE)

internal val android.accounts.Account?.fitnessAccountName: String?
    get() = this?.name?.takeIf { it.isNotEmpty() && it != AuthConstants.DEFAULT_ACCOUNT }

internal fun Context.enforceActivityRecognitionPermission(packageName: String) {
    val permission = if (SDK_INT >= 29) {
        Manifest.permission.ACTIVITY_RECOGNITION
    } else {
        LEGACY_ACTIVITY_RECOGNITION_PERMISSION
    }
    if (packageManager.checkPermission(permission, packageName) != PackageManager.PERMISSION_GRANTED) {
        throw SecurityException("$packageName does not hold $permission")
    }
}

private val COALESCE_INTERVAL_NANOS = TimeUnit.MINUTES.toNanos(1)

private fun canCoalesce(startTimeNanos: Long, endTimeNanos: Long, bootTimeNanos: Long, nowNanos: Long): Boolean =
    startTimeNanos < endTimeNanos && endTimeNanos >= bootTimeNanos && endTimeNanos <= nowNanos &&
            endTimeNanos / COALESCE_INTERVAL_NANOS == nowNanos / COALESCE_INTERVAL_NANOS

private class StepEventListener(
    private val dataSource: DataSource,
    private val databases: () -> Collection<FitnessDatabase>,
    private val pendingBaselines: MutableSet<FitnessDatabase>
) : SensorEventListener {
    @Volatile
    private var lastRawSteps = -1L

    fun recordBaseline(database: FitnessDatabase) {
        val rawSteps = lastRawSteps
        if (rawSteps < 0) {
            pendingBaselines.add(database)
            return
        }
        val nowNanos = TimeUnit.MILLISECONDS.toNanos(System.currentTimeMillis())
        database.insertDataPoints(dataSource, listOf(cumulativeStepsDataPoint(dataSource, rawSteps.toInt(), nowNanos, nowNanos)))
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_STEP_COUNTER) return
        val value = event.values.firstOrNull()?.takeIf { it.isFinite() } ?: return
        val rawSteps = value.toLong().coerceAtMost(Int.MAX_VALUE.toLong())
        if (rawSteps < 0) return
        val changed = rawSteps != lastRawSteps
        if (!changed && pendingBaselines.isEmpty()) return
        lastRawSteps = rawSteps
        val nowNanos = TimeUnit.MILLISECONDS.toNanos(System.currentTimeMillis())
        val bootTimeNanos = nowNanos - SystemClock.elapsedRealtimeNanos()
        val targets = if (changed) databases() else synchronized(pendingBaselines) { pendingBaselines.toList() }
        for (database in targets) {
            try {
                if (pendingBaselines.remove(database)) {
                    database.insertDataPoints(dataSource, listOf(cumulativeStepsDataPoint(dataSource, rawSteps.toInt(), nowNanos, nowNanos)))
                } else {
                    database.insertOrReplaceLatestDataPoint(
                        dataSource, cumulativeStepsDataPoint(dataSource, rawSteps.toInt(), bootTimeNanos, nowNanos)
                    ) { startTimeNanos, endTimeNanos -> canCoalesce(startTimeNanos, endTimeNanos, bootTimeNanos, nowNanos) }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to record step counter event for ${database.accountName}", e)
            }
        }
    }
}

internal object FitnessStepRecorder {
    private var listener : StepEventListener? = null
    private var sensorManager: SensorManager? = null
    private var sensorThread: HandlerThread? = null
    private var registered = false

    @Volatile
    private var recordingDatabases: Map<String?, FitnessDatabase>? = null

    private val pendingBaselines: MutableSet<FitnessDatabase> = Collections.synchronizedSet(HashSet())

    private fun database(context: Context, accountName: String?): FitnessDatabase =
        FitnessDatabase.getInstance(context, accountName)

    private fun ensureRecordingDatabases(context: Context): Map<String?, FitnessDatabase> = recordingDatabases
        ?: FitnessDatabase.getAccountNames(context)
            .map { database(context, it) }
            .filter { runCatching { it.hasSubscriptions(dataType = DataType.TYPE_STEP_COUNT_DELTA) }.getOrDefault(false) }
            .associateBy { it.accountName }
            .also { recordingDatabases = it }

    private fun updateRecordingDatabase(context: Context, database: FitnessDatabase) {
        val current = ensureRecordingDatabases(context)
        recordingDatabases = if (database.hasSubscriptions(dataType = DataType.TYPE_STEP_COUNT_DELTA)) {
            if (database.accountName !in current) listener?.recordBaseline(database) ?: pendingBaselines.add(database)
            current + (database.accountName to database)
        } else {
            pendingBaselines.remove(database)
            current - database.accountName
        }
    }

    private fun ensureListener(context: Context, sensor: Sensor): StepEventListener = listener
        ?: StepEventListener(context.stepCounterDataSource(sensor), { recordingDatabases?.values.orEmpty() }, pendingBaselines)
            .also { listener = it }

    @Synchronized
    private fun start(context: Context): Boolean {
        if (registered) return true
        val appContext = context.applicationContext
        if (!appContext.ensureActivityRecognitionPermission()) return false
        val manager = (appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager) ?: return false
        val sensor = manager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) ?: return false
        val thread = sensorThread ?: HandlerThread(TAG).also { it.start(); sensorThread = it }
        return try {
            manager.registerListener(ensureListener(appContext, sensor), sensor, SensorManager.SENSOR_DELAY_NORMAL, Handler(thread.looper)).also { success ->
                registered = success
                sensorManager = manager.takeIf { success }
                if (!success) {
                    sensorThread?.quitSafely()
                    sensorThread = null
                }
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Activity recognition permission is missing", e)
            sensorThread?.quitSafely()
            sensorThread = null
            false
        }
    }

    @Synchronized
    private fun stop() {
        if (registered) listener?.let { sensorManager?.unregisterListener(it) }
        registered = false
        sensorManager = null
        sensorThread?.quitSafely()
        sensorThread = null
    }

    @Synchronized
    fun resume(context: Context) {
        if (ensureRecordingDatabases(context).isNotEmpty()) start(context)
    }

    @Synchronized
    fun subscribe(context: Context, accountName: String?, packageName: String, subscription: Subscription): Boolean {
        if (!start(context)) return false
        val database = database(context, accountName)
        database.addDataSources(context.stepDataSources())
        database.putSubscription(packageName, subscription)
        updateRecordingDatabase(context, database)
        return true
    }

    @Synchronized
    fun unsubscribe(context: Context, accountName: String?, packageName: String, dataType: DataType?, dataSource: DataSource?) {
        val database = database(context, accountName)
        database.deleteSubscriptions(packageName, dataType, dataSource)
        updateRecordingDatabase(context, database)
        if (ensureRecordingDatabases(context).isEmpty()) stop()
    }

    @Synchronized
    fun subscriptions(context: Context, accountName: String?, packageName: String, dataType: DataType?): List<Subscription> =
        database(context, accountName).getSubscriptions(packageName, dataType)
}
