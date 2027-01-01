package com.softeen.nflocospicks.domain.repository

import com.softeen.nflocospicks.domain.model.Pick
import kotlinx.coroutines.flow.Flow

interface PickRepository {
    /**
     * Guarda o actualiza el pick de un usuario para un partido específico.
     * Usa merge para no sobreescribir picks de otros partidos.
     */
    suspend fun submitPick(
        groupId: String,
        weekId: String,
        userId: String,
        gameId: String,
        teamAbbr: String
    )

    /** Picks del usuario para la semana, con su resultado cuando ya se puntuó. */
    fun observeWeekPicks(
        groupId: String,
        weekId: String,
        userId: String
    ): Flow<Map<String, Pick>>
}
