package com.softeen.nflocospicks.domain.usecase

import com.softeen.nflocospicks.domain.model.Pick
import com.softeen.nflocospicks.domain.repository.PickRepository
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

class ObserveWeekPicksUseCase @Inject constructor(
    private val pickRepository: PickRepository
) {
    operator fun invoke(groupId: String, weekId: String, userId: String): Flow<Map<String, Pick>> =
        pickRepository.observeWeekPicks(groupId, weekId, userId)
}
