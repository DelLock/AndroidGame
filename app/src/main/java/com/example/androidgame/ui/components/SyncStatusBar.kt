package com.example.androidgame.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.androidgame.data.SyncStatus
import com.example.androidgame.util.formatLastSync
import kotlinx.coroutines.delay

@Composable
fun rememberNow(intervalMillis: Long = 10_000L): State<Long> {
    val lifecycleOwner = LocalLifecycleOwner.current
    return produceState(initialValue = System.currentTimeMillis(), lifecycleOwner, intervalMillis) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = System.currentTimeMillis()
                delay(intervalMillis)
            }
        }
    }
}

@Composable
fun SyncStatusBar(
    lastSyncAt: Long?,
    status: SyncStatus,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val now by rememberNow()
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Данные с сервера: ${formatLastSync(lastSyncAt, now)}",
                color = DroneColors.TextSecondary,
                fontSize = 12.sp,
            )
            if (status is SyncStatus.Failed) {
                Text(
                    text = "⚠ Нет свежих данных: ${status.reason}",
                    color = DroneColors.Warning,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        if (status is SyncStatus.Running) {
            CircularProgressIndicator(
                color = DroneColors.Cyan,
                strokeWidth = 2.dp,
                modifier = Modifier.size(18.dp),
            )
        } else {
            OutlinedButton(
                onClick = onRefresh,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = DroneColors.Cyan),
                shape = RoundedCornerShape(10.dp),
            ) {
                Text("Обновить", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
