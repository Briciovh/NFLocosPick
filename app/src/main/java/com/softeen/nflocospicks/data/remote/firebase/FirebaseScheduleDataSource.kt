package com.softeen.nflocospicks.data.remote.firebase

import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.MetadataChanges
import com.softeen.nflocospicks.domain.model.Game
import com.softeen.nflocospicks.domain.model.ScheduleWeek
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import timber.log.Timber
import javax.inject.Inject

/** [value] null = el servidor confirmó que no existe (o no se pudo leer su formato). */
data class Snapshot<T>(val value: T, val fromCache: Boolean)

class FirebaseScheduleDataSource @Inject constructor(
    private val firestore: FirebaseFirestore
) {

    fun observeMeta(): Flow<Snapshot<ScheduleMeta?>> =
        firestore.collection("nflMeta").document("current").observe { it.toScheduleMeta() }

    fun observeWeek(docId: String): Flow<Snapshot<ScheduleWeek?>> =
        firestore.collection("nflWeeks").document(docId).observe { it.toScheduleWeek() }

    fun observeSeason(season: Int): Flow<Snapshot<List<ScheduleWeek>>> = callbackFlow {
        val registration = firestore.collection("nflWeeks").whereEqualTo("season", season)
            .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
                if (error != null) close(error)
                // Solo respuesta del servidor: la caché puede traer apenas algunas semanas.
                else if (snapshot != null && !snapshot.metadata.isFromCache) {
                    val weeks = snapshot.documents.mapNotNull { it.data?.toScheduleWeek() }
                    trySend(Snapshot(weeks, snapshot.metadata.isFromCache))
                }
            }
        awaitClose { registration.remove() }
    }

    /**
     * Resumen en groups/{groupId}/weeks/{weekId}: lo usa el historial de las versiones
     * anteriores de la app. Sin await: sin conexión la tarea no termina hasta sincronizar.
     */
    fun cacheGames(groupId: String, weekId: String, games: List<Game>) {
        val serialized = games.map { game ->
            mapOf(
                "id"           to game.id,
                "weekId"       to game.weekId,
                "homeTeam"     to game.homeTeam,
                "awayTeam"     to game.awayTeam,
                "homeTeamAbbr" to game.homeTeamAbbr,
                "awayTeamAbbr" to game.awayTeamAbbr,
                "kickoffTime"  to game.kickoffTime,
                "status"       to game.status.name
            )
        }
        firestore.collection("groups").document(groupId)
            .collection("weeks").document(weekId)
            .set(mapOf("games" to serialized))
            .addOnFailureListener { Timber.w(it, "No se pudo guardar el resumen de la semana (no fatal)") }
    }

    // Un documento ausente o incompleto en caché no se emite: puede estar por llegar.
    private fun <T> DocumentReference.observe(map: (Map<String, Any?>) -> T?): Flow<Snapshot<T?>> = callbackFlow {
        val registration = addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
            if (error != null) close(error)
            else if (snapshot != null) {
                val value = snapshot.data?.let(map)
                if (value != null || !snapshot.metadata.isFromCache) {
                    trySend(Snapshot(value, snapshot.metadata.isFromCache))
                }
            }
        }
        awaitClose { registration.remove() }
    }
}
