package com.ccwatchdog.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

/** Сеанс записи (поездка/лог). [endedAtMillis] == null — запись идёт или была прервана. */
@Entity(tableName = "recording_session")
data class RecordingSession(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "started_at") val startedAtMillis: Long,
    @ColumnInfo(name = "ended_at") val endedAtMillis: Long? = null,
    val title: String? = null,
    val comment: String? = null,
    @ColumnInfo(name = "adapter_name") val adapterName: String? = null,
    val protocol: String? = null,
    val ecu: String? = null,
    @ColumnInfo(name = "poll_profile") val pollProfile: String? = null,
    /** true — запись завершилась без «Стоп» (сбой, закрытие приложения). */
    val interrupted: Boolean = false,
)

/**
 * Одно измерение (ТЗ §6, §10): исходные байты, формула, единица, время, статус достоверности, источник.
 * [value] == null при статусе, отличном от OK — «нет ответа» не подменяется нулём.
 */
@Entity(
    tableName = "telemetry_sample",
    foreignKeys = [ForeignKey(RecordingSession::class, ["id"], ["session_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("session_id"), Index("session_id", "pid", "timestamp")],
)
data class TelemetrySample(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "session_id") val sessionId: Long,
    val timestamp: Long,
    val pid: Int,
    val ecu: String?,
    val value: Double?,
    val unit: String,
    val status: String,
    val raw: String?,
    val source: String,
    val formula: String?,
)

data class SessionSummary(
    val id: Long,
    @ColumnInfo(name = "started_at") val startedAtMillis: Long,
    @ColumnInfo(name = "ended_at") val endedAtMillis: Long?,
    val title: String?,
    val interrupted: Boolean,
    @ColumnInfo(name = "sample_count") val sampleCount: Int,
    @ColumnInfo(name = "last_sample") val lastSampleMillis: Long?,
)

data class PidStats(
    val pid: Int,
    val total: Int,
    val ok: Int,
    @ColumnInfo(name = "min_value") val min: Double?,
    @ColumnInfo(name = "max_value") val max: Double?,
    @ColumnInfo(name = "avg_value") val avg: Double?,
)

@Dao
interface TelemetryDao {
    @Insert
    suspend fun insertSession(s: RecordingSession): Long

    @Insert
    suspend fun insertSamples(samples: List<TelemetrySample>)

    @Query("UPDATE recording_session SET ended_at = :endedAt, interrupted = :interrupted WHERE id = :id")
    suspend fun finish(id: Long, endedAt: Long, interrupted: Boolean)

    @Query("UPDATE recording_session SET title = :title, comment = :comment WHERE id = :id")
    suspend fun rename(id: Long, title: String?, comment: String?)

    @Query("DELETE FROM recording_session WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM recording_session WHERE id = :id")
    suspend fun session(id: Long): RecordingSession?

    @Query("SELECT * FROM recording_session WHERE id = :id")
    fun observeSession(id: Long): Flow<RecordingSession?>

    @Query(
        """SELECT s.id, s.started_at, s.ended_at, s.title, s.interrupted,
           (SELECT COUNT(*) FROM telemetry_sample t WHERE t.session_id = s.id) AS sample_count,
           (SELECT MAX(timestamp) FROM telemetry_sample t WHERE t.session_id = s.id) AS last_sample
           FROM recording_session s ORDER BY s.started_at DESC""",
    )
    fun observeSummaries(): Flow<List<SessionSummary>>

    @Query(
        """SELECT pid, COUNT(*) AS total, SUM(CASE WHEN status = 'OK' THEN 1 ELSE 0 END) AS ok,
           MIN(value) AS min_value, MAX(value) AS max_value, AVG(value) AS avg_value
           FROM telemetry_sample WHERE session_id = :id GROUP BY pid ORDER BY pid""",
    )
    suspend fun stats(id: Long): List<PidStats>

    @Query("SELECT * FROM telemetry_sample WHERE session_id = :id AND pid = :pid ORDER BY timestamp")
    suspend fun series(id: Long, pid: Int): List<TelemetrySample>

    @Query("SELECT * FROM telemetry_sample WHERE session_id = :id ORDER BY timestamp, pid")
    suspend fun allSamples(id: Long): List<TelemetrySample>

    /** Незавершённые сеансы при старте приложения — прерванная запись. */
    @Query("SELECT * FROM recording_session WHERE ended_at IS NULL")
    suspend fun openSessions(): List<RecordingSession>

    @Query("SELECT MAX(timestamp) FROM telemetry_sample WHERE session_id = :id")
    suspend fun lastSampleTime(id: Long): Long?
}

@Database(entities = [RecordingSession::class, TelemetrySample::class], version = 1, exportSchema = true)
abstract class WatchdogDatabase : RoomDatabase() {
    abstract fun telemetry(): TelemetryDao

    companion object {
        const val NAME = "watchdog.db"

        /** Миграции добавляются сюда при каждом изменении схемы (ТЗ §14). */
        val MIGRATIONS = emptyArray<androidx.room.migration.Migration>()

        fun create(context: Context): WatchdogDatabase =
            Room.databaseBuilder(context, WatchdogDatabase::class.java, NAME)
                .addMigrations(*MIGRATIONS)
                .build()
    }
}
