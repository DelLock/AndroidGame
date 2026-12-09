package com.example.androidgame.domain.model

enum class DroneSort(val title: String) {
    DEFAULT("По порядку"),
    NAME("По названию"),
    BATTERY("По заряду"),
    RANK("По рангу"),
    TEMPERATURE("По нагреву"),
}

data class DroneListQuery(
    val search: String = "",
    val status: Drone.Status? = null,
    val onlyFavorites: Boolean = false,
    val sort: DroneSort = DroneSort.DEFAULT,
)
