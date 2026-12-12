package com.ccwatchdog.data

import android.content.Context
import androidx.room.AutoMigration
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
    @ColumnInfo(name = "car_id") val carId: String? = null,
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

/** Снимок чтения кодов (ТЗ §8): когда, MIL, и полный отчёт JSON для повторного экспорта. */
@Entity(tableName = "dtc_snapshot")
data class DtcSnapshot(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val mil: Boolean?,
    @ColumnInfo(name = "dtc_count") val dtcCount: Int?,
    /** Источник: «read» — обычное чтение, «after_clear» — перечитывание после очистки. */
    val reason: String,
    @ColumnInfo(name = "report_json") val reportJson: String,
    @ColumnInfo(name = "car_id") val carId: String? = null,
)

@Entity(
    tableName = "dtc_entry",
    foreignKeys = [ForeignKey(DtcSnapshot::class, ["id"], ["snapshot_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("snapshot_id"), Index("code")],
)
data class DtcEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "snapshot_id") val snapshotId: Long,
    val ecu: String,
    val kind: String,
    val code: String,
)

/** Пользовательский комментарий к коду. */
@Entity(tableName = "dtc_note")
data class DtcNote(@PrimaryKey val code: String, val comment: String, @ColumnInfo(name = "updated_at") val updatedAt: Long)

/** Журнал операций записи в автомобиль (ТЗ §15): время, блок, операция, до/после, результат, ошибка. */
@Entity(tableName = "operation_log")
data class OperationLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val ecu: String?,
    val operation: String,
    val before: String?,
    val after: String?,
    val result: String,
    val error: String?,
    @ColumnInfo(name = "car_id") val carId: String? = null,
)

data class CodeHistory(
    val code: String,
    @ColumnInfo(name = "first_seen") val firstSeen: Long,
    @ColumnInfo(name = "last_seen") val lastSeen: Long,
    val times: Int,
)

@Dao
interface DiagnosticDao {
    @Insert
    suspend fun insertSnapshot(s: DtcSnapshot): Long

    @Insert
    suspend fun insertEntries(e: List<DtcEntry>)

    @Query("SELECT * FROM dtc_snapshot ORDER BY timestamp DESC LIMIT 1")
    suspend fun lastSnapshot(): DtcSnapshot?

    @Query(
        """SELECT e.code AS code, MIN(s.timestamp) AS first_seen, MAX(s.timestamp) AS last_seen,
           COUNT(DISTINCT s.id) AS times
           FROM dtc_entry e JOIN dtc_snapshot s ON s.id = e.snapshot_id
           GROUP BY e.code ORDER BY last_seen DESC""",
    )
    fun observeCodeHistory(): Flow<List<CodeHistory>>

    @Query("SELECT COUNT(*) FROM dtc_snapshot")
    fun observeSnapshotCount(): Flow<Int>

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsertNote(n: DtcNote)

    @Query("DELETE FROM dtc_note WHERE code = :code")
    suspend fun deleteNote(code: String)

    @Query("SELECT * FROM dtc_note")
    fun observeNotes(): Flow<List<DtcNote>>

    @Insert
    suspend fun insertOperation(o: OperationLog): Long

    @Query("SELECT * FROM operation_log ORDER BY timestamp DESC")
    fun observeOperations(): Flow<List<OperationLog>>
}

/**
 * Блок VAG по итогам сканирования (ТЗ §7): адрес, протокол, идентификаторы, доступность.
 * [status] — SupportStatus: SUPPORTED (ответил), UNVERIFIED (не ответил — не значит «нет блока»), ERROR.
 */
@Entity(tableName = "vag_module", primaryKeys = ["car_id", "address"])
data class VagModuleEntity(
    val address: Int,
    val name: String,
    val protocol: String?,
    val status: String,
    @ColumnInfo(name = "part_number") val partNumber: String?,
    @ColumnInfo(name = "sw_version") val swVersion: String?,
    @ColumnInfo(name = "system_name") val systemName: String?,
    val identification: String?,
    /** Коды UDS через «;» (код FTB статус); null — не читались. */
    val dtcs: String?,
    val notes: String?,
    @ColumnInfo(name = "checked_at") val checkedAt: Long,
    @ColumnInfo(name = "last_ok_at") val lastOkAt: Long?,
    @ColumnInfo(name = "car_id") val carId: String = "",
)

/** Реестр фактически проверенных возможностей (ТЗ §0.6, §7). */
@Entity(tableName = "capability", primaryKeys = ["car_id", "id"])
data class CapabilityEntity(
    val id: String,
    val target: String,
    val status: String,
    val evidence: String,
    @ColumnInfo(name = "checked_at") val checkedAt: Long,
    @ColumnInfo(name = "car_id") val carId: String = "",
)

@Dao
interface VagDao {
    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsertModule(m: VagModuleEntity)

    @Query("SELECT * FROM vag_module WHERE car_id = :carId AND address = :address")
    suspend fun module(carId: String, address: Int): VagModuleEntity?

    @Query("SELECT * FROM vag_module WHERE car_id = :carId ORDER BY address")
    fun observeModules(carId: String): Flow<List<VagModuleEntity>>

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsertCapability(c: CapabilityEntity)

    @Query("SELECT * FROM capability WHERE car_id = :carId ORDER BY id")
    fun observeCapabilities(carId: String): Flow<List<CapabilityEntity>>
}

/**
 * Пользовательское событие (ТЗ §11, §13): «рывок DSG», «необычный звук», «предупреждение», «другое».
 * [dataJson] — значения параметров в окне до/после события (только реально полученные; пропуски = null),
 * [completeness] — честное описание полноты данных (связь, буфер, пропуски).
 */
@Entity(tableName = "user_event", indices = [Index("timestamp")])
data class UserEvent(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val type: String,
    val comment: String?,
    @ColumnInfo(name = "connection_phase") val connectionPhase: String,
    @ColumnInfo(name = "recording_session_id") val recordingSessionId: Long?,
    /** Мгновенные значения на момент нажатия: «PID@ЭБУ=значение» через «;» (только свежие). */
    val moment: String?,
    @ColumnInfo(name = "data_json") val dataJson: String?,
    /** Коды OBD-II, прочитанные сразу после окна (null — не читались/нет связи). */
    val dtcs: String?,
    val completeness: String,
    @ColumnInfo(name = "car_id") val carId: String? = null,
)

@Dao
interface EventDao {
    @Insert
    suspend fun insert(e: UserEvent): Long

    @Query("UPDATE user_event SET comment = :comment WHERE id = :id")
    suspend fun setComment(id: Long, comment: String?)

    @Query("UPDATE user_event SET data_json = :json, dtcs = :dtcs, completeness = :completeness WHERE id = :id")
    suspend fun complete(id: Long, json: String?, dtcs: String?, completeness: String)

    @Query("DELETE FROM user_event WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM user_event ORDER BY timestamp DESC")
    fun observeAll(): Flow<List<UserEvent>>

    @Query("SELECT * FROM user_event WHERE id = :id")
    suspend fun get(id: Long): UserEvent?

    @Query("SELECT COUNT(*) FROM user_event WHERE type = :type")
    suspend fun countByType(type: String): Int
}

@Database(
    entities = [
        RecordingSession::class, TelemetrySample::class, DtcSnapshot::class, DtcEntry::class, DtcNote::class, OperationLog::class,
        VagModuleEntity::class, CapabilityEntity::class, UserEvent::class,
    ],
    version = 5,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4)],
)
abstract class WatchdogDatabase : RoomDatabase() {
    abstract fun telemetry(): TelemetryDao
    abstract fun diagnostics(): DiagnosticDao
    abstract fun vag(): VagDao
    abstract fun events(): EventDao

    companion object {
        const val NAME = "watchdog.db"

        private val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE recording_session ADD COLUMN car_id TEXT")
                db.execSQL("ALTER TABLE dtc_snapshot ADD COLUMN car_id TEXT")
                db.execSQL("ALTER TABLE operation_log ADD COLUMN car_id TEXT")
                db.execSQL("ALTER TABLE user_event ADD COLUMN car_id TEXT")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `vag_module_new` (`address` INTEGER NOT NULL, `name` TEXT NOT NULL, `protocol` TEXT, `status` TEXT NOT NULL, `part_number` TEXT, `sw_version` TEXT, `system_name` TEXT, `identification` TEXT, `dtcs` TEXT, `notes` TEXT, `checked_at` INTEGER NOT NULL, `last_ok_at` INTEGER, `car_id` TEXT NOT NULL, PRIMARY KEY(`car_id`, `address`))",
                )
                db.execSQL(
                    "INSERT INTO `vag_module_new` (`address`, `name`, `protocol`, `status`, `part_number`, `sw_version`, `system_name`, `identification`, `dtcs`, `notes`, `checked_at`, `last_ok_at`, `car_id`) " +
                        "SELECT `address`, `name`, `protocol`, `status`, `part_number`, `sw_version`, `system_name`, `identification`, `dtcs`, `notes`, `checked_at`, `last_ok_at`, '' FROM `vag_module`",
                )
                db.execSQL("DROP TABLE `vag_module`")
                db.execSQL("ALTER TABLE `vag_module_new` RENAME TO `vag_module`")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `capability_new` (`id` TEXT NOT NULL, `target` TEXT NOT NULL, `status` TEXT NOT NULL, `evidence` TEXT NOT NULL, `checked_at` INTEGER NOT NULL, `car_id` TEXT NOT NULL, PRIMARY KEY(`car_id`, `id`))",
                )
                db.execSQL(
                    "INSERT INTO `capability_new` (`id`, `target`, `status`, `evidence`, `checked_at`, `car_id`) " +
                        "SELECT `id`, `target`, `status`, `evidence`, `checked_at`, '' FROM `capability`",
                )
                db.execSQL("DROP TABLE `capability`")
                db.execSQL("ALTER TABLE `capability_new` RENAME TO `capability`")
            }
        }

        /** Ручные миграции (ТЗ §14). 1→2, 2→3, 3→4 — автоматические; 4→5 — разделение данных по автомобилям. */
        val MIGRATIONS = arrayOf(MIGRATION_4_5)

        fun create(context: Context): WatchdogDatabase =
            Room.databaseBuilder(context, WatchdogDatabase::class.java, NAME)
                .addMigrations(*MIGRATIONS)
                .build()
    }
}
