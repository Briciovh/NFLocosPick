package com.softeen.nflocospicks.data.remote.firebase

import com.softeen.nflocospicks.domain.model.Game
import com.softeen.nflocospicks.domain.model.GameStatus
import com.softeen.nflocospicks.domain.model.ScheduleWeek
import com.softeen.nflocospicks.domain.model.SeasonType

/** nflMeta/current. [weekDocId] es null entre semanas o fuera de temporada. */
data class ScheduleMeta(val season: Int, val weekDocId: String?)

internal fun scheduleWeekDocId(season: Int, seasonType: SeasonType, weekNumber: Int): String =
    "$season-${seasonType.name.lowercase()}-${weekNumber.toString().padStart(2, '0')}"

/** Sin season el documento no sirve (p. ej. creado solo con un error de sincronización). */
internal fun Map<String, Any?>.toScheduleMeta(): ScheduleMeta? {
    val season = (this["season"] as? Number)?.toInt() ?: return null
    return ScheduleMeta(season, this["weekDocId"] as? String)
}

internal fun Map<String, Any?>.toScheduleWeek(): ScheduleWeek? {
    val seasonType = (this["seasonType"] as? String).toSeasonTypeOrNull() ?: return null
    val weekNumber = (this["weekNumber"] as? Number)?.toInt() ?: return null
    val games = (this["games"] as? List<*>).orEmpty().mapNotNull { (it as? Map<*, *>)?.toGame() }
    return ScheduleWeek(this["weekId"] as? String ?: "", seasonType, weekNumber, games)
}

private fun String?.toSeasonTypeOrNull(): SeasonType? = SeasonType.entries.firstOrNull { it.name == this }

/**
 * Sirve para nflWeeks y para el resumen de groups/{groupId}/weeks, que no trae
 * marcadores, récords ni tipo de semana.
 */
internal fun Map<*, *>.toGame(): Game? {
    return Game(
        id             = this["id"] as? String ?: return null,
        weekId         = this["weekId"] as? String ?: return null,
        homeTeam       = this["homeTeam"] as? String ?: return null,
        awayTeam       = this["awayTeam"] as? String ?: return null,
        homeTeamAbbr   = this["homeTeamAbbr"] as? String ?: return null,
        awayTeamAbbr   = this["awayTeamAbbr"] as? String ?: return null,
        kickoffTime    = (this["kickoffTime"] as? Number)?.toLong() ?: return null,
        homeScore      = (this["homeScore"] as? Number)?.toInt(),
        awayScore      = (this["awayScore"] as? Number)?.toInt(),
        status         = GameStatus.entries.firstOrNull { it.name == this["status"] } ?: GameStatus.SCHEDULED,
        homeTeamRecord = this["homeTeamRecord"] as? String,
        awayTeamRecord = this["awayTeamRecord"] as? String,
        seasonType     = (this["seasonType"] as? String).toSeasonTypeOrNull() ?: SeasonType.REGULAR,
        weekNumber     = (this["weekNumber"] as? Number)?.toInt() ?: 0
    )
}
