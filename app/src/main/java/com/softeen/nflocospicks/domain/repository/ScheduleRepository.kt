package com.softeen.nflocospicks.domain.repository

import com.softeen.nflocospicks.domain.model.ScheduleWeek
import com.softeen.nflocospicks.domain.model.SeasonType
import kotlinx.coroutines.flow.Flow

/** No hay calendario disponible (sin conexión y sin caché, o el servidor no lo ha publicado). */
class ScheduleUnavailableException : Exception("Calendario NFL no disponible")

interface ScheduleRepository {
    /**
     * Semana NFL vigente, en vivo. Además guarda su resumen en
     * groups/{groupId}/weeks/{weekId}.games[] para el historial.
     */
    fun observeCurrentWeek(groupId: String): Flow<ScheduleWeek>

    /**
     * Una semana cualquiera de la temporada actual, en vivo. No escribe nada:
     * guardar semanas solo visitadas llenaría el historial de semanas sin picks.
     */
    fun observeWeek(seasonType: SeasonType, weekNumber: Int): Flow<ScheduleWeek>
}
