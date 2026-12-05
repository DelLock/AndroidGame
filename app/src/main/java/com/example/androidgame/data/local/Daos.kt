package com.example.androidgame.data.local

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Upsert

@Dao
interface DroneDao {

    @Query("SELECT * FROM drones ORDER BY id")
    suspend fun all(): List<DroneEntity>

    @Query("SELECT * FROM drones WHERE id = :id")
    suspend fun byId(id: Int): DroneEntity?

    @Query("SELECT id FROM drones WHERE activeMissionRemaining > 0 ORDER BY id")
    suspend fun onMissionIds(): List<Int>

    @Query("SELECT COALESCE(MAX(id), 0) FROM drones")
    suspend fun maxId(): Int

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
    suspend fun search(
        query: String,
        status: String,
        onlyFavorites: Boolean,
        sort: String,
    ): List<DroneEntity>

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

    @Upsert
    suspend fun save(entry: WeatherCacheEntity)
}
