package com.ccwatchdog.data

import android.app.Application
import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), WatchdogDatabase::class.java)

    @Test fun v1ToV2KeepsRecordings() {
        helper.createDatabase(DB, 1).use { db ->
            db.execSQL("INSERT INTO recording_session (id, started_at, interrupted) VALUES (1, 1000, 0)")
            db.execSQL(
                "INSERT INTO telemetry_sample (session_id, timestamp, pid, value, unit, status, source) " +
                    "VALUES (1, 1500, 12, 1726.0, 'об/мин', 'OK', 'OBD-II 01 0C')",
            )
        }
        helper.runMigrationsAndValidate(DB, 2, true, *WatchdogDatabase.MIGRATIONS).use { db ->
            db.query("SELECT COUNT(*) FROM telemetry_sample").use { c ->
                c.moveToFirst()
                assertEquals(1, c.getInt(0))
            }
            db.query("SELECT COUNT(*) FROM dtc_snapshot").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0))
            }
        }
    }

    @Test fun v2ToV3AddsVagTables() {
        helper.createDatabase(DB3, 2).close()
        helper.runMigrationsAndValidate(DB3, 3, true, *WatchdogDatabase.MIGRATIONS).use { db ->
            db.query("SELECT COUNT(*) FROM vag_module").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0))
            }
        }
    }

    @Test fun v3ToV4AddsUserEvents() {
        helper.createDatabase(DB4, 3).close()
        helper.runMigrationsAndValidate(DB4, 4, true, *WatchdogDatabase.MIGRATIONS).use { db ->
            db.query("SELECT COUNT(*) FROM user_event").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0))
            }
        }
    }

    @Test fun v4ToV5AddsCarId() {
        helper.createDatabase(DB5, 4).use { db ->
            db.execSQL(
                "INSERT INTO vag_module (address, name, status, checked_at) VALUES (23, 'Комбинация приборов', 'SUPPORTED', 1000)",
            )
            db.execSQL(
                "INSERT INTO capability (id, target, status, evidence, checked_at) VALUES ('c1', 't', 'SUPPORTED', 'ok', 1000)",
            )
        }
        helper.runMigrationsAndValidate(DB5, 5, true, *WatchdogDatabase.MIGRATIONS).use { db ->
            db.query("SELECT car_id, address FROM vag_module").use { c ->
                c.moveToFirst()
                assertEquals("", c.getString(0))
                assertEquals(23, c.getInt(1))
            }
            db.query("SELECT car_id, id FROM capability").use { c ->
                c.moveToFirst()
                assertEquals("", c.getString(0))
                assertEquals("c1", c.getString(1))
            }
        }
    }

    private companion object {
        const val DB5 = "migration-test-5"
        const val DB4 = "migration-test-4"
        const val DB3 = "migration-test-3"
        const val DB = "migration-test"
    }
}
