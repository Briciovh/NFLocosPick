package com.softeen.nflocospicks.data.repository

import com.google.common.truth.Truth.assertThat
import com.softeen.nflocospicks.data.remote.firebase.FirebaseScheduleDataSource
import com.softeen.nflocospicks.data.remote.firebase.ScheduleMeta
import com.softeen.nflocospicks.data.remote.firebase.Snapshot
import com.softeen.nflocospicks.domain.model.Game
import com.softeen.nflocospicks.domain.model.GameStatus
import com.softeen.nflocospicks.domain.model.ScheduleWeek
import com.softeen.nflocospicks.domain.model.SeasonType
import com.softeen.nflocospicks.domain.repository.ScheduleUnavailableException
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleRepositoryImplTest {

    private val dataSource = mockk<FirebaseScheduleDataSource>(relaxed = true)
    private val repo = ScheduleRepositoryImpl(dataSource)

    private val current = "2026-regular-17"

    // FINAL: el desplazamiento de debug no lo toca, así se pueden comparar exactos.
    private fun game(id: String, status: GameStatus = GameStatus.FINAL, kickoff: Long = 0L) = Game(
        id = id, weekId = "2027-week-17", homeTeam = "H", awayTeam = "A", homeTeamAbbr = "H",
        awayTeamAbbr = "A", kickoffTime = kickoff, homeScore = null, awayScore = null, status = status
    )

    private fun week(number: Int = 17, vararg games: Game) =
        ScheduleWeek("2027-week-$number", SeasonType.REGULAR, number, games.toList())

    private fun meta(weekDocId: String? = current) {
        every { dataSource.observeMeta() } returns flowOf(Snapshot(ScheduleMeta(2026, weekDocId), false))
    }

    @Test
    fun `current week comes from meta and its summary is cached for the group`() = runTest {
        meta()
        val stored = week(17, game("1"))
        every { dataSource.observeWeek(current) } returns flowOf(Snapshot(stored, false))

        assertThat(repo.observeCurrentWeek("g1").first()).isEqualTo(stored)

        verify(exactly = 1) { dataSource.cacheGames("g1", "2027-week-17", stored.games) }
    }

    @Test
    fun `summary is not written from cache data and not rewritten for score changes`() = runTest {
        meta()
        val first = week(17, game("1"))
        val scored = week(17, game("1").copy(homeScore = 7))
        every { dataSource.observeWeek(current) } returns
            flowOf(Snapshot(first, true), Snapshot(first, false), Snapshot(scored, false))

        repo.observeCurrentWeek("g1").toList()

        verify(exactly = 1) { dataSource.cacheGames(any(), any(), any()) }
    }

    @Test
    fun `without a current week picks the next one with games and writes nothing`() = runTest {
        meta(weekDocId = null)
        val past = week(16, game("1", kickoff = 0L))
        val next = week(18, game("2", kickoff = Long.MAX_VALUE))
        every { dataSource.observeSeason(2026) } returns flowOf(Snapshot(listOf(next, past), false))

        assertThat(repo.observeCurrentWeek("g1").first()).isEqualTo(next)

        verify(exactly = 0) { dataSource.cacheGames(any(), any(), any()) }
    }

    @Test
    fun `a browsed week that does not exist is empty and reads the meta season`() = runTest {
        meta()
        every { dataSource.observeWeek("2026-postseason-02") } returns flowOf(Snapshot(null, false))

        val result = repo.observeWeek(SeasonType.POSTSEASON, 2).first()

        assertThat(result.games).isEmpty()
        assertThat(result.weekId).isEmpty()
        verify(exactly = 0) { dataSource.cacheGames(any(), any(), any()) }
    }

    @Test
    fun `missing meta fails instead of guessing a week`() = runTest {
        every { dataSource.observeMeta() } returns flowOf(Snapshot<ScheduleMeta?>(null, false))

        val error = runCatching { repo.observeCurrentWeek("g1").first() }.exceptionOrNull()

        assertThat(error).isInstanceOf(ScheduleUnavailableException::class.java)
    }

    @Test
    fun `fails after 15 s without a first response but stays open after it`() = runTest {
        val metaFlow = MutableSharedFlow<Snapshot<ScheduleMeta?>>()
        every { dataSource.observeMeta() } returns metaFlow

        val silent = runCatching { repo.observeWeek(SeasonType.REGULAR, 17).first() }
        assertThat(silent.exceptionOrNull()).isInstanceOf(ScheduleUnavailableException::class.java)

        every { dataSource.observeMeta() } returns MutableStateFlow(Snapshot(ScheduleMeta(2026, null), false))
        every { dataSource.observeWeek(current) } returns MutableStateFlow(Snapshot(week(17, game("1")), false))
        val job = launch { repo.observeWeek(SeasonType.REGULAR, 17).toList() }
        runCurrent()
        advanceTimeBy(FIRST_RESPONSE_TIMEOUT_MS * 10)

        assertThat(job.isActive).isTrue()
        job.cancel()
    }
}
