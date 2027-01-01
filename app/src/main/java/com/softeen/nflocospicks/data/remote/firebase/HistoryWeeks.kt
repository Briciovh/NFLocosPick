package com.softeen.nflocospicks.data.remote.firebase

import com.softeen.nflocospicks.domain.model.Game

/**
 * Una semana del historial. [pickIds] son los documentos groups/{gid}/weeks donde
 * pueden estar sus picks, en orden de prioridad creciente (gana el último).
 * [rawIds] son los IDs que de verdad corresponden a esta semana.
 */
internal data class HistoryWeek(
    val weekId: String,
    val pickIds: List<String>,
    val rawIds: List<String>,
    val games: List<Game>
) {
    // No se usa pickIds: en septiembre el ID viejo pasa a ser de otra semana.
    fun points(breakdown: Map<String, Int>): Int =
        breakdown[weekId] ?: rawIds.firstNotNullOfOrNull { breakdown[it] } ?: 0
}

/**
 * Decide qué semanas forman el historial y de dónde salen sus partidos:
 * - [nfl]: nflWeeks por weekId, con marcador y estado al día.
 * - [cached]: resumen en groups/{gid}/weeks, respaldo para temporadas que nflWeeks no tiene.
 * - [scoredWeekIds]: semanas en standings.weeklyBreakdown.
 *
 * Apps anteriores guardan la postemporada como "{año}-week-NN"; si sus partidos
 * pertenecen a una semana "post-week" se agrupan con ella.
 */
internal fun planHistoryWeeks(
    nfl: Map<String, List<Game>>,
    cached: Map<String, List<Game>>,
    scoredWeekIds: Set<String>
): List<HistoryWeek> {
    val nflWeekIdByGame = nfl.flatMap { (weekId, games) -> games.map { it.id to weekId } }.toMap()

    fun canonical(rawId: String): String =
        cached[rawId].orEmpty().firstNotNullOfOrNull { nflWeekIdByGame[it.id] } ?: rawId

    return (cached.keys + scoredWeekIds)
        .groupBy { canonical(it) }
        .mapNotNull { (weekId, rawIds) ->
            val games = nfl[weekId]
                ?: cached[weekId]
                ?: rawIds.firstNotNullOfOrNull { cached[it] }
            if (games.isNullOrEmpty()) return@mapNotNull null
            // En postemporada siempre se lee el ID viejo: en septiembre su resumen
            // se sobrescribe, pero los picks de enero siguen ahí.
            val pickIds = (listOfNotNull(legacyWeekId(weekId)) + rawIds + weekId)
                .reversed().distinct().reversed()
            HistoryWeek(weekId, pickIds, rawIds, games)
        }
}
