package com.example.androidgame.data.legacy

import android.content.Context
import android.util.Log
import com.example.androidgame.data.CachedWeather
import com.example.androidgame.domain.model.Drone
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Разовый перенос данных из прежней версии приложения (SharedPreferences + JSON) в Room.
 * Нужен, чтобы при обновлении приложения поверх старой версии пользователь не потерял
 * флот и кредиты. После успешного переноса старое хранилище очищается.
 */
@Singleton
class LegacyPrefsImporter @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    class LegacyState(
        val drones: List<Drone>,
        val credits: Int,
        val weather: Map<String, CachedWeather>,
    )

    /** null — старых данных нет (чистая установка). Вызывать не из главного потока. */
    fun read(): LegacyState? {
        if (!prefs.contains(KEY_DRONES)) return null
        val dronesJson = prefs.getString(KEY_DRONES, null) ?: return null
        return try {
            val drones = json.decodeFromString<List<LegacyDrone>>(dronesJson).map { it.toDomain() }
            val weather = prefs.getString(KEY_WEATHER, null)
                ?.let { runCatching { json.decodeFromString<Map<String, CachedWeather>>(it) }.getOrNull() }
                .orEmpty()
            LegacyState(drones, prefs.getInt(KEY_CREDITS, START_CREDITS), weather)
        } catch (e: Exception) {
            Log.e("LegacyPrefsImporter", "Не удалось прочитать старое хранилище, начинаем с нуля", e)
            null
        }
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    private companion object {
        const val PREFS_NAME = "drone_hub_storage"
        const val KEY_DRONES = "saved_drones_list"
        const val KEY_WEATHER = "saved_weather_cache"
        const val KEY_CREDITS = "saved_credits"
    }
}

const val START_CREDITS = 300

/** Формат дрона в старом JSON. Значения по умолчанию — для записей, сохранённых ещё раньше. */
@Serializable
private data class LegacyDrone(
    val id: Int,
    val name: String,
    val baseCity: String = "Москва",
    val rankLevel: Int = 1,
    val battery: Int = 100,
    val maxBattery: Int = 100,
    val cargo: Int = 0,
    val maxCargo: Int = 100,
    val temperature: Int = 20,
    val heatRate: Int = 15,
    val missionsCompleted: Int = 0,
    val activeMissionDuration: Int = 0,
    val activeMissionRemaining: Int = 0,
    val missionIsStormy: Boolean = false,
) {
    fun toDomain() = Drone(
        id = id,
        name = name,
        baseCity = baseCity,
        rankLevel = rankLevel,
        battery = battery,
        maxBattery = maxBattery,
        cargo = cargo,
        maxCargo = maxCargo,
        temperature = temperature,
        heatRate = heatRate,
        missionsCompleted = missionsCompleted,
        activeMissionDuration = activeMissionDuration,
        activeMissionRemaining = activeMissionRemaining,
        missionIsStormy = missionIsStormy,
    )
}
