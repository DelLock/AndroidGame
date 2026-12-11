package com.example.androidgame.data.local

import android.content.Context
import androidx.room3.Room
import androidx.room3.withWriteTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.androidgame.data.DroneActionManager
import com.example.androidgame.data.MissionManager
import com.example.androidgame.domain.model.Drone
import com.example.androidgame.domain.model.createDroneBatch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DroneDatabaseTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: DroneDatabase

    private fun open() = Room.databaseBuilder<DroneDatabase>(context, TEST_DB).build()

    @Before
    fun setUp() {
        context.deleteDatabase(TEST_DB)
        db = open()
    }

    @After
    fun tearDown() {
        db.close()
        context.deleteDatabase(TEST_DB)
    }

    private fun fleet(): List<DroneEntity> = List(40) { i ->
        Drone(
            id = i + 1,
            name = if (i % 2 == 0) "Дрон X-%02d".format(i + 1) else "Разведчик R-%02d".format(i + 1),
            battery = 100 - i,
            rankLevel = 1 + i % 5,
            temperature = if (i % 10 == 0) 85 else 20,
            isFavorite = i % 4 == 0,
        ).toEntity()
    }

    @Test
    fun search_ignoresCaseOfCyrillicNames() = runBlocking {
        db.droneDao().saveAll(fleet())
        val found = db.droneDao().searchOnce("дрон", "", false, "DEFAULT")
        assertEquals(20, found.size)
        assertTrue(found.all { it.name.startsWith("Дрон") })
    }

    @Test
    fun filterByStatus_andFavorites_areDoneByDatabase() = runBlocking {
        db.droneDao().saveAll(fleet())
        val overheated = db.droneDao().searchOnce("", Drone.Status.OVERHEATED.name, false, "DEFAULT")
        assertEquals(4, overheated.size)
        val favorites = db.droneDao().searchOnce("", "", true, "DEFAULT")
        assertEquals(10, favorites.size)
        assertTrue(favorites.all { it.isFavorite })
    }

    @Test
    fun sortByBattery_isDescending_andByNameIsAlphabetical() = runBlocking {
        db.droneDao().saveAll(fleet())
        val byBattery = db.droneDao().searchOnce("", "", false, "BATTERY").map { it.battery }
        assertEquals(byBattery.sortedDescending(), byBattery)
        val byName = db.droneDao().searchOnce("", "", false, "NAME").map { it.nameLower }
        assertEquals(byName.sorted(), byName)
    }

    @Test
    fun add30Drones_exactlySixAreOverheated() = runBlocking {
        val list = createDroneBatch(30).map { it.toEntity() }
        db.droneDao().insertAll(list)
        val overheated = db.droneDao().searchOnce("", Drone.Status.OVERHEATED.name, false, "DEFAULT")
        assertEquals(6, overheated.size)
    }

    @Test
    fun rankDoesNotDecreaseAfterMission() = runBlocking {
        val drone = Drone(id = 1, name = "Ас", rankLevel = 5, missionsCompleted = 10, activeMissionRemaining = 1, activeMissionDuration = 10).toEntity()
        db.droneDao().save(drone)
        val missionManager = MissionManager(db)
        missionManager.tickMissions { emptySet() }
        val updated = db.droneDao().byId(1)?.toDomain()
        assertEquals(5, updated?.rankLevel)
    }

    @Test
    fun insert_generatesUniqueAutoincrementId_andDoesNotOverwriteDeletedId() = runBlocking {
        val drone1 = Drone(id = 0, name = "Дрон A").toEntity()
        val drone2 = Drone(id = 0, name = "Дрон B").toEntity()

        val id1 = db.droneDao().insert(drone1).toInt()
        val id2 = db.droneDao().insert(drone2).toInt()

        assertTrue(id1 > 0)
        assertTrue(id2 > id1)

        db.droneDao().delete(id1)

        val drone3 = Drone(id = 0, name = "Дрон C").toEntity()
        val id3 = db.droneDao().insert(drone3).toInt()

        assertTrue(id3 > id2)
        assertEquals(2, db.droneDao().all().size)
    }

    @Test
    fun failedTransaction_changesNothing() = runBlocking {
        val drone = Drone(id = 1, name = "Дрон X-01", cargo = 60).toEntity()
        db.droneDao().save(drone)
        db.playerDao().save(PlayerEntity(credits = 300))
        val actionManager = DroneActionManager(db)

        try {
            db.withWriteTransaction {
                actionManager.transmitData(1)
                error("сбой")
            }
        } catch (_: IllegalStateException) {
        }

        assertEquals(60, db.droneDao().byId(1)?.cargo)
        assertEquals(300, db.playerDao().credits())
    }

    @Test
    fun committedTransaction_changesBothObjects() = runBlocking {
        val drone = Drone(id = 1, name = "Дрон X-01", cargo = 60).toEntity()
        db.droneDao().save(drone)
        db.playerDao().save(PlayerEntity(credits = 300))
        val actionManager = DroneActionManager(db)

        db.withWriteTransaction {
            actionManager.transmitData(1)
        }

        assertEquals(0, db.droneDao().byId(1)?.cargo)
        assertEquals(330, db.playerDao().credits())
    }

    @Test
    fun data_survivesReopeningDatabase() = runBlocking {
        db.droneDao().save(Drone(id = 7, name = "Сохранённый").toEntity())
        db.playerDao().save(PlayerEntity(credits = 123))
        db.close()

        db = open()
        assertEquals("Сохранённый", db.droneDao().byId(7)?.name)
        assertEquals(123, db.playerDao().credits())
    }

    private companion object {
        const val TEST_DB = "drone_hub_test.db"
    }
}
