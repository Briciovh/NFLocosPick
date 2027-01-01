package com.softeen.nflocospicks.domain.usecase

import com.softeen.nflocospicks.domain.model.ScheduleWeek
import com.softeen.nflocospicks.domain.model.SeasonType
import com.softeen.nflocospicks.domain.repository.ScheduleRepository
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

class ObserveWeekUseCase @Inject constructor(
    private val scheduleRepository: ScheduleRepository
) {
    operator fun invoke(seasonType: SeasonType, weekNumber: Int): Flow<ScheduleWeek> =
        scheduleRepository.observeWeek(seasonType, weekNumber)
}
