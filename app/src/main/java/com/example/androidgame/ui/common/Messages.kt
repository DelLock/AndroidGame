package com.example.androidgame.ui.common

import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.androidgame.ui.components.DroneColors
import kotlinx.coroutines.flow.Flow

data class UiMessage(val text: String, val long: Boolean = false)

@Composable
fun MessageEffect(messages: Flow<UiMessage>, hostState: SnackbarHostState) {
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(messages, hostState, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            messages.collect { message ->
                hostState.showSnackbar(
                    message = message.text,
                    duration = if (message.long) SnackbarDuration.Long else SnackbarDuration.Short,
                )
            }
        }
    }
}

@Composable
fun DroneSnackbarHost(hostState: SnackbarHostState) {
    SnackbarHost(hostState) { data ->
        Snackbar(
            snackbarData = data,
            containerColor = DroneColors.SurfaceAlt,
            contentColor = DroneColors.TextPrimary,
        )
    }
}
