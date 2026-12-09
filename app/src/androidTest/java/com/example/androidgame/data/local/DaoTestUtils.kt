package com.example.androidgame.data.local

import kotlinx.coroutines.flow.first

suspend fun DroneDao.searchOnce(
    query: String,
    status: String,
    onlyFavorites: Boolean,
    sort: String,
): List<DroneEntity> = observeSearch(query, status, onlyFavorites, sort).first()
