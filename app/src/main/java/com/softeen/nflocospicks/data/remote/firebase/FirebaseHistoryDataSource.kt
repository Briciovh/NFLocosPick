package com.softeen.nflocospicks.data.remote.firebase

import com.google.firebase.firestore.FirebaseFirestore
import com.softeen.nflocospicks.domain.model.Game
import com.softeen.nflocospicks.domain.model.GamePickResult
import com.softeen.nflocospicks.domain.model.WeekHistoryEntry
import kotlinx.coroutines.tasks.await
import timber.log.Timber
import javax.inject.Inject

class FirebaseHistoryDataSource @Inject constructor(
    private val firestore: FirebaseFirestore
) {
    suspend fun getPickHistory(groupId: String, userId: String): List<WeekHistoryEntry> {
        val weeks = firestore
            .collection("groups").document(groupId)
            .collection("weeks")

        val cached = weeks.get().await().documents.associate { it.id to parseGames(it.get("games")) }

        val standingsDoc = firestore
            .collection("standings").document(groupId)
            .collection("members").document(userId)
            .get().await()

        @Suppress("UNCHECKED_CAST")
        val weeklyBreakdown = (standingsDoc.get("weeklyBreakdown") as? Map<String, Any>)
            ?.mapValues { (_, v) -> (v as? Number)?.toInt() ?: 0 }
            ?: emptyMap()

        // Si falla, el historial sale solo del resumen del grupo.
        val nfl = try {
            firestore.collection("nflWeeks").get().await().documents
                .mapNotNull { it.data?.toScheduleWeek() }
                .filter { it.weekId.isNotEmpty() }
                .associate { it.weekId to it.games }
        } catch (e: Exception) {
            Timber.w(e, "No se pudo leer nflWeeks para el historial (no fatal)")
            emptyMap()
        }

        val entries = planHistoryWeeks(nfl, cached, weeklyBreakdown.keys).map { week ->
            val gameIds = week.games.map { it.id }.toSet()
            val picks = mutableMapOf<String, Pair<String, Map<*, *>?>>()

            for (pickId in week.pickIds) {
                val weekRef = weeks.document(pickId)
                val picksData = weekRef.collection("picks").document(userId).get().await().data.orEmpty()
                if (picksData.isEmpty()) continue
                // isCorrect/scoredAt/winnerTeamAbbr viven en results/{userId}, no en
                // picks/{userId}: solo la Cloud Function de scoring puede escribirlos.
                val results = weekRef.collection("results").document(userId).get().await().data.orEmpty()

                for ((gameId, value) in picksData) {
                    if (gameId !in gameIds) continue
                    val pickedTeam = (value as? Map<*, *>)?.get("pickedTeam") as? String ?: continue
                    picks[gameId] = pickedTeam to (results[gameId] as? Map<*, *>)
                }
            }

            val gamePickResults = week.games.map { game ->
                val pick = picks[game.id]
                val result = pick?.second
                GamePickResult(
                    game           = game,
                    pickedTeam     = pick?.first,
                    isCorrect      = result?.get("isCorrect") as? Boolean,
                    scoredAt       = (result?.get("scoredAt") as? Number)?.toLong(),
                    winnerTeamAbbr = (result?.get("winnerTeamAbbr") as? String)?.takeIf { it.isNotEmpty() }
                )
            }.sortedBy { it.game.kickoffTime }

            WeekHistoryEntry(
                weekId     = week.weekId,
                weekPoints = week.points(weeklyBreakdown),
                picks      = gamePickResults
            )
        }

        // Por fecha: como texto, "post-week" quedaría antes que "week".
        return entries.sortedByDescending { entry -> entry.picks.maxOf { it.game.kickoffTime } }
    }

    private fun parseGames(raw: Any?): List<Game> =
        (raw as? List<*>).orEmpty().mapNotNull { (it as? Map<*, *>)?.toGame() }
}
