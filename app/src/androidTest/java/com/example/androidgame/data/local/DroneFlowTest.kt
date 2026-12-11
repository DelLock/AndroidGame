package com.example.androidgame.data.local

import android.content.Context
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.androidgame.domain.model.Drone
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DroneFlowTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: DroneDatabase

    @Before
    fun setUp() {
        context.deleteDatabase(TEST_DB)
        db = Room.databaseBuilder<DroneDatabase>(context, TEST_DB).build()
    }

    @After
    fun tearDown() {
        db.close()
        context.deleteDatabase(TEST_DB)
    }

    @Test
    fun summary_followsEveryWrite() = runBlocking {
        db.playerDao().save(PlayerEntity(credits = 100))
        db.droneDao().saveAll(
            listOf(
                Drone(id = 1, name = "A").toEntity(),
                Drone(id = 2, name = "B", temperature = 90).toEntity(),
                Drone(id = 3, name = "C", activeMissionRemaining = 5, activeMissionDuration = 10).toEntity(),
            ),
        )
        val stats = db.droneDao().observeStats().first()
        assertEquals(3, stats.total)
        assertEquals(1, stats.ready)
        assertEquals(1, stats.onMission)
        assertEquals(1, stats.needAttention)

        launch { delay(100); db.droneDao().delete(2) }
        val after = withTimeout(5_000) { db.droneDao().observeStats().first { it.total == 2 } }
        assertEquals(0, after.needAttention)
    }

    @Test
    fun detailFlow_emitsNullAfterDelete() = runBlocking {
        db.droneDao().save(Drone(id = 7, name = "X").toEntity())
        assertEquals("X", db.droneDao().observeById(7).first()?.name)

        launch { delay(100); db.droneDao().delete(7) }
        val gone = withTimeout(5_000) { db.droneDao().observeById(7).first { it == null } }
        assertNull(gone)
    }

    @Test
    fun searchFlow_reactsToInsert() = runBlocking {
        db.droneDao().save(Drone(id = 1, name = "Дрон A").toEntity())
        launch { delay(100); db.droneDao().insert(Drone(id = 0, name = "Дрон B").toEntity()) }
        val list = withTimeout(5_000) {
            db.droneDao().observeSearch("дрон", "", false, "NAME").first { it.size == 2 }
        }
        assertEquals(listOf("Дрон A", "Дрон B"), list.map { it.name })
    }

    @Test
    fun lastFetchedAt_isMaxOfCache_andNullWhenEmpty() = runBlocking {
        assertNull(db.weatherCacheDao().observeLastFetchedAt().first())
        db.weatherCacheDao().save(WeatherCacheEntity("Москва", 1.0, 2.0, 0, 1_000L))
        db.weatherCacheDao().save(WeatherCacheEntity("Токио", 1.0, 2.0, 0, 5_000L))
        assertEquals(5_000L, db.weatherCacheDao().observeLastFetchedAt().first())
    }

    private companion object {
        const val TEST_DB = "drone_hub_flow_test.db"
    }
}
