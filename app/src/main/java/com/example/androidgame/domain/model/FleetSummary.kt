package com.example.androidgame.domain.model

data class FleetSummary(
    val total: Int,
    val ready: Int,
    val onMission: Int,
    val needAttention: Int,
    val credits: Int,
)
