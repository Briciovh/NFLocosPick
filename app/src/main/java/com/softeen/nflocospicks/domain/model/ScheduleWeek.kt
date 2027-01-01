package com.softeen.nflocospicks.domain.model

/**
 * Una semana del calendario tal como la publica el servidor. [weekId] es el que
 * usa el scoring; es vacío cuando la semana no tiene partidos.
 */
data class ScheduleWeek(
    val weekId: String,
    val seasonType: SeasonType,
    val weekNumber: Int,
    val games: List<Game>
)
