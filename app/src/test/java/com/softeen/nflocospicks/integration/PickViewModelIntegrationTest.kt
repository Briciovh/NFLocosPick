package com.softeen.nflocospicks.integration

import androidx.lifecycle.SavedStateHandle
import com.softeen.nflocospicks.analytics.AppLogger
import com.softeen.nflocospicks.domain.model.Game
import com.softeen.nflocospicks.domain.model.GameStatus
import com.softeen.nflocospicks.domain.model.MockSessionState
import com.softeen.nflocospicks.domain.model.Pick
import com.softeen.nflocospicks.domain.model.ScheduleWeek
import com.softeen.nflocospicks.domain.model.User
import com.softeen.nflocospicks.domain.model.UserPreferences
import com.softeen.nflocospicks.domain.repository.MockSessionRepository
import com.softeen.nflocospicks.domain.repository.PickRepository
import com.softeen.nflocospicks.domain.repository.UserPreferencesRepository
import com.softeen.nflocospicks.domain.repository.UserRepository
import com.softeen.nflocospicks.domain.model.NflSeasonCalendar
import com.softeen.nflocospicks.domain.model.SeasonType
import com.softeen.nflocospicks.domain.usecase.ObserveCurrentWeekUseCase
import com.softeen.nflocospicks.domain.usecase.ObserveWeekUseCase
import com.softeen.nflocospicks.domain.usecase.ObserveWeekPicksUseCase
import com.softeen.nflocospicks.domain.usecase.ScoreWeekPicksUseCase
import com.softeen.nflocospicks.domain.usecase.SubmitPickUseCase
import com.softeen.nflocospicks.presentation.picks.PickUiState
import com.softeen.nflocospicks.presentation.picks.PickViewModel
import com.softeen.nflocospicks.util.MainCoroutineRule
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Integration tests: PickViewModel + real SubmitPickUseCase + FakePickRepository.
 *
 * Unit tests (Step 4) verified the ViewModel's state machine using mocked use cases.
 * These tests verify that the real use case's business rule (kickoff lock) flows
 * correctly through the ViewModel's pick-write and error handling.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PickViewModelIntegrationTest {

    @get:Rule
    val coroutineRule = MainCoroutineRule()

    // ── Fake repository — captures calls made by the real use case ─────────────

    private class FakePickRepository : PickRepository {
        var submitCalled = false
        var lastTeamAbbr: String? = null
        var lastWeekId: String? = null

        override suspend fun submitPick(
            groupId: String, weekId: String, userId: String,
            gameId: String, teamAbbr: String
        ) {
            submitCalled = true
            lastTeamAbbr = teamAbbr
            lastWeekId = weekId
            picks.value = mapOf(gameId to Pick(gameId, teamAbbr, null, null))
        }

        override fun observeWeekPicks(
            groupId: String, weekId: String, userId: String
        ): Flow<Map<String, Pick>> = picks

        private val picks = MutableStateFlow<Map<String, Pick>>(emptyMap())
    }

    // ── Shared mocks (not the subject under test) ─────────────────────────────

    private val currentWeekUseCase        = mockk<ObserveCurrentWeekUseCase>()
    private val observeWeekUseCase = mockk<ObserveWeekUseCase>()
    private val scoreUseCase           = mockk<ScoreWeekPicksUseCase>()
    private val userRepo               = mockk<UserRepository>()
    private val prefsRepo              = mockk<UserPreferencesRepository>()
    private val mockSessionRepo        = mockk<MockSessionRepository>()
    private val logger                 = mockk<AppLogger>(relaxed = true)

    private val testUser = User(uid = "user1", displayName = "Test", email = "t@t.com", photoUrl = null)

    private val testGame = Game(
        id = "game1", weekId = "2025-week-12",
        homeTeam = "Chiefs", awayTeam = "Raiders",
        homeTeamAbbr = "KC", awayTeamAbbr = "LV",
        kickoffTime = Long.MAX_VALUE,
        homeScore = null, awayScore = null,
        status = GameStatus.SCHEDULED,
        weekNumber = 12
    )

    private fun week(vararg games: Game) = games.first().let {
        ScheduleWeek(it.weekId, it.seasonType, it.weekNumber, games.toList())
    }

    @Before
    fun setUp() {
        every { userRepo.getCurrentUser() }              returns testUser
        every { prefsRepo.preferencesFlow }              returns flowOf(UserPreferences())
        every { mockSessionRepo.sessionFlow }            returns flowOf(MockSessionState())
        every { currentWeekUseCase(any()) }               returns flowOf(week(testGame))
        every { observeWeekUseCase(any(), any()) } returns flowOf(week(testGame))
        coEvery { scoreUseCase(any()) }                  returns 0
    }

    // ── Factory: real SubmitPickUseCase wired to the provided fake repo ────────

    private fun viewModel(fakePickRepo: FakePickRepository) = PickViewModel(
        observeCurrentWeekUseCase = currentWeekUseCase,
        observeWeekUseCase     = observeWeekUseCase,
        observeWeekPicksUseCase    = ObserveWeekPicksUseCase(fakePickRepo),
        submitPickUseCase          = SubmitPickUseCase(fakePickRepo),   // ← REAL
        scoreWeekPicksUseCase      = scoreUseCase,
        userRepository             = userRepo,
        preferencesRepository      = prefsRepo,
        mockSessionRepository      = mockSessionRepo,
        logger                     = logger,
        savedStateHandle           = SavedStateHandle(mapOf("groupId" to "real-group-1"))
    )

    // ── Tests ─────────────────────────────────────────────────────────────────

    @Test
    fun `submitPick with future kickoff persists pick through the real use case`() = runTest(coroutineRule.dispatcher) {
        val fakeRepo = FakePickRepository()
        val vm = viewModel(fakeRepo)

        vm.submitPick(gameId = "game1", teamAbbr = "KC", kickoffTime = Long.MAX_VALUE, status = GameStatus.SCHEDULED)

        // Real use case did not throw → el pick llega por el listener
        val state = vm.uiState.value as PickUiState.Success
        assertEquals("KC", state.items.single().pickedTeam)
        // Real use case reached the real repository
        assertFalse("errorMessage debe estar vacío", vm.errorMessage.value != null)
        assertEquals("KC", fakeRepo.lastTeamAbbr)
    }

    @Test
    fun `submitPick with past kickoff triggers real IllegalStateException and reverts state`() = runTest(coroutineRule.dispatcher) {
        val fakeRepo = FakePickRepository()
        val vm = viewModel(fakeRepo)

        vm.submitPick(gameId = "game1", teamAbbr = "KC", kickoffTime = 0L, status = GameStatus.SCHEDULED) // epoch = pasado

        // Real use case threw → el pick no cambió
        val state = vm.uiState.value as PickUiState.Success
        assertNull("El pick debe seguir en null", state.items.single().pickedTeam)
        // Error message fue propagado desde la excepción del use case
        assertNotNull("errorMessage debe tener el mensaje del use case", vm.errorMessage.value)
        // El repositorio nunca fue alcanzado
        assertFalse("submitPick en el repo no debe haberse llamado", fakeRepo.submitCalled)
    }

    @Test
    fun `submitPick with FINAL status triggers real IllegalStateException even with future kickoff`() = runTest(coroutineRule.dispatcher) {
        // Reproduce el bug real: kickoffTime corrupto hacia el futuro en un juego FINAL.
        val fakeRepo = FakePickRepository()
        val vm = viewModel(fakeRepo)

        vm.submitPick(gameId = "game1", teamAbbr = "KC", kickoffTime = Long.MAX_VALUE, status = GameStatus.FINAL)

        val state = vm.uiState.value as PickUiState.Success
        assertNull("El pick debe seguir en null", state.items.single().pickedTeam)
        assertNotNull("errorMessage debe tener el mensaje del use case", vm.errorMessage.value)
        assertFalse("submitPick en el repo no debe haberse llamado", fakeRepo.submitCalled)
    }

    @Test
    fun `submitPick on a non-current week persists with that week's weekId through the real use case`() =
        runTest(coroutineRule.dispatcher) {
            val otherWeekGame = testGame.copy(id = "game3", weekId = "2025-week-03", weekNumber = 3)
            every { observeWeekUseCase(SeasonType.REGULAR, 3) } returns flowOf(week(otherWeekGame))

            val fakeRepo = FakePickRepository()
            val vm = viewModel(fakeRepo)
            vm.onWeekSelected(NflSeasonCalendar.indexOf(SeasonType.REGULAR, 3))

            vm.submitPick(gameId = "game3", teamAbbr = "KC", kickoffTime = Long.MAX_VALUE, status = GameStatus.SCHEDULED)

            assertEquals("2025-week-03", fakeRepo.lastWeekId)
        }
}
