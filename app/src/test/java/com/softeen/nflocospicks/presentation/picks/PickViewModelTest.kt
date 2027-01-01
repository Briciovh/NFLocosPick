package com.softeen.nflocospicks.presentation.picks

import androidx.lifecycle.SavedStateHandle
import com.softeen.nflocospicks.R
import com.softeen.nflocospicks.analytics.AppLogger
import com.softeen.nflocospicks.data.mock.MockDataProvider
import com.softeen.nflocospicks.domain.model.Game
import com.softeen.nflocospicks.domain.model.GameStatus
import com.softeen.nflocospicks.domain.model.MockSessionState
import com.softeen.nflocospicks.domain.model.NflSeasonCalendar
import com.softeen.nflocospicks.domain.model.Pick
import com.softeen.nflocospicks.domain.model.SeasonType
import com.softeen.nflocospicks.domain.model.ScheduleWeek
import com.softeen.nflocospicks.domain.model.User
import com.softeen.nflocospicks.domain.model.UserPreferences
import com.softeen.nflocospicks.domain.repository.MockSessionRepository
import com.softeen.nflocospicks.domain.repository.ScheduleUnavailableException
import com.softeen.nflocospicks.domain.repository.UserPreferencesRepository
import com.softeen.nflocospicks.domain.repository.UserRepository
import com.softeen.nflocospicks.domain.usecase.ObserveCurrentWeekUseCase
import com.softeen.nflocospicks.domain.usecase.ObserveWeekUseCase
import com.softeen.nflocospicks.domain.usecase.ObserveWeekPicksUseCase
import com.softeen.nflocospicks.domain.usecase.ScoreWeekPicksUseCase
import com.softeen.nflocospicks.domain.usecase.SubmitPickUseCase
import com.softeen.nflocospicks.util.MainCoroutineRule
import io.mockk.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PickViewModelTest {

    @get:Rule
    val coroutineRule = MainCoroutineRule()

    // ── Mocks ─────────────────────────────────────────────────────────────────

    private val currentWeekUseCase        = mockk<ObserveCurrentWeekUseCase>()
    private val observeWeekUseCase = mockk<ObserveWeekUseCase>()
    private val picksUseCase        = mockk<ObserveWeekPicksUseCase>()
    private val submitPickUseCase      = mockk<SubmitPickUseCase>()
    private val scoreUseCase           = mockk<ScoreWeekPicksUseCase>()
    private val userRepo               = mockk<UserRepository>()
    private val prefsRepo              = mockk<UserPreferencesRepository>()
    private val mockSessionRepo        = mockk<MockSessionRepository>()
    private val logger                 = mockk<AppLogger>(relaxed = true)
    private val picks                  = MutableStateFlow<Map<String, Pick>>(emptyMap())

    private val testUser = User(uid = "user1", displayName = "Test", email = "t@t.com", photoUrl = null)

    // Semana regular 12 — coincide con lo que currentWeekUseCase (la "semana
    // actual") devuelve por defecto, así que init la resuelve como el tab
    // seleccionado sin pasar por observeWeekUseCase.
    private val testGame = Game(
        id           = "game1",
        weekId       = "2025-week-12",
        homeTeam     = "Chiefs",
        awayTeam     = "Raiders",
        homeTeamAbbr = "KC",
        awayTeamAbbr = "LV",
        kickoffTime  = Long.MAX_VALUE,   // sin bloquear — partido en el futuro
        homeScore    = null,
        awayScore    = null,
        status       = GameStatus.SCHEDULED,
        weekNumber   = 12
    )

    // ── Setup ─────────────────────────────────────────────────────────────────

    private fun week(vararg games: Game) = games.first().let {
        ScheduleWeek(it.weekId, it.seasonType, it.weekNumber, games.toList())
    }

    @Before
    fun setUp() {
        every { userRepo.getCurrentUser() }       returns testUser
        every { prefsRepo.preferencesFlow }       returns flowOf(UserPreferences())
        every { mockSessionRepo.sessionFlow }     returns flowOf(MockSessionState())
        every { currentWeekUseCase(any()) }        returns flowOf(week(testGame))
        every { observeWeekUseCase(any(), any()) } returns flowOf(week(testGame))
        every { picksUseCase(any(), any(), any()) } returns picks
        coEvery { scoreUseCase(any()) }           returns 0
    }

    // ── Factory ───────────────────────────────────────────────────────────────

    private fun viewModel(groupId: String = "real-group-1") = PickViewModel(
        observeCurrentWeekUseCase = currentWeekUseCase,
        observeWeekUseCase     = observeWeekUseCase,
        observeWeekPicksUseCase        = picksUseCase,
        submitPickUseCase          = submitPickUseCase,
        scoreWeekPicksUseCase      = scoreUseCase,
        userRepository             = userRepo,
        preferencesRepository      = prefsRepo,
        mockSessionRepository      = mockSessionRepo,
        logger                     = logger,
        savedStateHandle           = SavedStateHandle(mapOf("groupId" to groupId))
    )

    // ── Tests ─────────────────────────────────────────────────────────────────

    @Test
    fun `after init, success state contains one GamePickItem per game`() = runTest(coroutineRule.dispatcher) {
        val vm = viewModel()

        val state = vm.uiState.value as PickUiState.Success
        assertEquals(1, state.items.size)
        assertEquals(testGame, state.items.single().game)
        assertNull(state.items.single().pickedTeam)
        assertEquals("2025-week-12", state.weekId)
        assertEquals(false, state.isPreseason)
    }

    @Test
    fun `after init, isCorrect is populated from the picks use case`() = runTest(coroutineRule.dispatcher) {
        val finalGame = testGame.copy(status = GameStatus.FINAL)
        every { currentWeekUseCase(any()) } returns flowOf(week(finalGame))
        picks.value = mapOf(
            finalGame.id to Pick(gameId = finalGame.id, pickedTeam = "KC", isCorrect = true, scoredAt = 123L)
        )

        every { observeWeekUseCase(any(), any()) } returns flowOf(week(finalGame))

        val vm = viewModel()

        val state = vm.uiState.value as PickUiState.Success
        assertEquals(true, state.items.single().isCorrect)
    }

    @Test
    fun `isCorrect stays null when the game has no scored pick yet`() = runTest(coroutineRule.dispatcher) {
        // setUp() ya deja picksUseCase devolviendo emptyMap()
        val vm = viewModel()

        val state = vm.uiState.value as PickUiState.Success
        assertNull(state.items.single().isCorrect)
    }

    @Test
    fun `preseason games mark isPreseason true in success state`() = runTest(coroutineRule.dispatcher) {
        val preseasonGame = testGame.copy(
            weekId     = "2025-pre-week-02",
            seasonType = SeasonType.PRESEASON,
            weekNumber = 2
        )
        every { observeWeekUseCase(SeasonType.PRESEASON, 2) } returns flowOf(week(preseasonGame))
        every { currentWeekUseCase(any()) } returns flowOf(week(preseasonGame))

        val vm = viewModel()

        val state = vm.uiState.value as PickUiState.Success
        assertEquals(true, state.isPreseason)
    }

    @Test
    fun `FINAL game with future kickoffTime is still locked`() = runTest(coroutineRule.dispatcher) {
        // Reproduce el bug: kickoffTime corrupto hacia el futuro (p.ej. hack de debug)
        // en un juego que ESPN ya reporta como FINAL no debe dejarlo desbloqueado.
        val finalGame = testGame.copy(status = GameStatus.FINAL, kickoffTime = Long.MAX_VALUE)
        every { currentWeekUseCase(any()) } returns flowOf(week(finalGame))

        every { observeWeekUseCase(any(), any()) } returns flowOf(week(finalGame))

        val vm = viewModel()

        val state = vm.uiState.value as PickUiState.Success
        assertTrue(state.items.single().isLocked)
    }

    @Test
    fun `submitPick on unlocked game shows the pick emitted by the listener`() = runTest(coroutineRule.dispatcher) {
        coEvery { submitPickUseCase(any(), any(), any(), any(), any(), any(), any()) } answers {
            picks.value = mapOf("game1" to Pick("game1", "KC", null, null))
        }

        val vm = viewModel()
        vm.submitPick(gameId = "game1", teamAbbr = "KC", kickoffTime = Long.MAX_VALUE, status = GameStatus.SCHEDULED)

        val state = vm.uiState.value as PickUiState.Success
        assertEquals("KC", state.items.single().pickedTeam)
        verify { logger.logEvent(match { it.name == "pick_submitted" && it.params["team_abbr"] == "KC" }) }
    }

    @Test
    fun `submitPick keeps the stored pick and sets errorMessage when use case throws`() = runTest(coroutineRule.dispatcher) {
        coEvery {
            submitPickUseCase(any(), any(), any(), any(), any(), any(), any())
        } throws IllegalStateException("El partido ya comenzó, no puedes cambiar tu pick")

        val vm = viewModel()
        vm.submitPick(gameId = "game1", teamAbbr = "KC", kickoffTime = Long.MAX_VALUE, status = GameStatus.SCHEDULED)

        // Sin escritura, el pick sigue en null
        val state = vm.uiState.value as PickUiState.Success
        assertNull(state.items.single().pickedTeam)
        // Mensaje de error visible
        assertEquals(
            "El partido ya comenzó, no puedes cambiar tu pick",
            vm.errorMessage.value
        )
    }

    @Test
    fun `onErrorShown clears the errorMessage`() = runTest(coroutineRule.dispatcher) {
        coEvery {
            submitPickUseCase(any(), any(), any(), any(), any(), any(), any())
        } throws RuntimeException("Error")

        val vm = viewModel()
        vm.submitPick("game1", "KC", Long.MAX_VALUE, GameStatus.SCHEDULED)  // sets errorMessage

        vm.onErrorShown()

        assertNull(vm.errorMessage.value)
    }

    @Test
    fun `triggerSync calls scoreWeekPicksUseCase without resubscribing`() = runTest(coroutineRule.dispatcher) {
        val vm = viewModel()
        vm.triggerSync()

        coVerify(exactly = 1) { scoreUseCase("real-group-1") }
        verify { logger.logEvent(match { it.name == "scoring_completed" && it.params["source"] == "pick_manual_sync" }) }
        // La semana "actual" solo se resuelve una vez (init) — triggerSync recarga
        // la semana seleccionada vía observeWeekUseCase, no currentWeekUseCase de nuevo.
        verify(exactly = 1) { currentWeekUseCase("real-group-1") }
        verify(exactly = 1) { observeWeekUseCase(SeasonType.REGULAR, 12) }
    }

    // ── Week tabs ────────────────────────────────────────────────────────────

    @Test
    fun `init selects the tab matching the week the server reports as current`() = runTest(coroutineRule.dispatcher) {
        val vm = viewModel()

        val expectedIndex = NflSeasonCalendar.indexOf(SeasonType.REGULAR, 12)
        assertEquals(expectedIndex, vm.selectedWeekIndex.value)
        assertEquals(expectedIndex, vm.currentWeekIndex.value)
    }

    @Test
    fun `init shows an error and never falls back to week 1 when the current week fails`() = runTest(coroutineRule.dispatcher) {
        every { currentWeekUseCase(any()) } returns flow { throw ScheduleUnavailableException() }

        val vm = viewModel()

        assertEquals(R.string.picks_load_error, (vm.uiState.value as PickUiState.Error).messageRes)
        assertNull(vm.currentWeekIndex.value)
        verify(exactly = 0) { observeWeekUseCase(any(), any()) }
    }

    @Test
    fun `loadData retries the current week after it failed`() = runTest(coroutineRule.dispatcher) {
        every { currentWeekUseCase(any()) } returns flow { throw ScheduleUnavailableException() } andThen
            flowOf(week(testGame))
        val vm = viewModel()

        vm.loadData()

        assertTrue(vm.uiState.value is PickUiState.Success)
        assertEquals(NflSeasonCalendar.indexOf(SeasonType.REGULAR, 12), vm.selectedWeekIndex.value)
    }

    @Test
    fun `a live update of the current week does not move the tab the user chose`() = runTest(coroutineRule.dispatcher) {
        val current = MutableStateFlow(week(testGame))
        every { currentWeekUseCase(any()) } returns current
        every { observeWeekUseCase(SeasonType.REGULAR, 3) } returns
            flowOf(week(testGame.copy(id = "game3", weekId = "2025-week-03", weekNumber = 3)))
        val vm = viewModel()
        vm.onWeekSelected(NflSeasonCalendar.indexOf(SeasonType.REGULAR, 3))

        current.value = week(testGame.copy(weekId = "2025-week-13", weekNumber = 13))

        assertEquals(NflSeasonCalendar.indexOf(SeasonType.REGULAR, 3), vm.selectedWeekIndex.value)
        assertEquals(NflSeasonCalendar.indexOf(SeasonType.REGULAR, 13), vm.currentWeekIndex.value)
    }

    @Test
    fun `score updates arrive without refreshing`() = runTest(coroutineRule.dispatcher) {
        val live = MutableStateFlow(week(testGame))
        every { observeWeekUseCase(SeasonType.REGULAR, 12) } returns live
        val vm = viewModel()

        live.value = week(testGame.copy(status = GameStatus.IN_PROGRESS, homeScore = 7, awayScore = 3))

        val item = (vm.uiState.value as PickUiState.Success).items.single()
        assertEquals(7, item.game.homeScore)
        assertTrue(item.isLocked)
    }

    @Test
    fun `updateLocks locks a game once its kickoff passes`() = runTest(coroutineRule.dispatcher) {
        val vm = viewModel()

        vm.updateLocks(now = Long.MAX_VALUE)

        assertTrue((vm.uiState.value as PickUiState.Success).items.single().isLocked)
    }

    @Test
    fun `onWeekSelected maps the HOF tab to ESPN preseason week 1 and logs it`() = runTest(coroutineRule.dispatcher) {
        every { observeWeekUseCase(SeasonType.PRESEASON, 1) } returns flowOf(week(testGame.copy(weekId = "2025-pre-week-01", seasonType = SeasonType.PRESEASON, weekNumber = 1)))

        val vm = viewModel()
        vm.onWeekSelected(0)

        verify(exactly = 1) { observeWeekUseCase(SeasonType.PRESEASON, 1) }
        verify { logger.logEvent(match { it.name == "week_tab_selected" && it.params["week_number"] == 1 }) }
    }

    @Test
    fun `onWeekSelected maps the Super Bowl tab to ESPN postseason week 5`() = runTest(coroutineRule.dispatcher) {
        every { observeWeekUseCase(SeasonType.POSTSEASON, 5) } returns flowOf(week(testGame.copy(weekId = "2026-week-05", seasonType = SeasonType.POSTSEASON, weekNumber = 5)))

        val vm = viewModel()
        vm.onWeekSelected(NflSeasonCalendar.indexOf(SeasonType.POSTSEASON, 5))

        verify(exactly = 1) { observeWeekUseCase(SeasonType.POSTSEASON, 5) }
    }

    @Test
    fun `submitPick uses the weekId of the selected week, not the current week`() = runTest(coroutineRule.dispatcher) {
        val otherWeekGame = testGame.copy(id = "game3", weekId = "2025-week-03", weekNumber = 3)
        every { observeWeekUseCase(SeasonType.REGULAR, 3) } returns flowOf(week(otherWeekGame))
        coEvery { submitPickUseCase(any(), any(), any(), any(), any(), any(), any()) } just Runs

        val vm = viewModel()
        vm.onWeekSelected(NflSeasonCalendar.indexOf(SeasonType.REGULAR, 3))
        vm.submitPick(gameId = "game3", teamAbbr = "KC", kickoffTime = Long.MAX_VALUE, status = GameStatus.SCHEDULED)

        coVerify(exactly = 1) {
            submitPickUseCase(
                groupId     = "real-group-1",
                weekId      = "2025-week-03",
                userId      = "user1",
                gameId      = "game3",
                teamAbbr    = "KC",
                kickoffTime = Long.MAX_VALUE,
                status      = GameStatus.SCHEDULED
            )
        }
    }

    @Test
    fun `returning to a visited week shows that week again`() = runTest(coroutineRule.dispatcher) {
        val otherWeekGame = testGame.copy(id = "game3", weekId = "2025-week-03", weekNumber = 3)
        every { observeWeekUseCase(SeasonType.REGULAR, 3) } returns flowOf(week(otherWeekGame))
        val otherIndex = NflSeasonCalendar.indexOf(SeasonType.REGULAR, 3)

        val vm = viewModel()
        val homeIndex = vm.selectedWeekIndex.value

        vm.onWeekSelected(otherIndex)
        vm.onWeekSelected(homeIndex)   // vuelve a la semana inicial
        vm.onWeekSelected(otherIndex)

        val state = vm.uiState.value as PickUiState.Success
        assertEquals("2025-week-03", state.weekId)
    }

    @Test
    fun `a stored pick is shown again after switching tabs away and back`() = runTest(coroutineRule.dispatcher) {
        val otherWeekGame = testGame.copy(id = "game3", weekId = "2025-week-03", weekNumber = 3)
        every { observeWeekUseCase(SeasonType.REGULAR, 3) } returns flowOf(week(otherWeekGame))
        coEvery { submitPickUseCase(any(), any(), any(), any(), any(), any(), any()) } answers {
            picks.value = mapOf("game3" to Pick("game3", "KC", null, null))
        }
        val otherIndex = NflSeasonCalendar.indexOf(SeasonType.REGULAR, 3)

        val vm = viewModel()
        val homeIndex = vm.selectedWeekIndex.value

        vm.onWeekSelected(otherIndex)
        vm.submitPick(gameId = "game3", teamAbbr = "KC", kickoffTime = Long.MAX_VALUE, status = GameStatus.SCHEDULED)
        vm.onWeekSelected(homeIndex)
        vm.onWeekSelected(otherIndex)

        val state = vm.uiState.value as PickUiState.Success
        assertEquals("KC", state.items.single().pickedTeam)
    }

    @Test
    fun `loadData after an error retries the selected week, not the current one`() = runTest(coroutineRule.dispatcher) {
        val otherIndex = NflSeasonCalendar.indexOf(SeasonType.REGULAR, 3)
        every { observeWeekUseCase(SeasonType.REGULAR, 3) } returns
            flow { throw RuntimeException("network down") } andThen
            flowOf(week(testGame.copy(id = "game3", weekId = "2025-week-03", weekNumber = 3)))

        val vm = viewModel()
        vm.onWeekSelected(otherIndex)   // falla -> Error
        assertTrue(vm.uiState.value is PickUiState.Error)

        vm.loadData()   // Retry

        assertTrue(vm.uiState.value is PickUiState.Success)
        verify(exactly = 2) { observeWeekUseCase(SeasonType.REGULAR, 3) }
    }

    @Test
    fun `week tabs are hidden and no week fetch happens for the mock group`() = runTest(coroutineRule.dispatcher) {
        val vm = viewModel(groupId = MockDataProvider.MOCK_GROUP_ID)

        assertFalse(vm.weekTabsVisible)
        vm.onWeekSelected(5)

        verify(exactly = 0) { observeWeekUseCase(any(), any()) }
    }

    @Test
    fun `refresh reloads the selected week, logs it, and ends with isRefreshing false`() = runTest(coroutineRule.dispatcher) {
        val vm = viewModel()
        val initialItems = (vm.uiState.value as PickUiState.Success).items

        vm.refresh()

        val state = vm.uiState.value as PickUiState.Success
        assertFalse(state.isRefreshing)
        assertEquals(initialItems, state.items)
        // una suscripción al entrar y otra al refrescar
        verify(exactly = 2) { observeWeekUseCase(SeasonType.REGULAR, 12) }
        verify { logger.logEvent(match { it.name == "pick_refresh" && it.params["trigger"] == "manual" }) }
    }

    @Test
    fun `a listener failure over loaded data keeps it and logs pick_auto_refresh_failed`() = runTest(coroutineRule.dispatcher) {
        val scores = MutableStateFlow(0)
        every { observeWeekUseCase(SeasonType.REGULAR, 12) } returns scores.map {
            if (it > 0) throw RuntimeException("listener down")
            week(testGame)
        }
        val vm = viewModel()

        scores.value = 1

        assertTrue(vm.uiState.value is PickUiState.Success)
        verify { logger.logEvent(match { it.name == "pick_auto_refresh_failed" && it.params["group_id"] == "real-group-1" }) }
        verify(exactly = 0) { logger.logEvent(match { it.name == "pick_refresh" }) }
    }

    @Test
    fun `a newer current week replaces a stale cached one until the user chooses a tab`() = runTest(coroutineRule.dispatcher) {
        val current = MutableStateFlow(week(testGame))
        every { currentWeekUseCase(any()) } returns current
        val vm = viewModel()

        current.value = week(testGame.copy(weekId = "2025-week-13", weekNumber = 13))

        assertEquals(NflSeasonCalendar.indexOf(SeasonType.REGULAR, 13), vm.selectedWeekIndex.value)
    }
}
