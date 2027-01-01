package com.softeen.nflocospicks.data.remote.firebase

import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.softeen.nflocospicks.domain.model.Pick
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.tasks.await
import javax.inject.Inject

class FirebasePickDataSource @Inject constructor(
    private val firestore: FirebaseFirestore
) {
    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun weekDoc(groupId: String, weekId: String) =
        firestore.collection("groups").document(groupId)
            .collection("weeks").document(weekId)

    private fun picksDoc(groupId: String, weekId: String, userId: String) =
        weekDoc(groupId, weekId).collection("picks").document(userId)

    private fun resultsDoc(groupId: String, weekId: String, userId: String) =
        weekDoc(groupId, weekId).collection("results").document(userId)

    // ── Operaciones ───────────────────────────────────────────────────────────

    /**
     * Guarda el pick del usuario para [gameId] usando merge para no sobreescribir
     * picks de otros partidos en el mismo documento.
     * Estructura Firestore: picks/{userId} → { "{gameId}": { "pickedTeam": "KC" } }
     */
    suspend fun submitPick(
        groupId: String,
        weekId: String,
        userId: String,
        gameId: String,
        teamAbbr: String
    ) {
        val data = mapOf(gameId to mapOf("pickedTeam" to teamAbbr))
        picksDoc(groupId, weekId, userId)
            .set(data, SetOptions.merge())
            .await()
    }

    /**
     * Picks del usuario para la semana, en vivo: picks/{userId} (pickedTeam, lo
     * escribe el usuario) más results/{userId} (isCorrect/scoredAt, solo Cloud
     * Functions; ver firestore.rules).
     */
    fun observePicksForWeek(
        groupId: String,
        weekId: String,
        userId: String
    ): Flow<Map<String, Pick>> =
        combine(
            picksDoc(groupId, weekId, userId).observeData(),
            resultsDoc(groupId, weekId, userId).observeData()
        ) { picks, results -> toPicks(picks, results) }

    // Un documento que no existe se emite vacío: es lo normal antes del primer pick.
    private fun DocumentReference.observeData(): Flow<Map<String, Any?>> = callbackFlow {
        val registration = addSnapshotListener { snapshot, error ->
            if (error != null) close(error)
            else if (snapshot != null) trySend(snapshot.data.orEmpty())
        }
        awaitClose { registration.remove() }
    }
}

internal fun toPicks(picks: Map<String, Any?>, results: Map<String, Any?>): Map<String, Pick> =
    picks.mapNotNull { (gameId, value) ->
        val pickedTeam = (value as? Map<*, *>)?.get("pickedTeam") as? String ?: return@mapNotNull null
        val result = results[gameId] as? Map<*, *>
        gameId to Pick(
            gameId     = gameId,
            pickedTeam = pickedTeam,
            isCorrect  = result?.get("isCorrect") as? Boolean,
            scoredAt   = (result?.get("scoredAt") as? Number)?.toLong()
        )
    }.toMap()

/** Apps anteriores guardan los picks de postemporada sin el prefijo "post-". */
internal fun legacyWeekId(weekId: String): String? =
    if ("-post-week-" in weekId) weekId.replace("-post-week-", "-week-") else null
