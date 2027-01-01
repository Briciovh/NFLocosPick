package com.softeen.nflocospicks.data.repository

import com.google.common.truth.Truth.assertThat
import com.softeen.nflocospicks.data.remote.firebase.FirebasePickDataSource
import com.softeen.nflocospicks.domain.model.Pick
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Test

class PickRepositoryIntegrationTest {

    private val dataSource = mockk<FirebasePickDataSource>()
    private val repository = PickRepositoryImpl(dataSource)

    @Test
    fun `observeWeekPicks returns data from dataSource`() = runBlocking {
        val picks = mapOf("g1" to Pick("g1", "KC", null, null))
        every { dataSource.observePicksForWeek("group1", "2025-week-01", "user1") } returns flowOf(picks)

        val result = repository.observeWeekPicks("group1", "2025-week-01", "user1").first()

        assertThat(result).isEqualTo(picks)
    }

    @Test
    fun `postseason picks merge the legacy weekId and the new one wins`() = runBlocking {
        every { dataSource.observePicksForWeek("group1", "2027-post-week-01", "user1") } returns
            flowOf(mapOf("g1" to Pick("g1", "KC", null, null)))
        every { dataSource.observePicksForWeek("group1", "2027-week-01", "user1") } returns
            flowOf(mapOf("g1" to Pick("g1", "LV", null, null), "g2" to Pick("g2", "SF", true, 1L)))

        val result = repository.observeWeekPicks("group1", "2027-post-week-01", "user1").first()

        assertThat(result.mapValues { it.value.pickedTeam }).containsExactly("g1", "KC", "g2", "SF")
        Unit
    }

    @Test
    fun `submitPick calls dataSource`() = runBlocking {
        // Given
        coEvery { dataSource.submitPick(any(), any(), any(), any(), any()) } returns Unit

        // When
        repository.submitPick("group1", "week1", "user1", "game1", "KC")

        // Then
        coVerify { dataSource.submitPick("group1", "week1", "user1", "game1", "KC") }
    }
}
