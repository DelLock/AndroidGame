package com.example.androidgame.ui.testmode

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.androidgame.data.DroneRepository
import com.example.androidgame.data.MockScenario
import com.example.androidgame.data.MockServerController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class TestModeViewModel @Inject constructor(
    private val controller: MockServerController,
    private val repo: DroneRepository,
) : ViewModel() {

    fun addManyDrones() {
        viewModelScope.launch {
            repo.addDrones(30)
        }
    }

    val scenario: MockScenario get() = controller.scenario

    fun select(scenario: MockScenario) {
        controller.scenario = scenario
    }
}

/** Панель тестового режима: что «ответит сервер» на следующие запросы погоды. */
@Composable
fun TestModeOverlay(modifier: Modifier = Modifier) {
    val viewModel: TestModeViewModel = hiltViewModel()
    var expanded by rememberSaveable { mutableStateOf(false) }

    Surface(
        modifier = modifier.padding(8.dp),
        shape = RoundedCornerShape(12.dp),
        color = Color(0xE61A1F29),
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Text(
                text = "🧪 Тест-режим: ${viewModel.scenario.title} ${if (expanded) "▴" else "▾"}",
                color = Color(0xFFFFB347),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable { expanded = !expanded },
            )
            if (expanded) {
                Text(
                    text = "➕ Добавить 30 дронов (проверка списка)",
                    color = Color(0xFFE6EDF3),
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clickable { viewModel.addManyDrones() }
                        .padding(vertical = 4.dp),
                )
                MockScenario.entries.forEach { option ->
                    Text(
                        text = (if (option == viewModel.scenario) "● " else "○ ") + option.title,
                        color = if (option == viewModel.scenario) Color(0xFF4DD0E1) else Color(0xFFE6EDF3),
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clickable { viewModel.select(option) }
                            .padding(vertical = 4.dp),
                    )
                }
            }
        }
    }
}
