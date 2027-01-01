package com.softeen.nflocospicks.data.remote.firebase

import com.google.common.truth.Truth.assertThat
import com.softeen.nflocospicks.domain.model.GameStatus
import com.softeen.nflocospicks.domain.model.SeasonType
import org.junit.Test

class ScheduleMappersTest {

    private val game: Map<String, Any?> = mapOf(
        "id" to "g1", "weekId" to "2027-post-week-01", "homeTeam" to "Chiefs", "awayTeam" to "Raiders",
        "homeTeamAbbr" to "KC", "awayTeamAbbr" to "LV", "kickoffTime" to 10L, "homeScore" to 21L,
        "awayScore" to null, "status" to "FINAL", "seasonType" to "POSTSEASON", "weekNumber" to 1L
    )

    @Test
    fun `doc id matches the one written by syncScoreboard`() {
        assertThat(scheduleWeekDocId(2026, SeasonType.POSTSEASON, 1)).isEqualTo("2026-postseason-01")
        assertThat(scheduleWeekDocId(2026, SeasonType.REGULAR, 17)).isEqualTo("2026-regular-17")
    }

    @Test
    fun `week keeps the server weekId and drops malformed games`() {
        val week = mapOf(
            "weekId" to "2027-post-week-01", "seasonType" to "POSTSEASON", "weekNumber" to 1L,
            "games" to listOf(mapOf("id" to "broken"), game)
        ).toScheduleWeek()!!

        assertThat(week.weekId).isEqualTo("2027-post-week-01")
        val parsed = week.games.single()
        assertThat(parsed.status).isEqualTo(GameStatus.FINAL)
        assertThat(parsed.homeScore).isEqualTo(21)
        assertThat(parsed.awayScore).isNull()
    }

    @Test
    fun `a week without games has an empty weekId`() {
        val week = mapOf("weekId" to null, "seasonType" to "REGULAR", "weekNumber" to 3L).toScheduleWeek()!!

        assertThat(week.weekId).isEmpty()
        assertThat(week.games).isEmpty()
    }

    @Test
    fun `meta without season is treated as missing`() {
        assertThat(mapOf("lastError" to "403").toScheduleMeta()).isNull()
        assertThat(mapOf("season" to 2026L, "weekDocId" to null).toScheduleMeta())
            .isEqualTo(ScheduleMeta(2026, null))
    }
}
