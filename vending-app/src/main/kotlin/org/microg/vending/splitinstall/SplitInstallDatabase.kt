/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.vending.splitinstall

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

internal enum class SplitPhase(val clientStatus: Int) {
    QUEUED(1), DOWNLOADING(2), NATIVE_CREATING(4), STAGING(4), COMMIT_REQUESTED(4), WAIT_CONFIRMATION(4), VERIFYING_RESULT(4), CANCEL_REQUESTED(9), INSTALLED(5), FAILED(6), CANCELED(7);

    val terminal: Boolean get() = this == INSTALLED || this == FAILED || this == CANCELED
}

internal enum class SplitTaskState { PENDING, CLAIMED, BLOCKED_USER, FAILED }

internal enum class SplitTargetKind { MODULE, LANGUAGE }

internal data class SplitTarget(val kind: SplitTargetKind, val name: String)

internal data class SplitInstallation(val packageName: String, val firstInstallTime: Long)

internal data class SplitSnapshot(val packageName: String, val version: Long, val firstInstallTime: Long) {
    val installation: SplitInstallation get() = SplitInstallation(packageName, firstInstallTime)
}

internal data class SplitSession(
    val id: Int = 0,
    val snapshot: SplitSnapshot,
    val deferred: Boolean = false,
    val removal: Boolean = false,
    val targets: List<SplitTarget>,
    val requestedSplits: List<String> = emptyList(),
    val addSplits: List<String> = emptyList(),
    val removeSplits: List<String> = emptyList(),
    val phase: SplitPhase = SplitPhase.QUEUED,
    val errorCode: Int = 0,
    val nativeId: Int? = null,
    val attempt: String? = null,
    val deadline: Long = 0,
    val createdAt: Long,
    val finishedAt: Long? = null,
    val revision: Int = 0,
    val publishedRevision: Int = 0,
    val confirmationKey: String? = null,
    val intentRevision: Long = 0,
    val missingSince: Long = 0,
    val bytesDownloaded: Long = 0,
    val totalBytesToDownload: Long = 0
)

internal data class SplitTask(
    val snapshot: SplitSnapshot,
    val target: SplitTarget,
    val remove: Boolean,
    val revision: Long,
    val state: SplitTaskState = SplitTaskState.PENDING,
    val sessionId: Int? = null,
    val tries: Int = 0,
    val runAt: Long = 0,
    val errorCode: Int = 0
)

internal data class SplitRemovalMarker(val snapshot: SplitSnapshot, val name: String, val revision: Long)

internal class SplitInstallDatabase private constructor(context: Context) : SQLiteOpenHelper(context, DATABASE_NAME, null, 1) {

    private var revisionFloor = 0L

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE split_session (
                session_id INTEGER PRIMARY KEY AUTOINCREMENT,
                package_name TEXT NOT NULL,
                version_code INTEGER NOT NULL,
                first_install_time INTEGER NOT NULL,
                deferred INTEGER NOT NULL,
                removal INTEGER NOT NULL,
                targets TEXT NOT NULL,
                requested_splits TEXT NOT NULL DEFAULT '[]',
                add_splits TEXT NOT NULL,
                remove_splits TEXT NOT NULL,
                phase TEXT NOT NULL,
                error_code INTEGER NOT NULL,
                native_session_id INTEGER,
                attempt_token TEXT,
                deadline INTEGER NOT NULL,
                created_at INTEGER NOT NULL,
                finished_at INTEGER,
                revision INTEGER NOT NULL,
                published_revision INTEGER NOT NULL,
                confirmation_key TEXT,
                intent_revision INTEGER NOT NULL,
                missing_since INTEGER NOT NULL,
                bytes_downloaded INTEGER NOT NULL DEFAULT 0,
                total_bytes_to_download INTEGER NOT NULL DEFAULT 0,
                CHECK (session_id BETWEEN 1 AND 2147483647),
                CHECK ((finished_at IS NOT NULL) = (phase IN ('INSTALLED', 'FAILED', 'CANCELED')))
            )
            """.trimIndent()
        )
        db.execSQL("CREATE UNIQUE INDEX split_session_active ON split_session(package_name) WHERE finished_at IS NULL")
        db.execSQL("CREATE INDEX split_session_snapshot ON split_session(package_name, version_code, first_install_time)")
        db.execSQL(
            """
            CREATE TABLE split_deferred_task (
                package_name TEXT NOT NULL,
                version_code INTEGER NOT NULL,
                first_install_time INTEGER NOT NULL,
                target_kind TEXT NOT NULL,
                target_name TEXT NOT NULL,
                remove_requested INTEGER NOT NULL,
                revision INTEGER NOT NULL,
                state TEXT NOT NULL,
                claimed_session_id INTEGER,
                attempt_count INTEGER NOT NULL,
                next_run_at INTEGER NOT NULL,
                last_error INTEGER NOT NULL,
                PRIMARY KEY (package_name, version_code, first_install_time, target_kind, target_name)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX split_deferred_due ON split_deferred_task(state, next_run_at)")
        db.execSQL("CREATE INDEX split_deferred_claim ON split_deferred_task(claimed_session_id)")
        db.execSQL(
            """
            CREATE TABLE split_removal_marker (
                package_name TEXT NOT NULL,
                version_code INTEGER NOT NULL,
                first_install_time INTEGER NOT NULL,
                split_name TEXT NOT NULL,
                revision INTEGER NOT NULL,
                PRIMARY KEY (package_name, version_code, first_install_time, split_name)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE split_uninstall_cleanup (
                package_name TEXT NOT NULL,
                first_install_time INTEGER NOT NULL,
                PRIMARY KEY (package_name, first_install_time)
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("Unsupported split install database upgrade: $oldVersion to $newVersion")
    }

    fun <T> transaction(block: Transaction.() -> T): T {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            val result = Transaction(db).block()
            db.setTransactionSuccessful()
            return result
        } finally {
            db.endTransaction()
        }
    }

    internal inner class Transaction internal constructor(private val db: SQLiteDatabase) {
        fun session(id: Int): SplitSession? = read("split_session", "session_id=?", arrayOf(id.toString()), row = ::readSession).singleOrNull()

        fun sessions(installation: SplitInstallation): List<SplitSession> = read("split_session", INSTALLATION, installation.args(), "session_id", row = ::readSession)

        fun installations(packageName: String): List<SplitInstallation> = db.rawQuery(
            """
            SELECT first_install_time FROM split_session WHERE package_name=?
            UNION SELECT first_install_time FROM split_deferred_task WHERE package_name=?
            UNION SELECT first_install_time FROM split_removal_marker WHERE package_name=?
            ORDER BY first_install_time
            """.trimIndent(), arrayOf(packageName, packageName, packageName)
        ).use { rows ->
            buildList {
                while (rows.moveToNext()) add(SplitInstallation(packageName, rows.getLong(0)))
            }
        }

        fun active(packageName: String): SplitSession? = read("split_session", ACTIVE_PACKAGE, arrayOf(packageName), row = ::readSession).singleOrNull()

        fun activeSessionIdentity(packageName: String): Pair<Int, Long>? = db.rawQuery(
            "SELECT session_id, first_install_time FROM split_session WHERE $ACTIVE_PACKAGE", arrayOf(packageName)
        ).use { row -> if (row.moveToFirst()) row.getInt(0) to row.getLong(1) else null }

        fun hasActiveSession(packageName: String): Boolean = db.rawQuery(
            "SELECT 1 FROM split_session WHERE $ACTIVE_PACKAGE LIMIT 1", arrayOf(packageName)
        ).use { it.moveToFirst() }

        fun hasActiveSession(installation: SplitInstallation): Boolean = db.rawQuery(
            "SELECT 1 FROM split_session WHERE $INSTALLATION AND finished_at IS NULL LIMIT 1", installation.args()
        ).use { it.moveToFirst() }

        fun activeSessions(): List<SplitSession> = read("split_session", "finished_at IS NULL", row = ::readSession)

        fun unpublishedSessionIds(): List<Int> = read("split_session", "revision > published_revision", columns = arrayOf("session_id")) {
            it.getInt(0)
        }

        fun finishedNativeSessionKeys(): List<Triple<Int, Int, String>> = read(
            "split_session", "finished_at IS NOT NULL AND native_session_id IS NOT NULL AND attempt_token IS NOT NULL", columns = arrayOf("session_id", "native_session_id", "attempt_token")
        ) { Triple(it.getInt(0), it.getInt(1), it.getString(2)) }

        fun hasSessions(): Boolean = db.rawQuery("SELECT 1 FROM split_session LIMIT 1", null).use { it.moveToFirst() }

        fun sessionIds(): Set<Int> = db.query("split_session", arrayOf("session_id"), null, null, null, null, null).use { row ->
            buildSet { while (row.moveToNext()) add(row.getInt(0)) }
        }

        fun insertSession(session: SplitSession): SplitSession {
            require(session.id == 0)
            val id = db.insertOrThrow("split_session", null, session.values())
            check(id in 1L..Int.MAX_VALUE.toLong())
            return session.copy(id = id.toInt())
        }

        fun updateSession(session: SplitSession) {
            check(db.update("split_session", session.values(), "session_id=?", arrayOf(session.id.toString())) == 1)
        }

        fun markSessionPublished(id: Int, revision: Int) {
            db.update(
                "split_session", ContentValues().apply { put("published_revision", revision) }, "session_id=? AND published_revision<?", arrayOf(id.toString(), revision.toString())
            )
        }

        fun tasks(snapshot: SplitSnapshot): List<SplitTask> = read("split_deferred_task", SNAPSHOT, snapshot.args(), row = ::readTask)

        fun claimableTasks(connected: Boolean): List<SplitTask> = db.rawQuery(
            """
            SELECT t.* FROM split_deferred_task t
            WHERE $UNBLOCKED_PENDING_TASK AND (CAST(? AS INTEGER) <> 0 OR t.remove_requested <> 0)
            ORDER BY t.next_run_at, t.revision
            """.trimIndent(), arrayOf(SplitTaskState.PENDING.name, if (connected) "1" else "0")
        ).use { row -> buildList { while (row.moveToNext()) add(readTask(row)) } }

        fun pendingBatchTasks(first: SplitTask): List<SplitTask> = read(
            "split_deferred_task",
            "$SNAPSHOT AND state=? AND revision=? AND (remove_requested <> 0)=CAST(? AS INTEGER)",
            first.snapshot.args() + arrayOf(SplitTaskState.PENDING.name, first.revision.toString(), if (first.remove) "1" else "0"),
            row = ::readTask
        )

        fun nextDeferredWakeAt(connected: Boolean, offlineRecheckAt: Long): Long? = db.rawQuery(
            """
            SELECT MIN(CASE WHEN CAST(? AS INTEGER) <> 0 OR t.remove_requested <> 0 THEN t.next_run_at
                            ELSE MAX(t.next_run_at, CAST(? AS INTEGER)) END)
            FROM split_deferred_task t
            WHERE $UNBLOCKED_PENDING_TASK
            """.trimIndent(), arrayOf(if (connected) "1" else "0", offlineRecheckAt.toString(), SplitTaskState.PENDING.name)
        ).use { row -> if (row.moveToFirst() && !row.isNull(0)) row.getLong(0) else null }

        fun claimedTasks(sessionId: Int): List<SplitTask> = read("split_deferred_task", "claimed_session_id=?", arrayOf(sessionId.toString()), row = ::readTask)

        fun putTask(task: SplitTask) {
            val values = task.snapshot.values().apply {
                put("target_kind", task.target.kind.name)
                put("target_name", task.target.name)
                put("remove_requested", task.remove)
                put("revision", task.revision)
                put("state", task.state.name)
                put("claimed_session_id", task.sessionId)
                put("attempt_count", task.tries)
                put("next_run_at", task.runAt)
                put("last_error", task.errorCode)
            }
            if (db.update("split_deferred_task", values, TASK_KEY, task.args()) == 0) {
                db.insertOrThrow("split_deferred_task", null, values)
            }
        }

        fun deleteTask(task: SplitTask) {
            db.delete("split_deferred_task", "$TASK_KEY AND revision=?", task.args() + task.revision.toString())
        }

        fun markers(snapshot: SplitSnapshot): List<SplitRemovalMarker> = read("split_removal_marker", SNAPSHOT, snapshot.args()) {
            SplitRemovalMarker(snapshot, it.string("split_name"), it.long("revision"))
        }

        fun putMarker(marker: SplitRemovalMarker) {
            val values = marker.snapshot.values().apply {
                put("split_name", marker.name)
                put("revision", marker.revision)
            }
            if (db.update("split_removal_marker", values, MARKER_KEY, marker.snapshot.args() + marker.name) == 0) {
                db.insertOrThrow("split_removal_marker", null, values)
            }
        }

        fun deleteMarker(marker: SplitRemovalMarker) {
            db.delete(
                "split_removal_marker", "$MARKER_KEY AND revision=?", marker.snapshot.args() + arrayOf(marker.name, marker.revision.toString())
            )
        }

        fun deleteStale(snapshot: SplitSnapshot) {
            val selection = "package_name=? AND (version_code<>? OR first_install_time<>?)"
            db.delete("split_deferred_task", selection, snapshot.args())
            db.delete("split_removal_marker", selection, snapshot.args())
        }

        fun putUninstallCleanup(installation: SplitInstallation) {
            val values = ContentValues().apply {
                put("package_name", installation.packageName)
                put("first_install_time", installation.firstInstallTime)
            }
            db.insertWithOnConflict("split_uninstall_cleanup", null, values, SQLiteDatabase.CONFLICT_IGNORE)
        }

        fun uninstallCleanups(): List<SplitInstallation> = read("split_uninstall_cleanup", order = "package_name, first_install_time") {
            SplitInstallation(it.string("package_name"), it.long("first_install_time"))
        }

        fun hasUninstallCleanup(installation: SplitInstallation): Boolean =
            db.query("split_uninstall_cleanup", arrayOf("package_name"), INSTALLATION, installation.args(), null, null, null).use { it.moveToFirst() }

        fun deleteUninstallCleanup(installation: SplitInstallation) {
            db.delete("split_uninstall_cleanup", INSTALLATION, installation.args())
        }

        fun deleteTasksAndMarkers(installation: SplitInstallation) {
            db.delete("split_deferred_task", INSTALLATION, installation.args())
            db.delete("split_removal_marker", INSTALLATION, installation.args())
        }

        fun deleteExpired(cutoff: Long) {
            db.delete(
                "split_session", """
                finished_at < ?
                AND NOT EXISTS (
                    SELECT 1 FROM split_deferred_task WHERE claimed_session_id=split_session.session_id
                )
                AND NOT EXISTS (
                    SELECT 1 FROM split_uninstall_cleanup
                    WHERE package_name=split_session.package_name AND first_install_time=split_session.first_install_time
                )
                """.trimIndent(), arrayOf(cutoff.toString())
            )
        }

        fun nextRevision(): Long {
            val last = db.rawQuery(
                """
                SELECT MAX(value) FROM (
                    SELECT MAX(revision) AS value FROM split_deferred_task
                    UNION ALL SELECT MAX(revision) FROM split_removal_marker
                    UNION ALL SELECT MAX(intent_revision) FROM split_session
                )
                """.trimIndent(), null
            ).use { row -> if (row.moveToFirst()) row.getLong(0) else 0L }
            revisionFloor = maxOf(System.currentTimeMillis(), revisionFloor, last) + 1
            return revisionFloor
        }

        private fun <T> read(
            table: String, selection: String? = null, args: Array<String>? = null, order: String? = null, columns: Array<String>? = null, row: (Cursor) -> T
        ): List<T> = db.query(table, columns, selection, args, null, null, order).use { cursor ->
            buildList { while (cursor.moveToNext()) add(row(cursor)) }
        }
    }

    companion object {
        private const val DATABASE_NAME = "split_install.db"
        private const val ACTIVE_PACKAGE = "package_name=? AND finished_at IS NULL"
        private const val INSTALLATION = "package_name=? AND first_install_time=?"
        private const val SNAPSHOT = "package_name=? AND version_code=? AND first_install_time=?"
        private const val TASK_KEY = "$SNAPSHOT AND target_kind=? AND target_name=?"
        private const val MARKER_KEY = "$SNAPSHOT AND split_name=?"
        private const val UNBLOCKED_PENDING_TASK = """
            t.state=?
            AND NOT EXISTS (
                SELECT 1 FROM split_session s WHERE s.package_name=t.package_name AND s.finished_at IS NULL
            )
            AND NOT EXISTS (
                SELECT 1 FROM split_uninstall_cleanup u
                WHERE u.package_name=t.package_name AND u.first_install_time=t.first_install_time
            )
        """

        @Volatile
        private var instance: SplitInstallDatabase? = null

        fun get(context: Context): SplitInstallDatabase = instance ?: synchronized(this) {
            instance ?: SplitInstallDatabase(context.applicationContext).also { instance = it }
        }

        fun existing(context: Context): SplitInstallDatabase? = if (context.getDatabasePath(DATABASE_NAME).isFile) get(context) else null
    }
}

private fun SplitSnapshot.args(): Array<String> = arrayOf(packageName, version.toString(), firstInstallTime.toString())

private fun SplitInstallation.args(): Array<String> = arrayOf(packageName, firstInstallTime.toString())

private fun SplitTask.args(): Array<String> = snapshot.args() + arrayOf(target.kind.name, target.name)

private fun SplitSnapshot.values() = ContentValues().apply {
    put("package_name", packageName)
    put("version_code", version)
    put("first_install_time", firstInstallTime)
}

private fun SplitSession.values() = snapshot.values().apply {
    put("deferred", deferred)
    put("removal", removal)
    put("targets", JSONArray().apply {
        targets.forEach { put(JSONObject().put("kind", it.kind.name).put("name", it.name)) }
    }.toString())
    put("requested_splits", JSONArray(requestedSplits).toString())
    put("add_splits", JSONArray(addSplits).toString())
    put("remove_splits", JSONArray(removeSplits).toString())
    put("phase", phase.name)
    put("error_code", errorCode)
    put("native_session_id", nativeId)
    put("attempt_token", attempt)
    put("deadline", deadline)
    put("created_at", createdAt)
    put("finished_at", finishedAt)
    put("revision", revision)
    put("published_revision", publishedRevision)
    put("confirmation_key", confirmationKey)
    put("intent_revision", intentRevision)
    put("missing_since", missingSince)
    put("bytes_downloaded", bytesDownloaded)
    put("total_bytes_to_download", totalBytesToDownload)
}

private fun readSession(row: Cursor): SplitSession {
    val targets = JSONArray(row.string("targets"))
    return SplitSession(
        id = row.int("session_id"),
        snapshot = row.snapshot(),
        deferred = row.int("deferred") != 0,
        removal = row.int("removal") != 0,
        targets = List(targets.length()) { index ->
            val target = targets.getJSONObject(index)
            SplitTarget(SplitTargetKind.valueOf(target.getString("kind")), target.getString("name"))
        },
        requestedSplits = row.strings("requested_splits"),
        addSplits = row.strings("add_splits"),
        removeSplits = row.strings("remove_splits"),
        phase = SplitPhase.valueOf(row.string("phase")),
        errorCode = row.int("error_code"),
        nativeId = row.nullableLong("native_session_id")?.toInt(),
        attempt = row.nullableString("attempt_token"),
        deadline = row.long("deadline"),
        createdAt = row.long("created_at"),
        finishedAt = row.nullableLong("finished_at"),
        revision = row.int("revision"),
        publishedRevision = row.int("published_revision"),
        confirmationKey = row.nullableString("confirmation_key"),
        intentRevision = row.long("intent_revision"),
        missingSince = row.long("missing_since"),
        bytesDownloaded = row.long("bytes_downloaded"),
        totalBytesToDownload = row.long("total_bytes_to_download")
    )
}

private fun readTask(row: Cursor) = SplitTask(
    snapshot = row.snapshot(),
    target = SplitTarget(SplitTargetKind.valueOf(row.string("target_kind")), row.string("target_name")),
    remove = row.int("remove_requested") != 0,
    revision = row.long("revision"),
    state = SplitTaskState.valueOf(row.string("state")),
    sessionId = row.nullableLong("claimed_session_id")?.toInt(),
    tries = row.int("attempt_count"),
    runAt = row.long("next_run_at"),
    errorCode = row.int("last_error")
)

private fun Cursor.snapshot() = SplitSnapshot(string("package_name"), long("version_code"), long("first_install_time"))

private fun Cursor.string(name: String): String = getString(getColumnIndexOrThrow(name))

private fun Cursor.int(name: String): Int = getInt(getColumnIndexOrThrow(name))

private fun Cursor.long(name: String): Long = getLong(getColumnIndexOrThrow(name))

private fun Cursor.nullableLong(name: String): Long? = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getLong(it) }

private fun Cursor.nullableString(name: String): String? = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getString(it) }

private fun Cursor.strings(name: String): List<String> {
    val values = JSONArray(string(name))
    return List(values.length()) { values.getString(it) }
}
