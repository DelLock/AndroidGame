package com.example.androidgame.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.androidgame.domain.model.FleetSummary

@Composable
fun FleetSummaryCard(summary: FleetSummary?, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = DroneColors.Surface),
        shape = RoundedCornerShape(14.dp),
    ) {
        if (summary == null) {
            Text(
                text = "Сводка загружается…",
                color = DroneColors.Muted,
                fontSize = 12.sp,
                modifier = Modifier.padding(14.dp),
            )
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SummaryStat("Дронов", summary.total.toString(), DroneColors.TextPrimary)
                SummaryStat("Готовы", summary.ready.toString(), DroneColors.Good)
                SummaryStat("На миссии", summary.onMission.toString(), DroneColors.Cyan)
                SummaryStat("Внимание", summary.needAttention.toString(), DroneColors.Warning)
                SummaryStat("Кредиты", "${summary.credits}⚡", DroneColors.Good)
            }
        }
    }
}

@Composable
private fun RowScope.SummaryStat(label: String, value: String, color: Color) {
    Column(
        modifier = Modifier.weight(1f),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value,
            color = color,
            fontSize = 16.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
        Text(
            text = label,
            color = DroneColors.Muted,
            fontSize = 10.sp,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}
