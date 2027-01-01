package com.softeen.nflocospicks.presentation.picks

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.softeen.nflocospicks.R
import com.softeen.nflocospicks.analytics.AppEvent
import com.softeen.nflocospicks.analytics.AppLogger
import com.softeen.nflocospicks.data.mock.MockDataProvider
import com.softeen.nflocospicks.domain.model.Game
import com.softeen.nflocospicks.domain.model.GameStatus
import com.softeen.nflocospicks.domain.model.NflSeasonCalendar
import com.softeen.nflocospicks.domain.model.Pick
import com.softeen.nflocospicks.domain.model.ScheduleWeek
import com.softeen.nflocospicks.domain.model.SeasonType
import com.softeen.nflocospicks.domain.repository.MockSessionRepository
import com.softeen.nflocospicks.domain.repository.UserPreferencesRepository
import com.softeen.nflocospicks.domain.repository.UserRepository
import com.softeen.nflocospicks.domain.usecase.ObserveCurrentWeekUseCase
import com.softeen.nflocospicks.domain.usecase.ObserveWeekUseCase
import com.softeen.nflocospicks.domain.usecase.ObserveWeekPicksUseCase
import com.softeen.nflocospicks.domain.usecase.ScoreWeekPicksUseCase
import com.softeen.nflocospicks.domain.usecase.SubmitPickUseCase
import com.softeen.nflocospicks.presentation.common.nflTeamNameByAbbr
import com.softeen.nflocospicks.presentation.theme.IconScaleOption
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

private const val LOCK_TICK_MS = 60 * 1000L

@HiltViewModel
class PickViewModel @Inject constructor(
    private val observeCurrentWeekUseCase: ObserveCurrentWeekUseCase,
    private val observeWeekUseCase:     ObserveWeekUseCase,
    private val observeWeekPicksUseCase:        ObserveWeekPicksUseCase,
    private val submitPickUseCase:          SubmitPickUseCase,
    private val scoreWeekPicksUseCase:      ScoreWeekPicksUseCase,
    private val userRepository:             UserRepository,
    private val preferencesRepository:      UserPreferencesRepository,
    private val mockSessionRepository:      MockSessionRepository,
    private val logger:                     AppLogger,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    val groupId: String = checkNotNull(savedStateHandle["groupId"])

    val weekTabsVisible: Boolean = groupId != MockDataProvider.MOCK_GROUP_ID

    private val _uiState = MutableStateFlow<PickUiState>(PickUiState.Loading)
    val uiState: StateFlow<PickUiState> = _uiState.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _selectedWeekIndex = MutableStateFlow(NflSeasonCalendar.DEFAULT_INDEX)
    val selectedWeekIndex: StateFlow<Int> = _selectedWeekIndex.asStateFlow()

    // Semana que el servidor reporta como "la actual" — null hasta resolverla. Se usa
    // para saber si el botón de sync (que solo puntúa la semana actual en el
    // Cloud Function) tiene sentido en el tab que se está viendo.
    private val _currentWeekIndex = MutableStateFlow<Int?>(null)
    val currentWeekIndex: StateFlow<Int?> = _currentWeekIndex.asStateFlow()

    val iconScale: StateFlow<IconScaleOption> = preferencesRepository.preferencesFlow
        .map { IconScaleOption.fromKey(it.iconScalePreference) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), IconScaleOption.GRANDE)

    // Semana vigente (para marcar su tab y mantener el resumen del historial) y
    // semana visible, cada una con sus listeners.
    private var currentWeekJob: Job? = null
    private var weekJob: Job? = null
    private var userChoseWeek = false

    init {
        if (groupId == MockDataProvider.MOCK_GROUP_ID) observeMockPicks()
        else {
            observeCurrentWeek()
            startLockTicker()
        }
    }

    // ── Ruta real ─────────────────────────────────────────────────────────────

    // Si no se puede resolver la semana vigente se muestra un error: nunca se
    // cae en silencio a otra semana.
    private fun observeCurrentWeek() {
        currentWeekJob?.cancel()
        currentWeekJob = viewModelScope.launch {
            observeCurrentWeekUseCase(groupId)
                .catch { e ->
                    Timber.w(e, "No se pudo resolver la semana actual")
                    if (weekJob == null) showLoadError()
                }
                .collect { week ->
                    val index = NflSeasonCalendar.indexOf(week.seasonType, week.weekNumber)
                    if (index < 0) {
                        if (weekJob == null) showLoadError()
                        return@collect
                    }
                    _currentWeekIndex.value = index
                    // La primera respuesta puede venir de una caché de la semana pasada:
                    // mientras el usuario no elija tab, se sigue a la vigente.
                    if (!userChoseWeek && (weekJob == null || index != _selectedWeekIndex.value)) showWeek(index)
                }
        }
    }

    private fun showLoadError() {
        _uiState.value = PickUiState.Error(messageRes = R.string.picks_load_error)
    }

    // Retry (botón en el estado de error).
    fun loadData() {
        if (groupId == MockDataProvider.MOCK_GROUP_ID) return
        if (_currentWeekIndex.value != null) {
            showWeek(_selectedWeekIndex.value)
            return
        }
        weekJob?.cancel()
        weekJob = null
        _uiState.value = PickUiState.Loading
        if (userChoseWeek) showWeek(_selectedWeekIndex.value)
        observeCurrentWeek()
    }

    fun onWeekSelected(index: Int) {
        if (groupId == MockDataProvider.MOCK_GROUP_ID) return
        if (index == _selectedWeekIndex.value && weekJob != null) return
        userChoseWeek = true
        val week = NflSeasonCalendar.WEEKS[index]
        logger.logEvent(AppEvent.WeekTabSelected(groupId, week.seasonType.name, week.weekNumber))
        showWeek(index)
    }

    // Pull-to-refresh: vuelve a suscribirse sin ocultar lo que ya se muestra.
    fun refresh() {
        if (groupId == MockDataProvider.MOCK_GROUP_ID) return
        val current = _uiState.value as? PickUiState.Success ?: return
        logger.logEvent(AppEvent.PickRefresh(groupId))
        _uiState.value = current.copy(isRefreshing = true)
        showWeek(_selectedWeekIndex.value, isRefresh = true)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun showWeek(index: Int, isRefresh: Boolean = false) {
        val userId = userRepository.getCurrentUser()?.uid ?: return
        val week = NflSeasonCalendar.WEEKS[index]
        weekJob?.cancel()
        _selectedWeekIndex.value = index
        if (!isRefresh) _uiState.value = PickUiState.Loading

        // Un fallo antes de la primera respuesta de un pull-to-refresh no cuenta como automático.
        var awaitingManualRefresh = isRefresh
        weekJob = viewModelScope.launch {
            val schedule = observeWeekUseCase(week.seasonType, week.weekNumber)
            // Los listeners de picks dependen solo del weekId, no de cada marcador.
            val picks = schedule
                .map { it.weekId }
                .distinctUntilChanged()
                .flatMapLatest { weekId ->
                    if (weekId.isEmpty()) flowOf(emptyMap())
                    else observeWeekPicksUseCase(groupId, weekId, userId)
                }
            combine(schedule, picks, ::buildSuccess)
                .catch { e ->
                    Timber.w(e, "No se pudieron cargar los partidos")
                    val current = _uiState.value as? PickUiState.Success
                    if (current == null) showLoadError()
                    else {
                        _uiState.value = current.copy(isRefreshing = false)
                        if (!awaitingManualRefresh) logger.logEvent(AppEvent.PickAutoRefreshFailed(groupId))
                    }
                }
                .collect { state ->
                    awaitingManualRefresh = false
                    _uiState.value = state
                }
        }
    }

    private fun buildSuccess(week: ScheduleWeek, picks: Map<String, Pick>): PickUiState.Success {
        val now = System.currentTimeMillis()
        val items = week.games.sortedBy { it.kickoffTime }.map { game ->
            GamePickItem(
                game       = game,
                pickedTeam = picks[game.id]?.pickedTeam,
                isCorrect  = picks[game.id]?.isCorrect,
                isLocked   = isLocked(game, now)
            )
        }
        return PickUiState.Success(items, week.weekId, week.seasonType == SeasonType.PRESEASON)
    }

    private fun isLocked(game: Game, now: Long): Boolean =
        now >= game.kickoffTime || game.status != GameStatus.SCHEDULED

    // El kickoff bloquea el partido aunque Firestore no haya cambiado.
    internal fun updateLocks(now: Long = System.currentTimeMillis()) {
        _uiState.update { state ->
            if (state !is PickUiState.Success) state
            else state.copy(items = state.items.map { it.copy(isLocked = isLocked(it.game, now)) })
        }
    }

    // Dispatchers.Default a propósito, no el Main.immediate por defecto de
    // viewModelScope: los tests de ViewModel reemplazan Dispatchers.Main por
    // un TestDispatcher compartido, y un while(true)+delay ahí nunca deja
    // vacía la cola del scheduler de prueba (runTest se queda esperando para
    // siempre). En Default corre con tiempo real, fuera del scheduler virtual.
    private fun startLockTicker() {
        viewModelScope.launch(Dispatchers.Default) {
            while (true) {
                delay(LOCK_TICK_MS)
                updateLocks()
            }
        }
    }

    // ── Ruta mock ─────────────────────────────────────────────────────────────

    // Reactiva: se actualiza cuando el usuario hace un pick o cuando simulateGamesStarted cambia.
    private fun observeMockPicks() {
        combine(
            preferencesRepository.preferencesFlow,
            mockSessionRepository.sessionFlow
        ) { prefs, session ->
            val games = if (prefs.simulateGamesStarted)
                MockDataProvider.applyScores(MockDataProvider.MOCK_GAMES, session.simulatedScores)
            else
                MockDataProvider.MOCK_GAMES

            val items = games.map { game ->
                val picked = session.realUserPicks[game.id]
                val isCorrect = if (game.status == GameStatus.FINAL && picked != null) {
                    if (game.homeScore != null && game.awayScore != null) {
                        val homeWins = game.homeScore > game.awayScore
                        val awayWins = game.awayScore > game.homeScore
                        if (picked == game.homeTeamAbbr) homeWins
                        else if (picked == game.awayTeamAbbr) awayWins
                        else false
                    } else null
                } else null

                GamePickItem(
                    game       = game,
                    pickedTeam = picked,
                    isCorrect  = isCorrect,
                    isLocked   = prefs.simulateGamesStarted  // bloqueado si se está simulando
                )
            }
            Pair(items, MockDataProvider.MOCK_WEEK_ID)
        }
            .onEach { (items, weekId) ->
                _uiState.value = PickUiState.Success(items, weekId)
            }
            .catch { e ->
                Timber.w(e, "Error al cargar partidos de prueba")
                showLoadError()
            }
            .launchIn(viewModelScope)
    }

    // ── Submit pick (bifurcado) ───────────────────────────────────────────────

    /**
     * Envía el pick para [gameId] con [teamAbbr].
     * - Ruta mock: escribe en MockSessionRepository (flow reactivo actualiza la UI).
     * - Ruta real: escritura en Firestore; el listener de picks actualiza la UI.
     */
    fun submitPick(gameId: String, teamAbbr: String, kickoffTime: Long, status: GameStatus) {
        val userId = userRepository.getCurrentUser()?.uid ?: return

        if (groupId == MockDataProvider.MOCK_GROUP_ID) {
            viewModelScope.launch {
                mockSessionRepository.saveRealUserPick(gameId, teamAbbr)
                // observeMockPicks() recibe la emisión del sessionFlow y actualiza la UI.
            }
            return
        }

        // Sin actualización optimista: el listener de Firestore emite la escritura
        // local de inmediato y la revierte si el servidor la rechaza.
        val week = NflSeasonCalendar.WEEKS[_selectedWeekIndex.value]
        val weekId = (_uiState.value as? PickUiState.Success)?.weekId ?: return

        viewModelScope.launch {
            try {
                submitPickUseCase(
                    groupId     = groupId,
                    weekId      = weekId,
                    userId      = userId,
                    gameId      = gameId,
                    teamAbbr    = teamAbbr,
                    kickoffTime = kickoffTime,
                    status      = status
                )
                logger.logEvent(AppEvent.PickSubmitted(
                    groupId,
                    weekId,
                    gameId,
                    teamAbbr,
                    teamName = nflTeamNameByAbbr[teamAbbr],
                    seasonType = week.seasonType.name,
                    weekNumber = week.weekNumber
                ))
            } catch (e: Exception) {
                _errorMessage.value = e.message ?: "No se pudo guardar tu pick"
            }
        }
    }

    fun onErrorShown() {
        _errorMessage.value = null
    }

    fun triggerSync() {
        if (groupId == MockDataProvider.MOCK_GROUP_ID) return
        viewModelScope.launch {
            try {
                val count = scoreWeekPicksUseCase(groupId)
                logger.logEvent(AppEvent.ScoringCompleted(groupId, count, source = "pick_manual_sync"))
            } catch (e: Exception) {
                _errorMessage.value = e.message ?: "Error al sincronizar"
            }
        }
    }
}
