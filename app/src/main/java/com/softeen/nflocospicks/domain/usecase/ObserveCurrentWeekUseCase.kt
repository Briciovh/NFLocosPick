package com.softeen.nflocospicks.domain.usecase

import com.softeen.nflocospicks.domain.model.ScheduleWeek
import com.softeen.nflocospicks.domain.repository.ScheduleRepository
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

class ObserveCurrentWeekUseCase @Inject constructor(
    private val scheduleRepository: ScheduleRepository
) {
    operator fun invoke(groupId: String): Flow<ScheduleWeek> =
        scheduleRepository.observeCurrentWeek(groupId)
}
