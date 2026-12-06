package com.example.androidgame.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.example.androidgame.ui.detail.DroneDetailScreen
import com.example.androidgame.ui.detail.DroneDetailViewModel
import com.example.androidgame.ui.list.DroneListScreen
import com.example.androidgame.ui.list.DroneListViewModel
import kotlinx.serialization.Serializable

@Serializable
data object DroneListKey : NavKey

@Serializable
data class DroneDetailKey(val droneId: Int) : NavKey

@Composable
fun DroneNavigation(modifier: Modifier = Modifier) {
    val backStack = rememberNavBackStack(DroneListKey)
    val listViewModel: DroneListViewModel = hiltViewModel()

    NavDisplay(
        backStack = backStack,
        modifier = modifier,
        onBack = { backStack.removeLastOrNull() },
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
        ),
        entryProvider = entryProvider {
            entry<DroneListKey> {
                val state = listViewModel.uiState
                LaunchedEffect(listViewModel.repoVersion) {
                    listViewModel.onRepositoryVersionChanged(listViewModel.repoVersion)
                }
                DroneListScreen(
                    state = state,
                    soundManager = listViewModel.soundManager,
                    onSearchQueryChange = listViewModel::onSearchQueryChange,
                    onFilterChange = listViewModel::onFilterChange,
                    onSortChange = listViewModel::onSortChange,
                    onToggleFavoritesOnly = listViewModel::onToggleFavoritesOnly,
                    onToggleFavorite = listViewModel::onToggleFavorite,
                    onAddDrone = listViewModel::onAddDrone,
                    onDeleteDrone = listViewModel::onDeleteDrone,
                    onRestoreDeletedDrone = listViewModel::onRestoreDeletedDrone,
                    onDismissMissionNotice = listViewModel::onDismissMissionNotice,
                    onClearWriteError = listViewModel::onClearWriteError,
                    onHibernateAll = listViewModel::onHibernateAll,
                    onTransmitAll = listViewModel::onTransmitAll,
                    onSelectDrone = { id ->
                        if (backStack.lastOrNull() == DroneListKey) {
                            backStack.add(DroneDetailKey(id))
                        }
                    },
                )
            }
            entry<DroneDetailKey> { key ->
                val viewModel = hiltViewModel<DroneDetailViewModel, DroneDetailViewModel.Factory>(
                    creationCallback = { it.create(key.droneId) },
                )
                val close: () -> Unit = {
                    if (backStack.lastOrNull() == key) {
                        backStack.removeLastOrNull()
                    }
                }
                DroneDetailScreen(
                    state = viewModel.uiState,
                    soundManager = viewModel.soundManager,
                    onRefreshWeather = viewModel::onRefreshWeather,
                    onRename = viewModel::onRename,
                    onSetBase = viewModel::onSetBase,
                    onCollectData = viewModel::onCollectData,
                    onTransmitData = viewModel::onTransmitData,
                    onHibernate = viewModel::onHibernate,
                    onReset = viewModel::onReset,
                    onStartMission = viewModel::onStartMission,
                    onUpgradeBattery = viewModel::onUpgradeBattery,
                    onUpgradeCargo = viewModel::onUpgradeCargo,
                    onUpgradeCooling = viewModel::onUpgradeCooling,
                    onToggleFavorite = viewModel::onToggleFavorite,
                    onDelete = {
                        listViewModel.onDeleteDrone(key.droneId)
                        close()
                    },
                    onBack = close,
                )
            }
        },
    )
}
