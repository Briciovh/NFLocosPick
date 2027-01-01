package com.softeen.nflocospicks.data.remote.firebase

import com.google.common.truth.Truth.assertThat
import com.softeen.nflocospicks.domain.model.Game
import com.softeen.nflocospicks.domain.model.GameStatus
import org.junit.Test

class HistoryWeeksTest {

    private fun game(id: String, weekId: String, score: Int? = null) = Game(
        id = id, weekId = weekId, homeTeam = "H", awayTeam = "A", homeTeamAbbr = "H",
        awayTeamAbbr = "A", kickoffTime = 0L, homeScore = score, awayScore = score,
        status = GameStatus.SCHEDULED
    )

    @Test
    fun `nflWeeks games win over the group summary`() {
        val live = listOf(game("1", "2026-week-01", score = 7))

        val weeks = planHistoryWeeks(
            nfl = mapOf("2026-week-01" to live),
            cached = mapOf("2026-week-01" to listOf(game("1", "2026-week-01"))),
            scoredWeekIds = emptySet()
        )

        assertThat(weeks.single().games).isEqualTo(live)
    }

    @Test
    fun `falls back to the group summary for seasons nflWeeks does not have`() {
        val cached = listOf(game("old", "2025-week-03"))

        val weeks = planHistoryWeeks(emptyMap(), mapOf("2025-week-03" to cached), emptySet())

        assertThat(weeks.single().games).isEqualTo(cached)
    }

    @Test
    fun `postseason summaries saved by old apps are not duplicated`() {
        val games = listOf(game("p1", "2027-post-week-01"))

        val weeks = planHistoryWeeks(
            nfl = mapOf("2027-post-week-01" to games),
            cached = mapOf(
                "2027-week-01" to listOf(game("p1", "2027-week-01")),
                "2027-post-week-01" to games
            ),
            scoredWeekIds = setOf("2027-post-week-01")
        )

        assertThat(weeks.single().weekId).isEqualTo("2027-post-week-01")
        assertThat(weeks.single().pickIds).containsExactly("2027-week-01", "2027-post-week-01").inOrder()
    }

    @Test
    fun `legacy picks are still read after September overwrites the old summary`() {
        val weeks = planHistoryWeeks(
            nfl = mapOf(
                "2027-post-week-01" to listOf(game("p1", "2027-post-week-01")),
                "2027-week-01" to listOf(game("s1", "2027-week-01"))
            ),
            cached = mapOf("2027-week-01" to listOf(game("s1", "2027-week-01"))),
            scoredWeekIds = setOf("2027-post-week-01")
        ).associateBy { it.weekId }

        assertThat(weeks.keys).containsExactly("2027-week-01", "2027-post-week-01")
        val postseason = weeks.getValue("2027-post-week-01")
        assertThat(postseason.pickIds).contains("2027-week-01")
        // Los puntos de septiembre no se le atribuyen a enero.
        assertThat(postseason.points(mapOf("2027-week-01" to 12))).isEqualTo(0)
    }

    @Test
    fun `weeks without games are omitted`() {
        val weeks = planHistoryWeeks(emptyMap(), mapOf("2026-week-02" to emptyList()), setOf("2026-week-09"))

        assertThat(weeks).isEmpty()
    }
}
