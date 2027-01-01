package com.softeen.nflocospicks.data.repository

import com.softeen.nflocospicks.BuildConfig
import com.softeen.nflocospicks.data.remote.firebase.FirebaseScheduleDataSource
import com.softeen.nflocospicks.data.remote.firebase.ScheduleMeta
import com.softeen.nflocospicks.data.remote.firebase.Snapshot
import com.softeen.nflocospicks.data.remote.firebase.scheduleWeekDocId
import com.softeen.nflocospicks.domain.model.Game
import com.softeen.nflocospicks.domain.model.GameStatus
import com.softeen.nflocospicks.domain.model.NflSeasonCalendar
import com.softeen.nflocospicks.domain.model.ScheduleWeek
import com.softeen.nflocospicks.domain.model.SeasonType
import com.softeen.nflocospicks.domain.repository.ScheduleRepository
import com.softeen.nflocospicks.domain.repository.ScheduleUnavailableException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

/** Espera máxima por la primera respuesta antes de avisar al usuario. */
internal const val FIRST_RESPONSE_TIMEOUT_MS = 15_000L

/**
 * SOLO para builds debug: desplaza el kickoffTime de la semana vigente 24 h al
 * futuro para poder probar picks. Solo en juegos SCHEDULED, nunca en release.
 */
private const val DEBUG_KICKOFF_OFFSET_MS = 24 * 60 * 60 * 1000L

@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleRepositoryImpl @Inject constructor(
    private val dataSource: FirebaseScheduleDataSource
) : ScheduleRepository {

    // (groupId, weekId) -> partidos ya guardados, para no reescribir sin cambios.
    private val cached = ConcurrentHashMap<Pair<String, String>, List<Game>>()

    override fun observeCurrentWeek(groupId: String): Flow<ScheduleWeek> =
        observeMeta()
            .flatMapLatest { meta ->
                val docId = meta.weekDocId
                if (docId != null) {
                    observeAndCache(groupId, docId)
                } else {
                    dataSource.observeSeason(meta.season).map { upcomingOrLast(it) }
                }
            }
            .distinctUntilChanged()
            .map { it.withDebugKickoffOffset() }
            .requireFirstResponse()

    override fun observeWeek(seasonType: SeasonType, weekNumber: Int): Flow<ScheduleWeek> =
        observeMeta()
            .flatMapLatest { meta ->
                val docId = scheduleWeekDocId(meta.season, seasonType, weekNumber)
                dataSource.observeWeek(docId)
                    .map { it.value ?: ScheduleWeek("", seasonType, weekNumber, emptyList()) }
                    .distinctUntilChanged()
                    .map { if (docId == meta.weekDocId) it.withDebugKickoffOffset() else it }
            }
            .requireFirstResponse()

    // nflMeta cambia en cada sincronización; solo interesan season y weekDocId.
    private fun observeMeta(): Flow<ScheduleMeta> =
        dataSource.observeMeta()
            .map { it.value ?: throw ScheduleUnavailableException() }
            .distinctUntilChanged()

    private fun observeAndCache(groupId: String, docId: String): Flow<ScheduleWeek> =
        dataSource.observeWeek(docId).map { snapshot ->
            val week = snapshot.value ?: throw ScheduleUnavailableException()
            if (!snapshot.fromCache) cacheIfChanged(groupId, week)
            week
        }

    private fun cacheIfChanged(groupId: String, week: ScheduleWeek) {
        if (week.weekId.isEmpty() || week.games.isEmpty()) return
        // Solo los campos que se guardan: un cambio de marcador no reescribe.
        val summary = week.games.map { it.copy(homeScore = null, awayScore = null) }
        if (cached.put(groupId to week.weekId, summary) == summary) return
        dataSource.cacheGames(groupId, week.weekId, week.games)
    }

    // Entre semanas o fuera de temporada: la próxima con partidos o, si no hay, la última.
    private fun upcomingOrLast(snapshot: Snapshot<List<ScheduleWeek>>): ScheduleWeek {
        val weeks = snapshot.value
            .filter { it.games.isNotEmpty() && NflSeasonCalendar.indexOf(it.seasonType, it.weekNumber) >= 0 }
            .sortedBy { NflSeasonCalendar.indexOf(it.seasonType, it.weekNumber) }
        val now = System.currentTimeMillis()
        return weeks.firstOrNull { week -> week.games.any { it.kickoffTime > now } }
            ?: weeks.lastOrNull()
            ?: throw ScheduleUnavailableException()
    }

    private fun ScheduleWeek.withDebugKickoffOffset(): ScheduleWeek =
        if (!BuildConfig.DEBUG) this
        else copy(games = games.map { game ->
            if (game.status != GameStatus.SCHEDULED) game
            else game.copy(kickoffTime = System.currentTimeMillis() + DEBUG_KICKOFF_OFFSET_MS)
        })

    // El límite aplica solo a la primera emisión; después el listener puede callar horas.
    private fun <T> Flow<T>.requireFirstResponse(): Flow<T> = channelFlow {
        val timeout = launch {
            delay(FIRST_RESPONSE_TIMEOUT_MS)
            throw ScheduleUnavailableException()
        }
        collect {
            timeout.cancel()
            send(it)
        }
    }
}
