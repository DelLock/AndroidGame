package com.example.androidgame.data

import com.example.androidgame.data.api.OpenMeteoApi
import com.example.androidgame.data.api.dto.CurrentWeatherDto
import com.example.androidgame.data.api.dto.OpenMeteoResponseDto
import kotlinx.coroutines.delay
import kotlinx.serialization.SerializationException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.HttpException
import retrofit2.Response
import java.net.UnknownHostException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Подмена сервера Open-Meteo. Бросает те же исключения, что и настоящий стек Retrofit,
 * поэтому повторы, кэш и сообщения об ошибках работают как в обычной сборке.
 */
@Singleton
class MockOpenMeteoApi @Inject constructor(
    private val controller: MockServerController,
) : OpenMeteoApi {

    override suspend fun getWeather(
        latitude: Double,
        longitude: Double,
        currentWeather: Boolean,
    ): OpenMeteoResponseDto = when (controller.scenario) {
        MockScenario.NORMAL -> {
            delay(400.milliseconds)
            ok(latitude, weatherCode = 1)
        }
        MockScenario.SLOW -> {
            delay(6.seconds)
            ok(latitude, weatherCode = 1)
        }
        MockScenario.SERVER_ERROR -> {
            delay(300.milliseconds)
            throw HttpException(
                Response.error<OpenMeteoResponseDto>(
                    503,
                    "Service Unavailable".toResponseBody("text/plain".toMediaType()),
                ),
            )
        }
        MockScenario.NO_NETWORK -> {
            delay(300.milliseconds)
            throw UnknownHostException("Тестовый режим: нет сети")
        }
        MockScenario.BAD_RESPONSE -> {
            delay(300.milliseconds)
            throw SerializationException("Тестовый режим: в ответе нет поля windspeed")
        }
        MockScenario.STORM -> {
            delay(400.milliseconds)
            ok(latitude, weatherCode = 95)
        }
    }

    private fun ok(latitude: Double, weatherCode: Int) = OpenMeteoResponseDto(
        CurrentWeatherDto(
            temperature = 30.0 - abs(latitude) / 3.0,
            windSpeedKmH = 18.0,
            weatherCode = weatherCode,
        ),
    )
}
