package com.example.androidgame.data.local

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

data class FleetStatsRow(
    val total: Int,
    val ready: Int,
    val onMission: Int,
    val needAttention: Int,
)

@Dao
interface DroneDao {

    @Query("SELECT * FROM drones ORDER BY id")
    suspend fun all(): List<DroneEntity>

    @Query("SELECT * FROM drones WHERE id = :id")
    suspend fun byId(id: Int): DroneEntity?

    @Query("SELECT * FROM drones WHERE id = :id")
    fun observeById(id: Int): Flow<DroneEntity?>

    @Query("SELECT id FROM drones WHERE activeMissionRemaining > 0 ORDER BY id")
    suspend fun onMissionIds(): List<Int>

    @Query("SELECT DISTINCT baseCity FROM drones ORDER BY baseCity")
    suspend fun baseCities(): List<String>

    @Query("SELECT COALESCE(MAX(id), 0) FROM drones")
    suspend fun maxId(): Int

    @Query(
        """
        SELECT
          COUNT(*) AS total,
          COALESCE(SUM(CASE WHEN status = 'NORMAL' THEN 1 ELSE 0 END), 0) AS ready,
          COALESCE(SUM(CASE WHEN status = 'ON_MISSION' THEN 1 ELSE 0 END), 0) AS onMission,
          COALESCE(SUM(CASE WHEN status IN ('OVERHEATED', 'DEPLETED', 'FULL_CARGO') THEN 1 ELSE 0 END), 0) AS needAttention
        FROM drones
        """,
    )
    fun observeStats(): Flow<FleetStatsRow>

    @Query(
        """
        SELECT * FROM drones
        WHERE (:query = '' OR instr(nameLower, :query) > 0)
          AND (:status = '' OR status = :status)
          AND (:onlyFavorites = 0 OR isFavorite = 1)
        ORDER BY
          CASE WHEN :sort = 'NAME' THEN nameLower END ASC,
          CASE WHEN :sort = 'BATTERY' THEN battery END DESC,
          CASE WHEN :sort = 'RANK' THEN rankLevel END DESC,
          CASE WHEN :sort = 'TEMPERATURE' THEN temperature END DESC,
          id ASC
        """,
    )
    fun observeSearch(
        query: String,
        status: String,
        onlyFavorites: Boolean,
        sort: String,
    ): Flow<List<DroneEntity>>

    @Insert
    suspend fun insert(drone: DroneEntity): Long

    @Insert
    suspend fun insertAll(drones: List<DroneEntity>): List<Long>

    @Upsert
    suspend fun save(drone: DroneEntity)

    @Upsert
    suspend fun saveAll(drones: List<DroneEntity>)

    @Query("DELETE FROM drones WHERE id = :id")
    suspend fun delete(id: Int)
}

@Dao
interface PlayerDao {

    @Query("SELECT credits FROM player WHERE id = 1")
    suspend fun credits(): Int?

    @Query("SELECT credits FROM player WHERE id = 1")
    fun observeCredits(): Flow<Int?>

    @Upsert
    suspend fun save(player: PlayerEntity)

    @Query("UPDATE player SET credits = credits + :delta WHERE id = 1")
    suspend fun addCredits(delta: Int)
}

@Dao
interface WeatherCacheDao {

    @Query("SELECT * FROM weather_cache")
    suspend fun all(): List<WeatherCacheEntity>

    @Query("SELECT * FROM weather_cache WHERE city = :city")
    suspend fun byCity(city: String): WeatherCacheEntity?

    @Query("SELECT * FROM weather_cache WHERE city = :city")
    fun observeByCity(city: String): Flow<WeatherCacheEntity?>

    @Query("SELECT MAX(fetchedAt) FROM weather_cache")
    fun observeLastFetchedAt(): Flow<Long?>

    @Upsert
    suspend fun save(entry: WeatherCacheEntity)
}
