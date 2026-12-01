package com.example.androidgame.domain.model

/** Порядок сортировки списка дронов. Сортировку выполняет база данных (ORDER BY). */
enum class DroneSort(val title: String) {
    DEFAULT("По порядку"),
    NAME("По названию"),
    BATTERY("По заряду"),
    RANK("По рангу"),
    TEMPERATURE("По нагреву"),
}

/** Параметры списка: поиск, фильтры и сортировка. Превращаются в один SQL-запрос. */
data class DroneListQuery(
    val search: String = "",
    val status: Drone.Status? = null,
    val onlyFavorites: Boolean = false,
    val sort: DroneSort = DroneSort.DEFAULT,
)
