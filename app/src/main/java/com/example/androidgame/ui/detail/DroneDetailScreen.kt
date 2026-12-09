package com.example.androidgame.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.androidgame.domain.model.ALL_BASES
import com.example.androidgame.domain.model.Drone
import com.example.androidgame.domain.model.baseFor
import com.example.androidgame.domain.model.weatherDescription
import com.example.androidgame.ui.components.DroneColors
import com.example.androidgame.ui.common.DroneSnackbarHost
import com.example.androidgame.ui.components.DroneImage
import com.example.androidgame.ui.components.FleetSummaryCard
import com.example.androidgame.ui.components.StatusImage
import com.example.androidgame.ui.components.style
import com.example.androidgame.domain.model.DroneTelemetry
import com.example.androidgame.util.SoundManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DroneDetailScreen(
    state: DroneDetailUiState,
    snackbarHostState: SnackbarHostState,
    soundManager: SoundManager,
    onRefreshWeather: () -> Unit,
    onRename: (String) -> Unit,
    onSetBase: (String) -> Unit,
    onCollectData: () -> Unit,
    onTransmitData: () -> Unit,
    onHibernate: () -> Unit,
    onReset: () -> Unit,
    onStartMission: (Int) -> Unit,
    onUpgradeBattery: () -> Unit,
    onUpgradeCargo: () -> Unit,
    onUpgradeCooling: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        snackbarHost = { DroneSnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Карточка дрона", fontWeight = FontWeight.Bold, color = DroneColors.TextPrimary) },
                navigationIcon = {
                    OutlinedButton(
                        onClick = {
                            soundManager.play(SoundManager.Effect.CLICK)
                            onBack()
                        },
                        modifier = Modifier.padding(start = 8.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = DroneColors.Cyan),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("Назад", fontWeight = FontWeight.Bold)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = DroneColors.Surface,
                ),
            )
        },
        containerColor = DroneColors.Background,
        modifier = modifier,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (state) {
                is DroneDetailUiState.Content -> {
                    FleetSummaryCard(summary = state.summary)
                    Spacer(modifier = Modifier.height(12.dp))
                    ContentBox(
                        drone = state.drone,
                        weatherState = state.weatherState,
                        credits = state.credits,
                        soundManager = soundManager,
                        onRefreshWeather = onRefreshWeather,
                        onRename = onRename,
                        onSetBase = onSetBase,
                        onCollectData = onCollectData,
                        onTransmitData = onTransmitData,
                        onHibernate = onHibernate,
                        onReset = onReset,
                        onStartMission = onStartMission,
                        onUpgradeBattery = onUpgradeBattery,
                        onUpgradeCargo = onUpgradeCargo,
                        onUpgradeCooling = onUpgradeCooling,
                        onToggleFavorite = onToggleFavorite,
                        onDelete = onDelete,
                    )
                }
                DroneDetailUiState.Loading -> CircularProgressIndicator(
                    color = DroneColors.Cyan,
                    modifier = Modifier.padding(top = 48.dp),
                )
                DroneDetailUiState.NotFound -> NotFoundBox(onBack)
            }
        }
    }
}

@Composable
private fun ContentBox(
    drone: Drone,
    weatherState: WeatherState,
    credits: Int,
    soundManager: SoundManager,
    onRefreshWeather: () -> Unit,
    onRename: (String) -> Unit,
    onSetBase: (String) -> Unit,
    onCollectData: () -> Unit,
    onTransmitData: () -> Unit,
    onHibernate: () -> Unit,
    onReset: () -> Unit,
    onStartMission: (Int) -> Unit,
    onUpgradeBattery: () -> Unit,
    onUpgradeCargo: () -> Unit,
    onUpgradeCooling: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDelete: () -> Unit,
) {
    val style = drone.status.style()
    val currentBase = baseFor(drone.baseCity)

    var isEditingName by rememberSaveable { mutableStateOf(false) }
    var nameInput by rememberSaveable(drone.name) { mutableStateOf(drone.name) }
    var showResetConfirmDialog by rememberSaveable { mutableStateOf(false) }
    var showDeleteConfirmDialog by rememberSaveable { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = style.cardColor),
        shape = RoundedCornerShape(18.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = DroneColors.CyanDark,
                ) {
                    Text(
                        text = drone.rankName,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = DroneColors.Cyan,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = DroneColors.GoodDark,
                ) {
                    Text(
                        text = "Кредиты: $credits ⚡",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = DroneColors.Good,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedButton(
                onClick = {
                    soundManager.play(SoundManager.Effect.CLICK)
                    onToggleFavorite()
                },
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = if (drone.isFavorite) DroneColors.Warning else DroneColors.Cyan,
                ),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
            ) {
                Text(
                    text = if (drone.isFavorite) "★ В избранном" else "☆ В избранное",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            DroneImage(
                status = drone.status,
                modifier = Modifier
                    .size(100.dp)
                    .padding(bottom = 12.dp),
            )

            if (isEditingName) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("Имя дрона", color = DroneColors.Cyan) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = DroneColors.Cyan,
                            unfocusedBorderColor = DroneColors.SurfaceBorder,
                            focusedTextColor = DroneColors.TextPrimary,
                            unfocusedTextColor = DroneColors.TextPrimary,
                        ),
                    )
                    Button(
                        onClick = {
                            soundManager.play(SoundManager.Effect.CLICK)
                            onRename(nameInput)
                            isEditingName = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = DroneColors.Cyan, contentColor = Color(0xFF0B0F14)),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text("ОК", fontWeight = FontWeight.Bold)
                    }
                }
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = drone.name,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = DroneColors.TextPrimary,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = {
                            soundManager.play(SoundManager.Effect.CLICK)
                            isEditingName = true
                        },
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = DroneColors.Cyan),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text("Переименовать", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = style.badgeBg,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    StatusImage(
                        status = drone.status,
                        modifier = Modifier
                            .size(20.dp)
                            .padding(end = 6.dp),
                    )
                    Text(
                        text = style.text,
                        fontWeight = FontWeight.Bold,
                        color = style.accent,
                        fontSize = 14.sp,
                    )
                }
            }

            if (drone.status == Drone.Status.ON_MISSION) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Выполняется полёт: еще ${drone.activeMissionRemaining} сек",
                    color = DroneColors.Cyan,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
                LinearProgressIndicator(
                    progress = {
                        if (drone.activeMissionDuration > 0) {
                            (1f - (drone.activeMissionRemaining.toFloat() / drone.activeMissionDuration)).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .padding(top = 4.dp),
                    color = DroneColors.Cyan,
                    trackColor = DroneColors.SurfaceAlt,
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            DetailMetricBar("Заряд батареи", drone.battery, "% (макс ${drone.maxBattery}%)", DroneColors.Cyan, drone.maxBattery)
            DetailMetricBar("Заполненность памяти", drone.cargo, "% (макс ${drone.maxCargo}%)", DroneColors.Pink, drone.maxCargo)
            DetailMetricBar(
                "Температура ядра",
                drone.temperature,
                "°C (нагрев +${drone.heatRate}°C)",
                if (drone.temperature >= 80) DroneColors.Danger else DroneColors.Good,
                100,
            )

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Выбор базы дислокации дрона:",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = DroneColors.Cyan,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
            )
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(ALL_BASES) { b ->
                    val isSelected = b.city.equals(drone.baseCity, ignoreCase = true)
                    val isOnMission = drone.status == Drone.Status.ON_MISSION
                    Button(
                        onClick = {
                            soundManager.play(SoundManager.Effect.CLICK)
                            onSetBase(b.city)
                        },
                        enabled = !isOnMission,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isSelected) DroneColors.Cyan else DroneColors.SurfaceAlt,
                            contentColor = if (isSelected) Color(0xFF0B0F14) else DroneColors.TextPrimary,
                            disabledContainerColor = if (isSelected) DroneColors.CyanDark else DroneColors.SurfaceAlt,
                            disabledContentColor = DroneColors.Muted,
                        ),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(b.city, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (drone.status == Drone.Status.ON_MISSION) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "⚠️ Смена базы заблокирована на время выполнения полёта.",
                    fontSize = 11.sp,
                    color = DroneColors.Warning,
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = DroneColors.SurfaceAlt),
                shape = RoundedCornerShape(14.dp),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Сетевая телеметрия:",
                            fontWeight = FontWeight.Bold,
                            color = DroneColors.Cyan,
                            fontSize = 13.sp,
                        )
                        when (weatherState) {
                            WeatherState.Loading -> {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = DroneColors.CyanDark,
                                ) {
                                    Text(
                                        text = "⏳ Загрузка...",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = DroneColors.Cyan,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            is WeatherState.Loaded -> {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = DroneColors.GoodDark,
                                ) {
                                    Text(
                                        text = "🌐 Open-Meteo (Онлайн)",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = DroneColors.Good,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            is WeatherState.Cached -> {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = DroneColors.WarningDark,
                                    ) {
                                        Text(
                                            text = "📡 Офлайн (Кэш)",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = DroneColors.Warning,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                    if (weatherState.canRetry) {
                                        OutlinedButton(
                                            onClick = {
                                                soundManager.play(SoundManager.Effect.CLICK)
                                                onRefreshWeather()
                                            },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                            colors = ButtonDefaults.outlinedButtonColors(contentColor = DroneColors.Cyan),
                                            shape = RoundedCornerShape(8.dp),
                                        ) {
                                            Text("Обновить", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                            is WeatherState.Failed -> {
                                if (weatherState.canRetry) {
                                    OutlinedButton(
                                        onClick = {
                                            soundManager.play(SoundManager.Effect.CLICK)
                                            onRefreshWeather()
                                        },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = DroneColors.Cyan),
                                        shape = RoundedCornerShape(8.dp),
                                    ) {
                                        Text("Обновить", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                    }
                                } else {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = DroneColors.DangerDark,
                                    ) {
                                        Text(
                                            text = "Не загружено",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = DroneColors.Danger,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Text("База: ${currentBase.city} (${currentBase.latitude}, ${currentBase.longitude})", color = DroneColors.TextPrimary, fontSize = 12.sp)

                    when (weatherState) {
                        WeatherState.Loading -> {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CircularProgressIndicator(
                                    color = DroneColors.Cyan,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text("Получение сведений от Open-Meteo API...", color = DroneColors.Cyan, fontSize = 12.sp)
                            }
                        }
                        is WeatherState.Loaded -> {
                            val telemetry = weatherState.telemetry
                            val weatherDesc = weatherDescription(telemetry.weather.weatherCode)
                            Text("Погода: $weatherDesc, ветер ${"%.1f".format(telemetry.weather.windSpeedMs)} м/с", color = DroneColors.TextPrimary, fontSize = 12.sp)
                            Text("Модель: ${telemetry.model}", color = DroneColors.TextPrimary, fontSize = 12.sp)
                            Text("Прошивка: ${telemetry.firmware}", color = DroneColors.TextPrimary, fontSize = 12.sp)
                            Text("Дальность: ${telemetry.rangeKm} км", color = DroneColors.TextPrimary, fontSize = 12.sp)
                            Text("Сенсоры: ${telemetry.sensorType}", color = DroneColors.TextPrimary, fontSize = 12.sp)
                            Text(telemetry.notes, color = DroneColors.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                            UpdatedAtLabel(telemetry)
                        }
                        is WeatherState.Cached -> {
                            val telemetry = weatherState.telemetry
                            val weatherDesc = weatherDescription(telemetry.weather.weatherCode)
                            Text("Погода: $weatherDesc, ветер ${"%.1f".format(telemetry.weather.windSpeedMs)} м/с", color = DroneColors.TextPrimary, fontSize = 12.sp)
                            Text("Модель: ${telemetry.model}", color = DroneColors.TextPrimary, fontSize = 12.sp)
                            Text("Прошивка: ${telemetry.firmware}", color = DroneColors.TextPrimary, fontSize = 12.sp)
                            Text("Дальность: ${telemetry.rangeKm} км", color = DroneColors.TextPrimary, fontSize = 12.sp)
                            Text("Сенсоры: ${telemetry.sensorType}", color = DroneColors.TextPrimary, fontSize = 12.sp)
                            Text(telemetry.notes, color = DroneColors.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                            UpdatedAtLabel(telemetry)
                            if (!weatherState.canRetry) {
                                Text(weatherState.reason, color = DroneColors.Warning, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        is WeatherState.Failed -> {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(weatherState.message, color = DroneColors.Danger, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text("Сохранённых данных нет. Дрон остаётся полностью управляемым.", color = DroneColors.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
            }
        }
    }

    Spacer(modifier = Modifier.height(18.dp))

    Text(
        text = "Разведывательные вылеты (заправка ⚡):",
        fontWeight = FontWeight.Bold,
        color = DroneColors.Cyan,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp),
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val cost15 = drone.missionLaunchCost(15)
        val cost30 = drone.missionLaunchCost(30)
        val cost60 = drone.missionLaunchCost(60)

        Button(
            onClick = {
                soundManager.play(SoundManager.Effect.SUCCESS)
                onStartMission(15)
            },
            enabled = drone.canStartMission(15, credits),
            modifier = Modifier.weight(1f),
            colors = ButtonDefaults.buttonColors(containerColor = DroneColors.Cyan, contentColor = Color(0xFF0B0F14)),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(6.dp),
        ) {
            Text("15с (-${cost15}⚡)", fontWeight = FontWeight.Bold, fontSize = 11.sp)
        }
        Button(
            onClick = {
                soundManager.play(SoundManager.Effect.SUCCESS)
                onStartMission(30)
            },
            enabled = drone.canStartMission(30, credits),
            modifier = Modifier.weight(1f),
            colors = ButtonDefaults.buttonColors(containerColor = DroneColors.Cyan, contentColor = Color(0xFF0B0F14)),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(6.dp),
        ) {
            Text("30с (-${cost30}⚡)", fontWeight = FontWeight.Bold, fontSize = 11.sp)
        }
        Button(
            onClick = {
                soundManager.play(SoundManager.Effect.SUCCESS)
                onStartMission(60)
            },
            enabled = drone.canStartMission(60, credits),
            modifier = Modifier.weight(1f),
            colors = ButtonDefaults.buttonColors(containerColor = DroneColors.Pink, contentColor = Color.White),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(6.dp),
        ) {
            Text("60с (-${cost60}⚡)", fontWeight = FontWeight.Bold, fontSize = 11.sp)
        }
    }

    Spacer(modifier = Modifier.height(14.dp))

    Text(
        text = "Улучшения (Ранг ${drone.rankLevel}, цена ${drone.upgradeCost}⚡):",
        fontWeight = FontWeight.Bold,
        color = DroneColors.Pink,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp),
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        OutlinedButton(
            onClick = {
                soundManager.play(SoundManager.Effect.SUCCESS)
                onUpgradeBattery()
            },
            enabled = (drone.status != Drone.Status.ON_MISSION) && (credits >= drone.upgradeCost),
            modifier = Modifier.weight(1f),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = DroneColors.Cyan),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
        ) {
            Text("+${drone.batteryBoostAmount}% Заряд", fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
        OutlinedButton(
            onClick = {
                soundManager.play(SoundManager.Effect.SUCCESS)
                onUpgradeCargo()
            },
            enabled = (drone.status != Drone.Status.ON_MISSION) && (credits >= drone.upgradeCost),
            modifier = Modifier.weight(1f),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = DroneColors.Good),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
        ) {
            Text("+${drone.cargoBoostAmount}% Память", fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
        OutlinedButton(
            onClick = {
                soundManager.play(SoundManager.Effect.SUCCESS)
                onUpgradeCooling()
            },
            enabled = (drone.status != Drone.Status.ON_MISSION) && (credits >= drone.upgradeCost) && (drone.heatRate > 5),
            modifier = Modifier.weight(1f),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = DroneColors.Pink),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
        ) {
            Text("-${drone.coolingBoostAmount}°C Нагрев", fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
    }

    Spacer(modifier = Modifier.height(16.dp))

    Button(
        onClick = {
            soundManager.play(SoundManager.Effect.CLICK)
            onCollectData()
        },
        enabled = drone.canCollectData,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(containerColor = DroneColors.Cyan, contentColor = Color(0xFF0B0F14)),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(12.dp),
    ) {
        Text("Собрать данные окружения", fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }

    Spacer(modifier = Modifier.height(8.dp))

    Button(
        onClick = {
            soundManager.play(SoundManager.Effect.SUCCESS)
            onTransmitData()
        },
        enabled = drone.canTransmitData,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(containerColor = DroneColors.Pink, contentColor = Color.White),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(12.dp),
    ) {
        Text("Передать данные на базу", fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }

    Spacer(modifier = Modifier.height(8.dp))

    Button(
        onClick = {
            soundManager.play(SoundManager.Effect.SUCCESS)
            onHibernate()
        },
        enabled = drone.canHibernate,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2196F3), contentColor = Color.White),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(12.dp),
    ) {
        Text("Гибернация (зарядка и охлаждение)", fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }

    Spacer(modifier = Modifier.height(14.dp))

    OutlinedButton(
        onClick = {
            soundManager.play(SoundManager.Effect.WARNING)
            showResetConfirmDialog = true
        },
        enabled = drone.status != Drone.Status.ON_MISSION,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = DroneColors.Cyan),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(10.dp),
    ) {
        Text("Сброс до заводских настроек", fontWeight = FontWeight.SemiBold)
    }

    Spacer(modifier = Modifier.height(8.dp))

    OutlinedButton(
        onClick = {
            soundManager.play(SoundManager.Effect.DELETE)
            showDeleteConfirmDialog = true
        },
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = DroneColors.Danger,
            containerColor = DroneColors.DangerDark,
        ),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(10.dp),
    ) {
        Text("Списать (удалить дрон)", fontWeight = FontWeight.Bold)
    }

    if (showResetConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showResetConfirmDialog = false },
            title = { Text("Подтверждение сброса", color = DroneColors.Cyan, fontWeight = FontWeight.Bold) },
            text = { Text("Вы действительно хотите сбросить все параметры дрона '${drone.name}' до заводских настроек?", color = DroneColors.TextPrimary) },
            confirmButton = {
                Button(
                    onClick = {
                        soundManager.play(SoundManager.Effect.WARNING)
                        onReset()
                        showResetConfirmDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DroneColors.Cyan, contentColor = Color(0xFF0B0F14)),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("Сбросить", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { showResetConfirmDialog = false },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = DroneColors.Muted),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("Отмена")
                }
            },
            containerColor = DroneColors.Surface,
        )
    }

    if (showDeleteConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmDialog = false },
            title = { Text("Списание дрона", color = DroneColors.Danger, fontWeight = FontWeight.Bold) },
            text = { Text("Вы действительно хотите списать и удалить дрон '${drone.name}' из флота?", color = DroneColors.TextPrimary) },
            confirmButton = {
                Button(
                    onClick = {
                        soundManager.play(SoundManager.Effect.DELETE)
                        onDelete()
                        showDeleteConfirmDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DroneColors.Danger, contentColor = Color.White),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("Списать", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { showDeleteConfirmDialog = false },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = DroneColors.Muted),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("Отмена")
                }
            },
            containerColor = DroneColors.Surface,
        )
    }
}

@Composable
private fun NotFoundBox(onBack: () -> Unit) {
    Column(
        modifier = Modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "Дрон не найден или списан",
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            color = DroneColors.Danger,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Button(
            onClick = onBack,
            colors = ButtonDefaults.buttonColors(containerColor = DroneColors.Cyan, contentColor = Color(0xFF0B0F14)),
            shape = RoundedCornerShape(10.dp),
        ) {
            Text("Вернуться к списку", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun DetailMetricBar(label: String, value: Int, unit: String, color: Color, maxValue: Int = 100) {
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, fontSize = 13.sp, color = DroneColors.TextSecondary)
            Text("$value$unit", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = color)
        }
        Spacer(modifier = Modifier.height(4.dp))
        LinearProgressIndicator(
            progress = { if (maxValue > 0) (value / maxValue.toFloat()).coerceIn(0f, 1f) else 0f },
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp)),
            color = if (color == Color.Unspecified) DroneColors.Cyan else color,
            trackColor = DroneColors.SurfaceAlt,
        )
    }
}

@Composable
private fun UpdatedAtLabel(telemetry: DroneTelemetry) {
    val time = telemetry.fetchedAt
        ?.let { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(it)) }
        ?: "неизвестно"
    if (telemetry.isOnlineData) {
        Text(
            text = "Обновлено: $time",
            color = DroneColors.Good,
            fontSize = 11.sp,
            modifier = Modifier.padding(top = 2.dp),
        )
    } else {
        Text(
            text = "⚠ Данные могут быть устаревшими. Последнее обновление: $time",
            color = DroneColors.Warning,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}
