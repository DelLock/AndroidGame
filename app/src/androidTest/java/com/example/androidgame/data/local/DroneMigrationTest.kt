package com.example.androidgame.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Обновление приложения: создаём базу ТОЧНО версии 1 (SQL из app/schemas/.../1.json), кладём
 * в неё данные пользователя и открываем её текущим кодом (версия 2). Room выполняет
 * автомиграцию 1 → 2; данные должны сохраниться, у нового поля — значение по умолчанию.
 */
@RunWith(AndroidJUnit4::class)
class DroneMigrationTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        context.deleteDatabase(MIGRATION_DB)
    }

    @After
    fun tearDown() {
        context.deleteDatabase(MIGRATION_DB)
    }

    @Test
    fun migrate1To2_keepsUserData_andAddsFavoriteColumn() = runBlocking {
        createVersion1Database()

        val db = Room.databaseBuilder<DroneDatabase>(context, MIGRATION_DB).build()
        try {
            val drone = db.droneDao().byId(5)
            assertEquals("Старый дрон", drone?.name)
            assertEquals(42, drone?.battery)
            assertEquals(true, drone != null && !drone.isFavorite)
            assertEquals(777, db.playerDao().credits())
            assertEquals(1, db.weatherCacheDao().all().size)

            // Новое поле работает.
            db.droneDao().save(drone!!.copy(isFavorite = true))
            assertFalse(db.droneDao().search("", "", true, "DEFAULT").isEmpty())
        } finally {
            db.close()
        }
    }

    private fun createVersion1Database() {
        val file = context.getDatabasePath(MIGRATION_DB)
        file.parentFile?.mkdirs()
        val raw = SQLiteDatabase.openOrCreateDatabase(file, null)
        raw.execSQL(
            "CREATE TABLE IF NOT EXISTS `drones` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`name` TEXT NOT NULL, `nameLower` TEXT NOT NULL, `baseCity` TEXT NOT NULL, " +
                "`rankLevel` INTEGER NOT NULL, `battery` INTEGER NOT NULL, `maxBattery` INTEGER NOT NULL, " +
                "`cargo` INTEGER NOT NULL, `maxCargo` INTEGER NOT NULL, `temperature` INTEGER NOT NULL, " +
                "`heatRate` INTEGER NOT NULL, `missionsCompleted` INTEGER NOT NULL, " +
                "`activeMissionDuration` INTEGER NOT NULL, `activeMissionRemaining` INTEGER NOT NULL, " +
                "`missionIsStormy` INTEGER NOT NULL, `status` TEXT NOT NULL)",
        )
        raw.execSQL("CREATE TABLE IF NOT EXISTS `player` (`id` INTEGER NOT NULL, `credits` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        raw.execSQL(
            "CREATE TABLE IF NOT EXISTS `weather_cache` (`city` TEXT NOT NULL, `temperature` REAL NOT NULL, " +
                "`windSpeedKmH` REAL NOT NULL, `weatherCode` INTEGER NOT NULL, `fetchedAt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`city`))",
        )
        raw.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
        raw.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '$V1_HASH')")
        raw.execSQL(
            "INSERT INTO drones VALUES (5, 'Старый дрон', 'старый дрон', 'Москва', 2, 42, 100, 10, 100, 25, 15, 3, 0, 0, 0, 'NORMAL')",
        )
        raw.execSQL("INSERT INTO player VALUES (1, 777)")
        raw.execSQL("INSERT INTO weather_cache VALUES ('Москва', 1.5, 12.0, 3, 1700000000000)")
        raw.version = 1
        raw.close()
    }

    private companion object {
        const val MIGRATION_DB = "drone_hub_migration_test.db"
        const val V1_HASH = "cef8598f084d3ae8e9b6d845ad9f3579"
    }
}
