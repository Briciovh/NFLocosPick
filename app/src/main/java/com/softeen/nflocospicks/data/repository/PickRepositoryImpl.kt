package com.softeen.nflocospicks.data.repository

import com.softeen.nflocospicks.data.remote.firebase.FirebasePickDataSource
import com.softeen.nflocospicks.data.remote.firebase.legacyWeekId
import com.softeen.nflocospicks.domain.model.Pick
import com.softeen.nflocospicks.domain.repository.PickRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject

class PickRepositoryImpl @Inject constructor(
    private val dataSource: FirebasePickDataSource
) : PickRepository {

    override suspend fun submitPick(
        groupId: String,
        weekId: String,
        userId: String,
        gameId: String,
        teamAbbr: String
    ) = dataSource.submitPick(groupId, weekId, userId, gameId, teamAbbr)

    override fun observeWeekPicks(
        groupId: String,
        weekId: String,
        userId: String
    ): Flow<Map<String, Pick>> {
        val picks = dataSource.observePicksForWeek(groupId, weekId, userId)
        val legacy = legacyWeekId(weekId) ?: return picks
        // Si un partido está en ambos IDs gana el nuevo.
        return combine(dataSource.observePicksForWeek(groupId, legacy, userId), picks) { old, new -> old + new }
    }
}
